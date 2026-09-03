import Foundation
import Combine
import PumpDashCore

/// One per process. Owns the shared Kotlin stack and publishes what the UI shows.
@MainActor
final class AppModel: ObservableObject {
    enum Phase: Equatable {
        case loading
        case signedOut
        case signedIn
        case needsSignIn(reason: String)
    }

    @Published private(set) var phase: Phase = .loading
    @Published private(set) var summary: PumpSummary?
    @Published private(set) var identity: TandemIdentity?
    @Published private(set) var lastError: String?
    @Published private(set) var refreshing = false
    @Published var showSignIn = false

    let stack: TandemStack

    private var refreshTask: Task<Void, Never>?

    init() {
        let version = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0"
        stack = TandemStack(
            regionId: UserDefaults.standard.string(forKey: "tandem.region") ?? "US",
            keychainGroup: nil,
            userAgent: "PumpDash/\(version) (iOS)",
            pumpZoneId: nil
        )
        Task { await bootstrap() }
    }

    // MARK: lifecycle

    private func bootstrap() async {
        do {
            if try await stack.isSignedIn().boolValue {
                identity = try await stack.identity()
                phase = .signedIn
                summary = stack.cached()
                await refresh(force: true)
            } else {
                phase = .signedOut
            }
        } catch {
            phase = .signedOut
        }
    }

    func becameActive() {
        stack.resume()
        Task { await refresh(force: false) }
    }

    // MARK: sign in / out

    func signInCompleted() {
        showSignIn = false
        Task {
            identity = try? await stack.identity()
            phase = .signedIn
            lastError = nil
            await refresh(force: true)
        }
    }

    func signInFailed(_ message: String) {
        showSignIn = false
        lastError = message
    }

    func signOut() {
        Task {
            try? await stack.signOut()
            identity = nil
            summary = nil
            phase = .signedOut
        }
    }

    // MARK: data

    /// Respects the polling policy unless `force`, which is only used for
    /// user-initiated actions (pull to refresh, first launch after sign-in).
    func refresh(force: Bool) async {
        guard phase == .signedIn else { return }
        guard force || stack.mayRefreshNow() else { return }
        guard refreshTask == nil else { return }
        refreshing = true
        defer { refreshing = false; refreshTask = nil }
        let task = Task { () -> Void in
            do {
                let s = try await stack.refresh()
                summary = s
                lastError = nil
            } catch let e as NSError {
                if e.kotlinException is AuthRequiredException {
                    phase = .needsSignIn(reason: "Your Tandem sign-in has expired.")
                } else {
                    lastError = e.localizedDescription
                }
            }
        }
        refreshTask = task
        await task.value
    }
}

private extension NSError {
    /// Kotlin exceptions surface as NSError with the Kotlin object attached.
    var kotlinException: KotlinThrowable? {
        userInfo["KotlinException"] as? KotlinThrowable
    }
}
