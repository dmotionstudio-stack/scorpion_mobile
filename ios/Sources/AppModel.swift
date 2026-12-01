import SwiftUI
import AVFoundation

struct ChatMessage: Identifiable {
    let id = UUID()
    let role: String
    var text: String
}

/// Everything the screens show, and the conversation: tap the orb, speak, hear the answer, speak again; it stops after 15 seconds of silence.
final class AppModel: ObservableObject {
    @Published var caption = ""
    @Published var status = "Starting ..."
    @Published var progress: Double? = nil
    @Published var downloadingName = ""
    @Published var conversing = false
    @Published var generating = false
    @Published var currentFile = ""
    @Published var look = "classic"
    @Published var readAloud = true
    @Published var speed = Double(AVSpeechUtteranceDefaultSpeechRate)
    @Published var showMenu = false
    @Published var showType = false
    @Published var tick = 0 // changes when a model is added or removed, so the lists redraw

    let orb = OrbController()
    private let store: Store
    private let engine = LlamaEngine()
    private let speech = SpeechController()
    private var messages: [ChatMessage] = []
    private var quietSince = Date()
    private var modelReady = false
    private let defaults = UserDefaults.standard

    init(store: Store) {
        self.store = store
        look = defaults.string(forKey: "look") ?? "classic"
        readAloud = defaults.object(forKey: "voice") as? Bool ?? true
        speed = defaults.object(forKey: "speed") as? Double ?? Double(AVSpeechUtteranceDefaultSpeechRate)
        orb.look = look
        speech.rate = Float(speed)
        orb.onTap = { [weak self] in self?.orbTapped() }
        caption = "Hi, I'm Scorpion. I run on this phone, so what we say stays here. Tap me to talk."
        let saved = defaults.string(forKey: "model") ?? ""
        if let m = catalog.first(where: { $0.file == saved }), ModelStore.shared.installed(m) {
            use(m)
        } else if let m = catalog.first(where: { ModelStore.shared.installed($0) }) {
            use(m)
        } else {
            status = "No model yet: open Menu and download one (use Wi-Fi)."
            showMenu = true
        }
    }

    // MARK: models

    func use(_ m: ModelInfo) {
        status = "Loading \(m.name) ..."
        modelReady = false
        orb.state = "thinking"
        engine.load(path: ModelStore.shared.path(for: m).path) { [weak self] ok in
            guard let self = self else { return }
            self.orb.state = "standby"
            if ok {
                self.modelReady = true
                self.currentFile = m.file
                self.defaults.set(m.file, forKey: "model")
                self.status = "Ready: \(m.name), running on this phone"
            } else {
                self.status = "That model could not be loaded. Try a smaller one."
            }
        }
    }

    func download(_ m: ModelInfo) {
        if ModelStore.shared.busy { return }
        if !m.free && !store.unlocked {
            status = "Unlock Scorpion to download this model."
            return
        }
        downloadingName = m.name
        progress = 0
        status = "Downloading \(m.name) ..."
        ModelStore.shared.download(m, progress: { [weak self] done, total in
            guard let self = self else { return }
            self.progress = total > 0 ? Double(done) / Double(total) : 0
            self.status = "Downloading \(m.name): \(sizeText(done)) of \(sizeText(total > 0 ? total : m.bytes))"
        }, done: { [weak self] problem in
            guard let self = self else { return }
            self.progress = nil
            self.tick += 1
            if let problem = problem {
                self.status = problem
            } else {
                self.use(m)
            }
        })
    }

    func cancelDownload() {
        ModelStore.shared.cancel()
        progress = nil
        status = "Download stopped."
    }

    func remove(_ m: ModelInfo) {
        ModelStore.shared.delete(m)
        if currentFile == m.file { modelReady = false }
        tick += 1
    }

    func setLook(_ value: String) {
        look = value
        orb.look = value
        defaults.set(value, forKey: "look")
    }

    func setReadAloud(_ on: Bool) {
        readAloud = on
        defaults.set(on, forKey: "voice")
    }

    func setSpeed(_ value: Double) {
        speed = value
        speech.rate = Float(value)
        defaults.set(value, forKey: "speed")
    }

    // MARK: talking

