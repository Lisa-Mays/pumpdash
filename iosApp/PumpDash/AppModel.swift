import Foundation
import Combine
import PumpDashCore

/// One per process. Owns the shared Kotlin stack and publishes the
/// DisplayModel the views draw. All formatting happens in Kotlin; this
/// class only decides when to refresh and what to show meanwhile.
@MainActor
final class AppModel: ObservableObject {
    static let shared = AppModel()

    @Published private(set) var display: DisplayModel?
    @Published private(set) var refreshing = false
    @Published private(set) var problems: [String] = []
    @Published private(set) var tandemSignedIn = false
    @Published private(set) var tandemNeedsSignIn = false
    @Published private(set) var tandemEmail: String?
    @Published private(set) var dexcomConfigured = false
    @Published private(set) var dexcomNeedsSignIn = false
    @Published private(set) var dexcomUsername: String?
    @Published var showTandemSignIn = false
    @Published var showDexcomSignIn = false
    @Published var showSettings = false
    @Published var chartHours = 3

    let stack: PumpDashStack

    private var minuteTimer: Timer?
    private var inFlight = false

    init() {
        stack = PumpDashStack(
            regionId: PumpDashConfig.tandemRegion,
            keychainGroup: PumpDashConfig.keychainGroup,
            appGroup: PumpDashConfig.appGroup,
            userAgent: PumpDashConfig.userAgent,
            pumpZoneId: nil
        )
        Task { await bootstrap() }
    }

    // MARK: lifecycle

    private func bootstrap() async {
        display = try? await stack.loadCached()
        await refreshAccountState()
        startBackground()
        startMinuteTimer()
        await refreshOnOpen()
    }

    func becameActive() {
        stack.resume()
        Task {
            await refreshAccountState()
            await refreshOnOpen()
        }
    }

    /// Opening the app polls everything unless it was polled seconds ago.
    func refreshOnOpen() async {
        guard !inFlight else { return }
        inFlight = true
        refreshing = true
        defer { inFlight = false; refreshing = false }
        do {
            let model = try await stack.refreshOnOpen()
            apply(model)
        } catch {
            problems = [error.localizedDescription]
        }
    }

    private func startBackground() {
        stack.startBackground { [weak self] model in
            Task { @MainActor in self?.apply(model) }
        }
    }

    /// Re-renders "x minutes ago" every minute without touching the network.
    private func startMinuteTimer() {
        minuteTimer?.invalidate()
        minuteTimer = Timer.scheduledTimer(withTimeInterval: 60, repeats: true) { [weak self] _ in
            Task { @MainActor in
                guard let self else { return }
                self.display = self.stack.display()
            }
        }
    }

    // MARK: refresh

    func refresh(force: Bool) async {
        guard !inFlight else { return }
        inFlight = true
        refreshing = true
        defer { inFlight = false; refreshing = false }
        do {
            let model = try await stack.refresh(force: force)
            apply(model)
        } catch {
            problems = [error.localizedDescription]
        }
    }

    func changeWindow(hours: Int) {
        chartHours = hours
        Task {
            if let model = try? await stack.displayWindow(hours: Int32(hours)) {
                display = model
            }
        }
    }

    private func apply(_ model: DisplayModel) {
        display = model
        problems = stack.problems
        tandemNeedsSignIn = stack.tandemNeedsSignIn
        dexcomNeedsSignIn = stack.dexcomNeedsSignIn
    }

    private func refreshAccountState() async {
        tandemSignedIn = (try? await stack.tandem.isSignedIn().boolValue) ?? false
        tandemEmail = try? await stack.tandem.identity()?.email
        dexcomConfigured = (try? await stack.hasDexcom().boolValue) ?? false
        dexcomUsername = try? await stack.dexcomUsername()
    }

    func nextPollDate() -> Date {
        let next = stack.nextPollEpochSeconds()
        if next == 0 { return Date().addingTimeInterval(15 * 60) }
        return Date(timeIntervalSince1970: TimeInterval(next))
    }

    // MARK: accounts

    func tandemSignInCompleted() {
        showTandemSignIn = false
        Task {
            await refreshAccountState()
            await refresh(force: true)
        }
    }

    func tandemSignInFailed(_ message: String) {
        showTandemSignIn = false
        problems = [message]
    }

    func signOutTandem() {
        Task {
            try? await stack.tandem.signOut()
            await refreshAccountState()
            await refresh(force: true)
        }
    }

    /// Returns nil on success, otherwise the message to show in the form.
    func saveDexcom(username: String, password: String, region: String) async -> String? {
        do {
            try await stack.setDexcomCredentials(username: username, password: password, regionId: region)
            await refreshAccountState()
            showDexcomSignIn = false
            await refresh(force: true)
            return nil
        } catch {
            return error.localizedDescription
        }
    }

    func removeDexcom() {
        Task {
            try? await stack.clearDexcom()
            await refreshAccountState()
            await refresh(force: true)
        }
    }

    func setTandemRegion(_ region: String) {
        PumpDashConfig.setTandemRegion(region)
        // The stack is built for one region; a restart applies it.
    }
}
