import PumpDashCore
import StoreKit
import SwiftUI

/// One tip as the Tip Jar shows it: the shared option and the App Store's
/// product, whose `displayPrice` is in the user's own currency.
struct TipProduct: Identifiable {
    let option: TipOption
    let product: Product

    var id: String { product.id }
}

/// Settings > Tip Jar on the App Store.
///
/// Every tip is a Consumable in-app purchase that unlocks nothing, so there is
/// nothing to restore and nothing to check before showing a screen. Each
/// transaction is finished as soon as it arrives; an unfinished one would be
/// redelivered on every launch.
///
/// `start()` runs once at launch and listens for transactions that complete
/// outside the Tip Jar: an Ask to Buy approval, or a purchase interrupted by
/// the app closing. StoreKit takes the payment in its own sheet; the app only
/// sees the product id.
@MainActor
final class TipJarStore: ObservableObject {
    static let shared = TipJarStore()

    enum Catalog {
        case loading
        case ready([TipProduct])
        /// The App Store is unreachable, or no tip is set up in App Store Connect yet.
        case unavailable
    }

    enum Outcome {
        case thanks, pending, failed
    }

    @Published private(set) var catalog: Catalog = .loading
    /// The product whose App Store sheet is open.
    @Published private(set) var purchasing: String?
    @Published var outcome: Outcome?

    private var updates: Task<Void, Never>?

    private init() {}

    func start() {
        guard updates == nil else { return }
        updates = Task { [weak self] in
            for await result in StoreKit.Transaction.updates {
                await self?.handle(result, announce: true)
            }
        }
        Task { [weak self] in
            for await result in StoreKit.Transaction.unfinished {
                await self?.handle(result, announce: false)
            }
        }
    }

    func load() async {
        if case .ready = catalog { return }
        catalog = .loading
        do {
            let products = try await Product.products(for: TipJar.shared.productIds)
            let byId = Dictionary(products.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
            // The shared catalog decides the order and the names; the App Store only supplies the price.
            let tips = TipJar.shared.options.compactMap { option in
                byId[option.productId].map { TipProduct(option: option, product: $0) }
            }
            catalog = tips.isEmpty ? .unavailable : .ready(tips)
        } catch {
            catalog = .unavailable
        }
    }

    func retry() async {
        catalog = .loading
        await load()
    }

    /// Shows the App Store's purchase sheet for one tip. `purchase` is the
    /// view's `@Environment(\.purchase)`, so the sheet attaches to its scene.
    func tip(_ tip: TipProduct, using purchase: PurchaseAction) async {
        guard purchasing == nil else { return }
        purchasing = tip.id
        outcome = nil
        defer { purchasing = nil }
        do {
            switch try await purchase(tip.product) {
            case .success(let verification):
                await handle(verification, announce: true)
            case .pending:
                // Ask to Buy, or a payment that settles later: Transaction.updates delivers it.
                outcome = .pending
            case .userCancelled:
                break
            @unknown default:
                break
            }
        } catch StoreKitError.userCancelled {
            // Some cancellations arrive as an error rather than .userCancelled: not a failure.
        } catch {
            outcome = .failed
        }
    }

    private func handle(_ result: VerificationResult<StoreKit.Transaction>, announce: Bool) async {
        switch result {
        case .verified(let transaction):
            guard TipJar.shared.productIds.contains(transaction.productID) else { return }
            await transaction.finish()
            if announce && transaction.revocationDate == nil { outcome = .thanks }
        case .unverified(let transaction, _):
            // Not signed by the App Store. A tip unlocks nothing, so there is nothing to
            // withhold: close it out so it is not redelivered, without a thank-you.
            guard TipJar.shared.productIds.contains(transaction.productID) else { return }
            await transaction.finish()
        }
    }
}
