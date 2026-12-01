import SwiftUI

@main
struct ScorpionApp: App {
    @StateObject private var store: Store
    @StateObject private var app: AppModel

    init() {
        let s = Store()
        _store = StateObject(wrappedValue: s)
        _app = StateObject(wrappedValue: AppModel(store: s))
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(app)
                .environmentObject(store)
                .preferredColorScheme(.dark)
        }
    }
}