    func orbTapped() {
        if generating {
            engine.stop()
            return
        }
        if conversing {
            endConversation("Conversation ended.")
            return
        }
        if !modelReady {
            status = "No model is ready yet: open Menu."
            return
        }
        SpeechController.askPermissions { [weak self] ok in
            guard let self = self else { return }
            if ok {
                self.conversing = true
                self.quietSince = Date()
                self.status = "Listening: tap the orb to stop. It stops by itself after 15 seconds of silence."
                self.listenTurn()
            } else {
                self.status = "Allow the microphone and speech recognition in the Settings app to talk to Scorpion."
            }
        }
    }

    private func listenTurn() {
        guard conversing, !generating else { return }
        orb.state = "listening"
        let remaining = max(1.0, 15 - Date().timeIntervalSince(quietSince))
        speech.listen(quietLimit: remaining, onPartial: { [weak self] text in
            self?.caption = text
        }, onFinal: { [weak self] text in
            guard let self = self else { return }
            self.quietSince = Date()
            if self.isStopPhrase(text) {
                self.endConversation("Conversation ended.")
            } else {
                self.send(text, speak: true)
            }
        }, onQuiet: { [weak self] in
            self?.endConversation("Conversation ended: nothing heard for 15 seconds.")
        }, onProblem: { [weak self] message in
            self?.endConversation(message)
        })
    }

    func endConversation(_ message: String) {
        conversing = false
        speech.stopListening()
        speech.stopSpeaking()
        orb.state = "standby"
        orb.level = 0
        status = message
    }

    private func isStopPhrase(_ heard: String) -> Bool {
        let said = heard.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: " .!?,"))
        return ["stop", "stop listening", "end conversation", "end the conversation", "goodbye", "good bye", "bye", "that's all", "thats all", "that is all"].contains(said)
    }

    // MARK: answering

    func send(_ text: String, speak: Bool) {
        let clean = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if clean.isEmpty || generating { return }
        if !modelReady {
            status = "No model is ready yet: open Menu."
            return
        }
        messages.append(ChatMessage(role: "user", text: clean))
        messages.append(ChatMessage(role: "assistant", text: ""))
        generating = true
        orb.state = "thinking"
        status = "Thinking ..."
        caption = ""
        let speakAloud = speak && readAloud
        var raw = ""
        var spoken = 0
        if speakAloud { speech.startStream(idle: {}) }

        var chat: [(String, String)] = [("system", "You are Scorpion, a private AI that runs on this phone. Answer briefly and clearly, in plain text with no markdown. /no_think")]
        for m in messages.dropLast().suffix(12) { chat.append((m.role, m.text)) }

        engine.generate(messages: chat, onPiece: { [weak self] piece in
            guard let self = self else { return }
            raw += piece
            let visible = AppModel.visible(raw)
            self.caption = visible
            if let last = self.messages.indices.last { self.messages[last].text = visible }
            if speakAloud {
                let chars = Array(visible)
                if let end = chars.lastIndex(where: { ".!?\n".contains($0) }), end + 1 > spoken {
                    let chunk = String(chars[spoken...end])
                    spoken = end + 1
                    if self.orb.state != "speaking" { self.orb.state = "speaking"; self.orb.level = 0.5 }
                    self.speech.enqueue(chunk)
                }
            }
        }, done: { [weak self] in
            guard let self = self else { return }
            self.generating = false
            let visible = AppModel.visible(raw)
            let finish = { [weak self] in
                guard let self = self else { return }
                self.orb.state = "standby"
                self.orb.level = 0
                if self.conversing {
                    self.quietSince = Date()
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { self.listenTurn() }
                } else {
                    self.status = "Ready"
                }
            }
            if speakAloud {
                let chars = Array(visible)
                if spoken < chars.count { self.speech.enqueue(String(chars[spoken...])) }
                self.speech.whenIdle = finish
                self.speech.closeStream()
            } else {
                finish()
            }
        })
    }

    /// The answer without the thinking some models write first.
    static func visible(_ raw: String) -> String {
        var s = raw
        while let open = s.range(of: "<think>") {
            if let close = s.range(of: "</think>", range: open.upperBound..<s.endIndex) {
                s.removeSubrange(open.lowerBound..<close.upperBound)
            } else {
                s.removeSubrange(open.lowerBound..<s.endIndex)
            }
        }
        return s.trimmingCharacters(in: .whitespacesAndNewlines)
    }
}
