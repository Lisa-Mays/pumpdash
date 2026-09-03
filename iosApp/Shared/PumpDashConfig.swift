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
}
