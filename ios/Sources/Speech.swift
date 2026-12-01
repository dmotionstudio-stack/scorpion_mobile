import Foundation
import AVFoundation
import Speech

/// Speaking (the phone's own voices) and listening (speech turned into text on the phone when it can be).
final class SpeechController: NSObject, AVSpeechSynthesizerDelegate {
    private let synth = AVSpeechSynthesizer()
    private var pending = 0
    private var streamClosed = true
    var whenIdle: (() -> Void)?
    var rate: Float = AVSpeechUtteranceDefaultSpeechRate

    private let engine = AVAudioEngine()
    private var recognizer: SFSpeechRecognizer? = SFSpeechRecognizer(locale: Locale.current) ?? SFSpeechRecognizer()
    private var request: SFSpeechAudioBufferRecognitionRequest?
    private var recogTask: SFSpeechRecognitionTask?
    private var watcher: Timer?
    private(set) var listening = false

    override init() {
        super.init()
        synth.delegate = self
    }

    // MARK: speaking

    func startStream(idle: @escaping () -> Void) {
        synth.stopSpeaking(at: .immediate)
        pending = 0
        streamClosed = false
        whenIdle = idle
    }

    func enqueue(_ text: String) {
        let words = humanize(text)
        if words.isEmpty { return }
        try? AVAudioSession.sharedInstance().setCategory(.playAndRecord, mode: .default, options: [.defaultToSpeaker, .allowBluetooth])
        try? AVAudioSession.sharedInstance().setActive(true)
        let u = AVSpeechUtterance(string: words)
        u.rate = rate
        u.voice = bestVoice()
        u.postUtteranceDelay = words.hasSuffix(".") || words.hasSuffix("!") || words.hasSuffix("?") ? 0.25 : 0.12
        pending += 1
        synth.speak(u)
    }

    func closeStream() {
        streamClosed = true
        maybeIdle()
    }

    func stopSpeaking() {
        synth.stopSpeaking(at: .immediate)
        pending = 0
        streamClosed = true
        whenIdle = nil
    }

    private func maybeIdle() {
        if streamClosed && pending <= 0 {
            let cb = whenIdle
            whenIdle = nil
            cb?()
        }
    }

    func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didFinish utterance: AVSpeechUtterance) {
        if pending > 0 { pending -= 1 }
        maybeIdle()
    }

    func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didCancel utterance: AVSpeechUtterance) {}

    /// The most natural voice installed for the phone's language (premium, then enhanced, then the normal one).
    private func bestVoice() -> AVSpeechSynthesisVoice? {
        let language = Locale.current.languageCode ?? "en"
        let voices = AVSpeechSynthesisVoice.speechVoices().filter { $0.language.hasPrefix(language) }
        return voices.max { $0.quality.rawValue < $1.quality.rawValue } ?? AVSpeechSynthesisVoice(language: Locale.current.identifier)
    }

    private func humanize(_ raw: String) -> String {
        var s = raw
        s = s.replacingOccurrences(of: "https?://\\S+", with: "a link", options: .regularExpression)
        s = s.replacingOccurrences(of: "[*_#`>|~^]", with: " ", options: .regularExpression)
        s = s.replacingOccurrences(of: "&", with: " and ").replacingOccurrences(of: "%", with: " percent")
        s = s.replacingOccurrences(of: "\\s+", with: " ", options: .regularExpression)
        return s.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    // MARK: listening

    static func askPermissions(_ done: @escaping (Bool) -> Void) {
        SFSpeechRecognizer.requestAuthorization { status in
            AVAudioSession.sharedInstance().requestRecordPermission { granted in
                DispatchQueue.main.async { done(status == .authorized && granted) }
            }
        }
    }

    /// Listens until something is said and a short silence follows (onFinal), or until quietLimit seconds pass with nothing said (onQuiet).
    func listen(quietLimit: TimeInterval, onPartial: @escaping (String) -> Void, onFinal: @escaping (String) -> Void, onQuiet: @escaping () -> Void, onProblem: @escaping (String) -> Void) {
        stopListening()
        guard let recognizer = recognizer, recognizer.isAvailable else {
            onProblem("Speech recognition is not available on this device right now.")
            return
        }
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.playAndRecord, mode: .measurement, options: [.defaultToSpeaker, .allowBluetooth])
            try session.setActive(true, options: .notifyOthersOnDeactivation)
            let req = SFSpeechAudioBufferRecognitionRequest()
            req.shouldReportPartialResults = true
            if recognizer.supportsOnDeviceRecognition { req.requiresOnDeviceRecognition = true }
            request = req
            let input = engine.inputNode
            let format = input.outputFormat(forBus: 0)
            input.removeTap(onBus: 0)
            input.installTap(onBus: 0, bufferSize: 1024, format: format) { buffer, _ in req.append(buffer) }
            engine.prepare()
            try engine.start()
            listening = true

            let started = Date()
            var lastChange = Date()
            var heard = ""
            recogTask = recognizer.recognitionTask(with: req) { [weak self] result, error in
                guard let self = self else { return }
                if let result = result {
                    let text = result.bestTranscription.formattedString
                    if text != heard {
                        heard = text
                        lastChange = Date()
                        DispatchQueue.main.async { onPartial(text) }
                    }
                }
                if error != nil && !self.listening { return }
            }
            watcher = Timer.scheduledTimer(withTimeInterval: 0.25, repeats: true) { [weak self] timer in
                guard let self = self else { timer.invalidate(); return }
                let now = Date()
                if heard.isEmpty {
                    if now.timeIntervalSince(started) >= quietLimit {
                        self.stopListening()
                        onQuiet()
                    }
                } else if now.timeIntervalSince(lastChange) >= 1.6 {
                    let final = heard
                    self.stopListening()
                    onFinal(final)
                }
            }
        } catch {
            stopListening()
            onProblem("Listening failed: " + error.localizedDescription)
        }
    }

    func stopListening() {
        watcher?.invalidate()
        watcher = nil
        if engine.isRunning {
            engine.stop()
            engine.inputNode.removeTap(onBus: 0)
        }
        request?.endAudio()
        recogTask?.cancel()
        request = nil
        recogTask = nil
        listening = false
    }
}
