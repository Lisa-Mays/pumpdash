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
    /// app (guideline 5.1.1(i)). Set this to your published URL before
    /// submitting; the Settings link is hidden until it is non-nil.
    static let privacyPolicyURL: URL? = nil // TODO: set to the hosted privacy-policy URL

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

    /// Demo Mode: show sample data instead of the user's. Kept across launches,
    /// so a demo stays a demo until it is turned off in Settings.
    static var demoMode: Bool {
        UserDefaults.standard.bool(forKey: "demo.mode")
    }

    static func setDemoMode(_ on: Bool) {
        UserDefaults.standard.set(on, forKey: "demo.mode")
    }
}
