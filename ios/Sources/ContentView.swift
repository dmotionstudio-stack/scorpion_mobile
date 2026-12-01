import SwiftUI

struct ContentView: View {
    @EnvironmentObject var app: AppModel
    private let wide = UIDevice.current.userInterfaceIdiom == .pad

    var body: some View {
        ZStack {
            Color(red: 5 / 255, green: 7 / 255, blue: 13 / 255).ignoresSafeArea()
            OrbView(controller: app.orb).ignoresSafeArea()

            VStack(spacing: 0) {
                HStack(spacing: 6) {
                    Spacer()
                    Button("Type") { app.showType = true }
                    Button("Menu") { app.showMenu = true }
                }
                .font(.system(size: 13, design: .monospaced))
                .foregroundColor(.white.opacity(0.8))
                .padding(.horizontal, 12)
                .padding(.top, 8)

                Spacer()

                Text(app.caption)
                    .font(.system(size: wide ? 32 : 23, design: .serif))
                    .foregroundColor(.white)
                    .multilineTextAlignment(.center)
                    .lineLimit(7)
                    .frame(maxWidth: wide ? 760 : 600)
                    .padding(.horizontal, 24)
                    .allowsHitTesting(false)

                if let p = app.progress {
                    ProgressView(value: p).padding(.horizontal, 32).padding(.top, 10)
                }

                Text(app.status)
                    .font(.system(size: 11, design: .monospaced))
                    .foregroundColor(.white.opacity(0.55))
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 24)
                    .padding(.top, 8)
                    .padding(.bottom, 14)
                    .allowsHitTesting(false)
            }
        }
        .sheet(isPresented: $app.showMenu) { MenuView().environmentObject(app) }
        .sheet(isPresented: $app.showType) { TypeView().environmentObject(app) }
    }
}

struct TypeView: View {
    @EnvironmentObject var app: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var text = ""

    var body: some View {
        NavigationView {
            VStack(spacing: 12) {
                TextField("Ask anything", text: $text, axis: .vertical)
                    .lineLimit(1...6)
                    .textFieldStyle(.roundedBorder)
                    .padding()
                Spacer()
            }
            .navigationTitle("Type")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Send") {
                        app.send(text, speak: false)
                        dismiss()
                    }
                }
            }
        }
    }
}

struct MenuView: View {
    @EnvironmentObject var app: AppModel
    @EnvironmentObject var store: Store
    @State private var showPaywall = false
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationView {
            List {
                Section(header: Text("Model"), footer: Text("A model is downloaded once (use Wi-Fi) and then runs on this phone with no internet. Models marked uncensored have had their refusals removed: they answer almost anything, can be wrong or unsafe, and you are responsible for how you use them.")) {
                    ForEach(catalog) { m in
                        let installed = ModelStore.shared.installed(m) && app.tick >= 0
                        VStack(alignment: .leading, spacing: 4) {
                            Text(m.name + (m.uncensored ? " (uncensored)" : "")).font(.headline)
                            Text(m.note + " - " + sizeText(m.bytes)).font(.footnote).foregroundColor(.secondary)
                            HStack {
                                if app.currentFile == m.file {
                                    Text("In use").font(.footnote).foregroundColor(.green)
                                } else if installed {
                                    Button("Use") { app.use(m); dismiss() }
                                } else if app.progress != nil && app.downloadingName == m.name {
                                    Button("Stop download") { app.cancelDownload() }
                                } else if !m.free && !store.unlocked {
                                    Button("Unlock to download") { showPaywall = true }
                                } else {
                                    Button("Download") { app.download(m); dismiss() }.disabled(app.progress != nil)
                                }
                                Spacer()
                                if installed && app.currentFile != m.file {
                                    Button("Delete", role: .destructive) { app.remove(m) }
                                }
                            }
                            .buttonStyle(.borderless)
                        }
                        .padding(.vertical, 2)
                    }
                }
                Section(header: Text("Orb")) {
                    Picker("Look", selection: Binding(get: { app.look }, set: { app.setLook($0) })) {
                        Text("Orb").tag("classic")
                        Text("Humanoid").tag("humanoid")
                    }
                    .pickerStyle(.segmented)
                }
                Section(header: Text("Voice"), footer: Text("The voice is the best one installed on this phone. For a more natural sound, add an Enhanced or Premium voice in the Settings app: Accessibility, Spoken Content, Voices.")) {
                    Toggle("Read answers aloud", isOn: Binding(get: { app.readAloud }, set: { app.setReadAloud($0) }))
                    VStack(alignment: .leading) {
                        Text("Speed")
                        Slider(value: Binding(get: { app.speed }, set: { app.setSpeed($0) }), in: 0.35...0.6)
                    }
                }
                Section(header: Text("About")) {
                    Text("Scorpion for iPhone and iPad. The model runs on this phone with llama.cpp. Chats are not kept, and the internet is used only to download a model you choose. Tap the orb to talk to it.")
                        .font(.footnote)
                }
            }
            .navigationTitle("Scorpion")
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Close") { dismiss() } } }
        }
        .navigationViewStyle(.stack)
        .sheet(isPresented: $showPaywall) { PaywallView().environmentObject(store) }
    }
}

struct PaywallView: View {
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationView {
            VStack(spacing: 16) {
                Text("Unlock every model")
                    .font(.system(size: 30, design: .serif))
                    .multilineTextAlignment(.center)
                Text("Scorpion comes with a free model that runs on your phone. One purchase, once, lets you download all the others: bigger and smarter ones, and the uncensored ones. They all run on the phone, so what you say stays there.")
                    .font(.body)
                    .multilineTextAlignment(.center)
                    .foregroundColor(.secondary)
                if store.unlocked {
                    Text("Unlocked. Thank you.").font(.headline).foregroundColor(.green)
                    Button("Done") { dismiss() }.buttonStyle(.borderedProminent)
                } else {
                    Button {
                        Task { await store.buy() }
                    } label: {
                        Text(store.price.isEmpty ? "Unlock" : "Unlock for " + store.price).frame(maxWidth: 320)
                    }
                    .buttonStyle(.borderedProminent)
                    .controlSize(.large)
                    .disabled(store.busy)
                    Button("Restore my purchase") { Task { await store.restore() } }.disabled(store.busy)
                }
                if store.busy { ProgressView() }
                if !store.message.isEmpty {
                    Text(store.message).font(.footnote).foregroundColor(.secondary).multilineTextAlignment(.center)
                }
                Spacer()
            }
            .padding(24)
            .navigationTitle("Unlock")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close") { dismiss() } } }
        }
        .navigationViewStyle(.stack)
    }
}
