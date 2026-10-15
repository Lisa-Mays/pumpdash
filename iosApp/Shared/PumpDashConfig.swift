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
    /// minutes once it is linked to the user's Tandem Source account.
    static let sugarmateDownloadURL: URL? = URL(string: "https://download.sugarmate.io/")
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

    // MARK: upload rhythm

    /// The user says Sugarmate is linked to their Tandem Source account, so the
    /// pump uploads about every 5 minutes and PumpDash polls to match.
    static var fiveMinuteUploadsConfirmed: Bool {
        UserDefaults.standard.bool(forKey: "uploads.fiveMinuteConfirmed")
    }

    static func setFiveMinuteUploadsConfirmed(_ on: Bool) {
        UserDefaults.standard.set(on, forKey: "uploads.fiveMinuteConfirmed")
    }

    /// When the hourly-uploads suggestion was last put away; it comes back after a week.
    static var sugarmatePromptDismissedAt: Date? {
        UserDefaults.standard.object(forKey: "sugarmatePrompt.dismissedAt") as? Date
    }

    static func recordSugarmatePromptDismissed() {
        UserDefaults.standard.set(Date(), forKey: "sugarmatePrompt.dismissedAt")
    }

    static func clearSugarmatePromptDismissed() {
        UserDefaults.standard.removeObject(forKey: "sugarmatePrompt.dismissedAt")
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
}
