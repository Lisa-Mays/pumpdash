import Foundation
import Combine
import WebKit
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
    @Published var showTandemSignIn = false
    @Published var showSettings = false
    /// Dexcom Share is set up on this phone, and the username it signs in with.
    @Published private(set) var dexcomConfigured = false
    @Published private(set) var dexcomUsername: String?
    /// Dexcom refused the saved password.
    @Published private(set) var dexcomNeedsSignIn = false
    @Published var showDexcomSignIn = false
    /// The Connect Dexcom step after the Tandem sign-in was finished (signed in, or Not now).
    @Published private(set) var dexcomStepDone = PumpDashConfig.dexcomStepDone
    /// The first-run not-for-medical-use notice was agreed on this device.
    @Published private(set) var agreedToNotice = PumpDashConfig.hasAgreedToNotice
    /// The saved Tandem sign-in has been read once, so [entry] can tell a
    /// signed-in user from a new one without flashing the sign-in step.
    @Published private(set) var accountStateKnown = false
    @Published var chartHours = 3
    /// Demo Mode: every screen shows the shared module's sample data and says DEMO.
    @Published private(set) var demoMode = PumpDashConfig.demoMode
    /// Keep the Tandem sign-in for signing back in by itself; off forgets it.
    @Published private(set) var staySignedIn = PumpDashConfig.staySignedIn
    /// The sign-in sheet is running by itself with the stored sign-in: it shows
    /// "Signing back in" instead of Tandem's page, unless that stalls.
    @Published private(set) var autoSignIn = false
    /// Signing back in with no sheet: a web view runs hidden behind the app with
    /// only a small "Signing back in" note. Tries again on the next open if it fails.
    @Published private(set) var backgroundSignIn = false
    /// The app cannot sign back in by itself (it tried and failed, or has no
    /// stored sign-in), so Home shows the sign-in banner.
    @Published private(set) var autoSignInFailed = false
    /// What the automatic sign-in types. Read by the sheet; never logged.
    private(set) var autoSignInCredentials: TandemCredentials?
    /// One automatic attempt per open, so a failed one waits for the next open
    /// instead of trying again and again.
    private var autoSignInAttempted = false
    /// Days between site changes, and of sensor life, that Home's countdowns run to.
    @Published private(set) var siteChangeDays = PumpDashConfig.siteChangeDays
    @Published private(set) var sensorDays = PumpDashConfig.sensorDays

    /// Settings asked for the Tandem or Dexcom sign-in; it opens once Settings
    /// has closed, so two sheets never swap in one step.
    private var signInAfterSettings = false
    private var dexcomSignInAfterSettings = false
    /// Debug builds: Settings asked to end the Tandem session to test signing back in.
    private var endSessionAfterSettings = false

    /// What the app opens to: the first-run steps until the notice is agreed and
    /// Tandem is connected (or Demo Mode is on), then once the Connect Dexcom
    /// step (until it is finished), then the dashboard.
    var entry: AppEntry {
        if !agreedToNotice { return .onboarding }
        if demoMode { return .dashboard }
        if !accountStateKnown { return .launching }
        if !tandemSignedIn { return .onboarding }
        return dexcomConfigured || dexcomStepDone ? .dashboard : .connectDexcom
    }

    private(set) var stack: PumpDashStack
    /// The Tandem region the stack was built for; a change in Settings applies on restart.
    @Published private(set) var tandemRegionInUse: String

    private var minuteTimer: Timer?
    private var inFlight = false

    init() {
        let region = PumpDashConfig.tandemRegion
        tandemRegionInUse = region
        stack = Self.makeStack(region: region)
        configureStack()
        Task { await bootstrap() }
    }

    private static func makeStack(region: String) -> PumpDashStack {
        PumpDashStack(
            regionId: region,
            keychainGroup: PumpDashConfig.keychainGroup,
            appGroup: PumpDashConfig.appGroup,
            userAgent: PumpDashConfig.userAgent,
            pumpZoneId: nil
        )
    }

    /// Before anything is shown or fetched, so a demo never flashes real data.
    private func configureStack() {
        stack.demoMode = demoMode
        #if DEBUG
        // Sign-in log for tracing dropped Tandem sign-ins; debug builds only.
        stack.debugLogging = true
        #endif
        stack.siteChangeDays = Int32(siteChangeDays)
        stack.sensorDays = Int32(sensorDays)
    }

    /// Settings' Restart now after a region change: the stack is built for one
    /// region, so the old one stops and a new one starts the way launch does.
    func restartForRegion() {
        let region = PumpDashConfig.tandemRegion
        guard region != tandemRegionInUse else { return }
        stack.stopBackground()
        minuteTimer?.invalidate()
        minuteTimer = nil
        tandemRegionInUse = region
        stack = Self.makeStack(region: region)
        configureStack()
        Task {
            display = try? await stack.loadCached()
            await refreshAccountState()
            startBackground()
            startMinuteTimer()
            await refreshOnOpen()
        }
    }

    // MARK: lifecycle

    private func bootstrap() async {
        var cached = try? await stack.loadCached()
        if PumpDashConfig.isFirstLaunchOfInstall {
            // A Tandem sign-in left in the Keychain by an earlier, deleted install
            // is not this install's: start clean, as a new install should. An
            // agreed notice or a saved snapshot means the app's own storage
            // survived, so this is an update and nothing is cleared.
            let isUpdate = PumpDashConfig.hasAgreedToNotice || (cached?.updatedEpochSeconds ?? 0) > 0
            if !isUpdate {
                // iOS (and especially the simulator) keeps the Keychain across a
                // delete-and-reinstall, so a fresh install must wipe the stored
                // sign-in, password and web-view session itself.
                try? await stack.clearAllData()
                try? await stack.tandem.signOut()
                try? await stack.tandem.clearCredentials()
                try? await stack.tandem.clearSignInPrefs()
                TandemWebData.clearAll()
                try? await stack.tandem.authLogNote(text: "Fresh install: wiped stored sign-in, password and web-view session")
                cached = try? await stack.loadCached()
            } else {
                try? await stack.tandem.authLogNote(text: "Reinstall over existing data (notice agreed or snapshot present): kept sign-in")
            }
            PumpDashConfig.markInstalled()
        }
        display = cached
        await refreshAccountState()
        startBackground()
        startMinuteTimer()
        await refreshOnOpen()
    }

    func becameActive() {
        // Each open gets one fresh try at signing back in by itself.
        autoSignInAttempted = false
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

    /// Re-renders "x minutes ago" without touching the network, over the
    /// chart window the user picked. It fires when the check line's whole
    /// minute changes, measured from the last successful check, so "Checked
    /// just now" becomes "Checked 1 minute ago" on time; a plain 60-second
    /// timer started at some other moment could leave "just now" up for almost
    /// two minutes. Re-armed after every redraw and every refresh, so it
    /// realigns by itself after each new check.
    private func startMinuteTimer() {
        minuteTimer?.invalidate()
        let timer = Timer(timeInterval: Self.secondsUntilCheckMinuteChanges(display), repeats: false) { [weak self] _ in
            Task { @MainActor in
                guard let self else { return }
                self.display = self.stack.display(windowHours: Int32(self.chartHours))
                self.startMinuteTimer()
            }
        }
        // Common modes: keeps ticking while a list or the chart is being scrolled.
        RunLoop.main.add(timer, forMode: .common)
        minuteTimer = timer
    }

    /// Seconds until the next whole-minute age on screen goes up (the pump
    /// data's, which the top line shows, or the last check's), plus a quarter
    /// second so the rebuild is past the boundary. A minute with neither yet.
    static func secondsUntilCheckMinuteChanges(_ d: DisplayModel?) -> TimeInterval {
        let now = Date().timeIntervalSince1970 * 1000
        let waits = [d?.pumpDataEpochMillis ?? 0, d?.checkedEpochMillis ?? 0]
            .filter { $0 > 0 && now - Double($0) >= 0 }
            .map { (60_000 - (now - Double($0)).truncatingRemainder(dividingBy: 60_000)) / 1000 + 0.25 }
        return waits.min() ?? 60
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
        // Redraw at once from the history already held (no network), so the chart
        // never sits on the old window under the new selection.
        display = stack.display(windowHours: Int32(hours))
        Task {
            if let model = try? await stack.displayWindow(hours: Int32(hours)), chartHours == hours,
               model.isDemo == demoMode {
                // A slower answer for a window the user has since left, or from
                // before Demo Mode was switched, is dropped.
                display = model
            }
        }
    }

    /// Refreshes hand back the 3-hour view; keep the window the user picked
    /// (rebuilt from history already held, no network).
    private func apply(_ model: DisplayModel) {
        // A refresh that finished across a Demo Mode switch is from the other mode: drop it.
        guard model.isDemo == demoMode else { return }
        display = chartHours == 3 ? model : stack.display(windowHours: Int32(chartHours))
        problems = stack.problems
        tandemNeedsSignIn = stack.tandemNeedsSignIn
        dexcomNeedsSignIn = stack.dexcomNeedsSignIn
        if tandemNeedsSignIn { maybeAutoSignIn() } else { autoSignInAttempted = false }
        // A new check restarts the minute count; time the next redraw from it.
        startMinuteTimer()
    }

    private func refreshAccountState() async {
        // A lapsed session with a stored sign-in still counts as signed in, so the
        // dashboard stays up while the app signs back in.
        tandemSignedIn = (try? await stack.tandem.hasAccount().boolValue) ?? false
        tandemEmail = try? await stack.tandem.identity()?.email
        dexcomConfigured = (try? await stack.hasDexcom().boolValue) ?? false
        dexcomUsername = try? await stack.dexcomUsername()
        accountStateKnown = true
    }

    func nextPollDate() -> Date {
        let next = stack.nextPollEpochSeconds()
        if next == 0 { return Date().addingTimeInterval(5 * 60) }
        return Date(timeIntervalSince1970: TimeInterval(next))
    }

    // MARK: consumables

    /// Settings' site-change interval (1 to 3 days): Site's countdown follows at once.
    func setSiteChangeDays(_ days: Int) {
        guard days != siteChangeDays else { return }
        PumpDashConfig.setSiteChangeDays(days)
        siteChangeDays = days
        stack.siteChangeDays = Int32(days)
        display = stack.display(windowHours: Int32(chartHours))
    }

    /// Settings' sensor life (10 or 15 days): Sensor's countdown follows at once.
    func setSensorDays(_ days: Int) {
        guard days != sensorDays else { return }
        PumpDashConfig.setSensorDays(days)
        sensorDays = days
        stack.sensorDays = Int32(days)
        display = stack.display(windowHours: Int32(chartHours))
    }

    // MARK: first run

    /// The user agreed to the not-for-medical-use notice. Kept on this device
    /// with the notice version and date; only Delete all data forgets it.
    func agreeToNotice() {
        PumpDashConfig.recordNoticeAgreement()
        agreedToNotice = true
    }

    /// The demo account (App Review's sign-in): opens Demo Mode. False when
    /// the username or password is not the demo account's.
    func signInDemoAccount(username: String, password: String) -> Bool {
        guard PumpDashConfig.isDemoAccount(username: username, password: password) else { return false }
        setDemoMode(true)
        return true
    }

    // MARK: accounts

    /// Settings' "Sign in with Tandem": close Settings, then open the sign-in.
    func signInFromSettings() {
        signInAfterSettings = true
        showSettings = false
    }

    /// Settings' "Connect Dexcom": close Settings, then open the Dexcom sign-in.
    func dexcomSignInFromSettings() {
        dexcomSignInAfterSettings = true
        showSettings = false
    }

    /// Settings closed (RootView's onDismiss): open a sign-in it asked for.
    func settingsDismissed() {
        if signInAfterSettings {
            signInAfterSettings = false
            showTandemSignIn = true
        } else if dexcomSignInAfterSettings {
            dexcomSignInAfterSettings = false
            showDexcomSignIn = true
        } else if endSessionAfterSettings {
            endSessionAfterSettings = false
            // Also drop the web view's live session, keeping the remembered
            // country/consent, so the automatic sign-in exercises the real path.
            TandemWebData.clearSession()
            Task {
                try? await stack.tandem.debugEndSession()
                await refresh(force: true)
            }
        }
    }

    /// Debug builds only: try the direct password-grant sign-in and show the
    /// result in the log. If it works we can drop the web-view replay.
    func debugTestPasswordGrant() {
        Task {
            let result = (try? await stack.tandem.debugTryPasswordGrant()) ?? "failed"
            try? await stack.tandem.authLogNote(text: "Direct token test: \(result)")
            await refreshAccountState()
            await refresh(force: true)
        }
    }

    /// Debug builds only: close Settings, end the Tandem session as its hour
    /// would, and check, so "Signing back in" can be seen without waiting.
    func debugEndTandemSession() {
        endSessionAfterSettings = true
        showSettings = false
    }

    /// Verify the Dexcom sign-in, keep it on this phone and check Dexcom at once.
    /// Nil on success, else the message for the form.
    func saveDexcom(username: String, password: String, region: String) async -> String? {
        do {
            try await stack.setDexcomCredentials(username: username, password: password, regionId: region)
            finishDexcomStep()
            await refreshAccountState()
            showDexcomSignIn = false
            await refresh(force: true)
            return nil
        } catch {
            return error.localizedDescription
        }
    }

    /// Sign out of Dexcom: glucose comes from the pump's uploads again.
    func removeDexcom() {
        Task {
            try? await stack.clearDexcom()
            await refreshAccountState()
            await refresh(force: true)
        }
    }

    /// The Connect Dexcom step is done: signed in, or "Not now". Settings can connect it later.
    func finishDexcomStep() {
        PumpDashConfig.setDexcomStepDone(true)
        dexcomStepDone = true
    }

    func tandemSignInCompleted() {
        problems = []
        // We just signed in: clear the expired banner now rather than waiting
        // for the next pump poll's apply() to re-read it.
        tandemNeedsSignIn = false
        showTandemSignIn = false
        backgroundSignIn = false
        autoSignInFailed = false
        autoSignIn = false
        autoSignInCredentials = nil
        // Keep autoSignInAttempted set until a refresh confirms we are signed in
        // (apply() clears it), so a second auto sign-in cannot fire on top of this one.
        Task {
            // Clear the lost-session state and allow an immediate poll, so the
            // banner stays cleared instead of being re-set by the next apply().
            try? await stack.tandemSignInRestored()
            await refreshAccountState()
            await refresh(force: true)
        }
    }

    func tandemSignInFailed(_ message: String) {
        showTandemSignIn = false
        backgroundSignIn = false
        autoSignIn = false
        autoSignInCredentials = nil
        problems = [message]
    }

    /// The sign-in sheet went away (done, failed or cancelled).
    func tandemSignInDismissed() {
        autoSignIn = false
        autoSignInCredentials = nil
    }

    /// The silent background sign-in got its tokens: no sheet was ever shown.
    func backgroundSignInCompleted() {
        backgroundSignIn = false
        tandemSignInCompleted()
    }

    /// The silent attempt stalled or was refused: no sheet pops up. Home shows
    /// the sign-in banner and the next open tries again by itself.
    func backgroundSignInFailed(_ reason: String) {
        guard backgroundSignIn else { return }
        backgroundSignIn = false
        autoSignInFailed = true
        Task { try? await stack.tandem.authLogNote(text: "Silent sign-in failed, trying again next open: \(reason)") }
        // autoSignIn and the stored sign-in stay set, so the banner's sheet fills itself.
    }

    /// Tandem's session ended and the user kept their sign-in: sign back in by
    /// itself, once per open, behind a "Signing back in" note. Not in Demo Mode,
    /// not while a sign-in is already running, and not again until the next open.
    private func maybeAutoSignIn() {
        let skip: String? = {
            if !staySignedIn { return "stay signed in is off" }
            if demoMode { return "demo mode" }
            if showTandemSignIn { return "sign-in already open" }
            if backgroundSignIn { return "already signing back in" }
            if autoSignInAttempted { return "already tried this open" }
            return nil
        }()
        if let skip {
            if !staySignedIn { autoSignInFailed = true }
            let signedOut = !staySignedIn
            Task {
                try? await stack.tandem.authLogNote(text: "Auto sign-in skipped: \(skip)")
                // Nothing to sign back in with: go to the sign-in step.
                if signedOut { await refreshAccountState() }
            }
            return
        }
        autoSignInAttempted = true
        Task {
            guard let saved = try? await stack.tandem.loadCredentials() else {
                try? await stack.tandem.authLogNote(text: "Auto sign-in: no stored sign-in found")
                autoSignInFailed = true
                await refreshAccountState()
                return
            }
            autoSignInCredentials = saved
            try? await stack.tandem.authLogNote(text: "Auto sign-in: signing back in silently")
            autoSignIn = true
            backgroundSignIn = true
            autoSignInFailed = false
        }
    }

    func signOutTandem() {
        backgroundSignIn = false
        TandemWebData.clearAll()
        Task {
            try? await stack.tandem.signOut()
            await refreshAccountState()
            await refresh(force: true)
        }
    }

    /// Settings' "Stay signed in". Off forgets the stored sign-in at once.
    func setStaySignedIn(_ on: Bool) {
        guard on != staySignedIn else { return }
        PumpDashConfig.setStaySignedIn(on)
        staySignedIn = on
        if !on { Task { try? await stack.tandem.clearCredentials() } }
    }

    /// Erase the Tandem sign-in and all on-device data, then return the app to
    /// its first-run state, notice included. For the Settings "Delete all data" control.
    func deleteAllData() {
        Task {
            try? await stack.clearAllData()
            TandemWebData.clearAll()
            PumpDashConfig.clearNoticeAgreement()
            agreedToNotice = false
            PumpDashConfig.setDexcomStepDone(false)
            dexcomStepDone = false
            // Back to a new install's settings: no demo, uploads learned afresh.
            PumpDashConfig.setDemoMode(false)
            demoMode = false
            stack.demoMode = false
            PumpDashConfig.clearStaySignedIn()
            staySignedIn = true
            // Settings from earlier builds, no longer used.
            UserDefaults.standard.removeObject(forKey: "uploads.fiveMinuteConfirmed")
            UserDefaults.standard.removeObject(forKey: "sugarmatePrompt.dismissedAt")
            PumpDashConfig.clearConsumables()
            // Home's own arrangement too: deleting erases everything stored on the phone.
            UserDefaults.standard.removeObject(forKey: BoardLayout.storageKey)
            UserDefaults.standard.removeObject(forKey: CardLayout.storageKey)
            siteChangeDays = PumpDashConfig.defaultSiteChangeDays
            sensorDays = PumpDashConfig.defaultSensorDays
            stack.siteChangeDays = Int32(siteChangeDays)
            stack.sensorDays = Int32(sensorDays)
            await refreshAccountState()
            display = stack.display(windowHours: Int32(chartHours))
            problems = []
            // Clearing stops polling; restart it so a new sign-in in this session is checked.
            startBackground()
        }
    }

    // MARK: Demo Mode

    /// Turns Demo Mode on or off and redraws at once. Real accounts and data are
    /// kept as they are while it is on; turning it off fetches fresh real data.
    func setDemoMode(_ on: Bool) {
        guard on != demoMode else { return }
        PumpDashConfig.setDemoMode(on)
        demoMode = on
        stack.demoMode = on
        display = stack.display(windowHours: Int32(chartHours))
        problems = stack.problems
        tandemNeedsSignIn = stack.tandemNeedsSignIn
        dexcomNeedsSignIn = stack.dexcomNeedsSignIn
        if !on {
            // The usual open-the-app rule: polls now, unless polled seconds ago.
            Task { await refreshOnOpen() }
        }
    }

    func setTandemRegion(_ region: String) {
        PumpDashConfig.setTandemRegion(region)
        // The stack is built for one region; a restart applies it.
    }
}
