import Foundation
import StoreKit

/// The one-time purchase that unlocks downloading the other models. The first model is free. The price is set in App Store Connect, not here.
final class Store: ObservableObject {
    static let productID = "tech.scorpionai.phone.unlock"

    @Published var unlocked = false
    @Published var price = ""
    @Published var busy = false
    @Published var message = ""

    private var product: Product?
    private var watcher: Task<Void, Never>?
    private let defaults = UserDefaults.standard

    init() {
        // Remembered from the last time, so the app works at once and with no internet; checked with the App Store again below.
        unlocked = defaults.bool(forKey: "unlocked")
        watcher = Task { [weak self] in
            for await update in Transaction.updates {
                if case .verified(let t) = update, t.productID == Store.productID {
                    await t.finish()
                    self?.setUnlocked(true)
                }
            }
        }
        Task { [weak self] in
            await self?.loadProduct()
            await self?.refreshEntitlement()
        }
    }

    deinit { watcher?.cancel() }

    private func setUnlocked(_ on: Bool) {
        DispatchQueue.main.async {
            self.unlocked = on
            self.defaults.set(on, forKey: "unlocked")
        }
    }

    private func say(_ text: String) {
        DispatchQueue.main.async { self.message = text }
    }

    func loadProduct() async {
        do {
            let products = try await Product.products(for: [Store.productID])
            product = products.first
            let text = products.first?.displayPrice ?? ""
            DispatchQueue.main.async { self.price = text }
            if products.isEmpty { say("The purchase is not available right now.") }
        } catch {
            say("The App Store could not be reached: " + error.localizedDescription)
        }
    }

    func refreshEntitlement() async {
        var found = false
        for await result in Transaction.currentEntitlements {
            if case .verified(let t) = result, t.productID == Store.productID, t.revocationDate == nil { found = true }
        }
        // Only an answer from the App Store changes what was remembered when it says yes; a refund comes through as a revocation.
        if found { setUnlocked(true) }
    }

    func buy() async {
        if product == nil { await loadProduct() }
        guard let product = product else { return }
        DispatchQueue.main.async { self.busy = true; self.message = "" }
        defer { DispatchQueue.main.async { self.busy = false } }
        do {
            let result = try await product.purchase()
            switch result {
            case .success(let verification):
                if case .verified(let t) = verification {
                    await t.finish()
                    setUnlocked(true)
                } else {
                    say("The purchase could not be verified.")
                }
            case .userCancelled:
                break
            case .pending:
                say("The purchase is waiting for approval.")
            @unknown default:
                break
            }
        } catch {
            say("The purchase failed: " + error.localizedDescription)
        }
    }

    func restore() async {
        DispatchQueue.main.async { self.busy = true; self.message = "" }
        defer { DispatchQueue.main.async { self.busy = false } }
        do {
            try await AppStore.sync()
            await refreshEntitlement()
            if !unlocked { say("No earlier purchase was found for this Apple ID.") }
        } catch {
            say("Could not restore: " + error.localizedDescription)
        }
    }
}
