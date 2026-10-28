import Foundation

/// App-wide identifiers and small preferences. Change the bundle prefix in
/// project.yml and here together.
enum PumpDashConfig {
    /// No App Group or Keychain access group: everything stays private to the app.
    static let appGroup: String? = nil
    static let keychainGroup: String? = nil

    static var userAgent: String {
        let version = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0"
        return "PumpDash/\(version) (iOS)"
    }

    /// The hosted privacy policy. App Review requires a reachable link in the
    /// app (guideline 5.1.1(i)) as well as in App Store Connect.
    static let privacyPolicyURL: URL? = URL(string: "https://pumpdash.app/privacy")
    static let termsURL: URL? = URL(string: "https://pumpdash.app/terms")
    static let supportURL: URL? = URL(string: "https://pumpdash.app/support")

    /// Sugarmate, which makes the pump upload to Tandem Source about every 5
    /// minutes once it is linked to the user's Tandem Source account. The
    /// download link is Sugarmate by Tandem's own App Store page (id1111093108),
    /// with no tracking parameters; iOS opens it in the App Store app.
    static let sugarmateDownloadURL: URL? = URL(string: "https://apps.apple.com/app/id1111093108")
    static let sugarmateHelpURL: URL? = URL(string: "https://help.sugarmate.io/collections/2658795-getting-started")

    // MARK: demo account

    /// The demo account App Review signs in with (and anyone can): it opens
    /// Demo Mode's sample data and never contacts Tandem.
    static let demoUsername = "demo"
    static let demoPassword = "demo"

    static func isDemoAccount(username: String, password: String) -> Bool {
        username.trimmingCharacters(in: .whitespaces).lowercased() == demoUsername && password == demoPassword
    }

    // MARK: install

    /// Keychain items outlive a deleted app; app settings do not. No marker
    /// means this is the first launch of this install, so a saved Tandem
    /// sign-in found now belongs to an earlier install and is cleared.
    static var isFirstLaunchOfInstall: Bool {
        !UserDefaults.standard.bool(forKey: "install.marker")
    }

    static func markInstalled() {
        UserDefaults.standard.set(true, forKey: "install.marker")
    }

    static var tandemRegion: String {
        UserDefaults.standard.string(forKey: "tandem.region") ?? "US"
    }

    static func setTandemRegion(_ region: String) {
        UserDefaults.standard.set(region, forKey: "tandem.region")
    }

    static var showMmol: Bool {
        UserDefaults.standard.bool(forKey: "units.mmol")
    }

    static func setShowMmol(_ on: Bool) {
        UserDefaults.standard.set(on, forKey: "units.mmol")
    }

    // MARK: consumables

    /// Days between infusion site changes that Home's Site countdown can run to.
    static let siteChangeDayChoices = [1, 2, 3]
    /// Days of sensor life: 10 (Dexcom G6 and G7) or 15 (15-day sensors).
    static let sensorDayChoices = [10, 15]
    /// The shared module's defaults (DisplayModelBuilder): three days, ten days.
    static let defaultSiteChangeDays = 3
    static let defaultSensorDays = 10

    static var siteChangeDays: Int {
        let days = UserDefaults.standard.integer(forKey: "consumables.siteDays")
        return siteChangeDayChoices.contains(days) ? days : defaultSiteChangeDays
    }

    static func setSiteChangeDays(_ days: Int) {
        UserDefaults.standard.set(days, forKey: "consumables.siteDays")
    }

    static var sensorDays: Int {
        let days = UserDefaults.standard.integer(forKey: "consumables.sensorDays")
        return sensorDayChoices.contains(days) ? days : defaultSensorDays
    }

    static func setSensorDays(_ days: Int) {
        UserDefaults.standard.set(days, forKey: "consumables.sensorDays")
    }

    /// Home's Site and Sensor show the time until the next change instead of
    /// the time since the last; each is switched by tapping it.
    static let siteShowsDueKey = "home.siteShowsDue"
    static let sensorShowsDueKey = "home.sensorShowsDue"

    /// Back to a new install's intervals and Home's usual "since" view (Delete all data).
    static func clearConsumables() {
        for key in ["consumables.siteDays", "consumables.sensorDays", siteShowsDueKey, sensorShowsDueKey] {
            UserDefaults.standard.removeObject(forKey: key)
        }
    }

    // MARK: first run

    /// The version of the not-for-medical-use notice shown on first run. Raise
    /// it when the notice's wording changes in substance, and everyone is asked
    /// to agree again before the dashboard.
    static let noticeVersion = 1

    /// The user agreed to the current notice on this device.
    static var hasAgreedToNotice: Bool {
        UserDefaults.standard.integer(forKey: "notice.agreedVersion") >= noticeVersion
    }

    /// Records the agreement and when it was given.
    static func recordNoticeAgreement() {
        UserDefaults.standard.set(noticeVersion, forKey: "notice.agreedVersion")
        UserDefaults.standard.set(Date(), forKey: "notice.agreedAt")
    }

    /// Forgets the agreement, so the first-run steps show again (Delete all data).
    static func clearNoticeAgreement() {
        UserDefaults.standard.removeObject(forKey: "notice.agreedVersion")
        UserDefaults.standard.removeObject(forKey: "notice.agreedAt")
    }

    /// Demo Mode: show sample data instead of the user's. Kept across launches,
    /// so a demo stays a demo until it is turned off in Settings.
    static var demoMode: Bool {
        UserDefaults.standard.bool(forKey: "demo.mode")
    }

    static func setDemoMode(_ on: Bool) {
        UserDefaults.standard.set(on, forKey: "demo.mode")
    }

    /// The Connect Dexcom step after the Tandem sign-in is finished: signed in
    /// to Dexcom, or "Not now". Delete all data forgets it.
    // MARK: stay signed in

    /// Keep the Tandem sign-in on this iPhone (Keychain, this device only) so
    /// the app signs back in by itself when Tandem's hour-long session lapses.
    /// On unless the user turns it off; off also forgets the stored sign-in.
    static var staySignedIn: Bool {
        UserDefaults.standard.object(forKey: "tandem.staySignedIn") as? Bool ?? true
    }

    static func setStaySignedIn(_ on: Bool) {
        UserDefaults.standard.set(on, forKey: "tandem.staySignedIn")
    }

    static func clearStaySignedIn() {
        UserDefaults.standard.removeObject(forKey: "tandem.staySignedIn")
    }

    static var dexcomStepDone: Bool {
        UserDefaults.standard.bool(forKey: "dexcom.stepDone")
    }

    static func setDexcomStepDone(_ done: Bool) {
        if done {
            UserDefaults.standard.set(true, forKey: "dexcom.stepDone")
        } else {
            UserDefaults.standard.removeObject(forKey: "dexcom.stepDone")
        }
    }
}
