import Foundation

/// The shared module's per-source freshness: the CGM reading, the pump data
/// and the app's own checks are each judged on their own cadence there, and
/// shown here as they come.
enum SourceFreshness: String, Equatable {
    case fresh = "Fresh"
    case delayed = "Delayed"
    case unavailable = "Unavailable"

    /// A name this build does not know is treated as delayed, so it is never shown as current.
    init(shared name: String) { self = SourceFreshness(rawValue: name) ?? .delayed }
}

/// The navigation bar's line: when the app last heard back from Dexcom or
/// Tandem. This is the app's check, not the age of any reading; the hero
/// and the pump card carry those.
struct CheckStatusContent: Equatable {

    struct Input: Equatable {
        /// "just now" / "2m ago" since the primary source (Dexcom when set up, else Tandem) last answered, or "".
        var checkedText: String
        /// "9:41 PM", or "".
        var checkedClockText: String
        var checkFreshness: String
        var refreshing: Bool
        /// "Dexcom" or "Tandem": the source the line follows, for VoiceOver.
        var sourceName: String
    }

    /// "Checked 2m ago", "Last check 20m ago", "Not checked yet", or "Refreshing".
    let text: String
    let freshness: SourceFreshness
    let spoken: String

    init(_ i: Input) {
        let state = SourceFreshness(shared: i.checkFreshness)
        if i.checkedText.isEmpty {
            freshness = .unavailable
            text = i.refreshing ? "Refreshing" : "Not checked yet"
            spoken = i.refreshing ? "Refreshing" : "Not checked yet"
            return
        }
        freshness = state
        switch state {
        case .fresh: text = "Checked \(i.checkedText)"
        case .delayed, .unavailable: text = "Last check \(i.checkedText)"
        }
        let check = "successful \(i.sourceName) check \(DayStatsContent.speakable(i.checkedText))"
        var spoken = state == .fresh ? "Last \(check)" : "Checks delayed, last \(check)"
        if !i.checkedClockText.isEmpty { spoken += ", at \(i.checkedClockText)" }
        if i.refreshing { spoken += ", refreshing" }
        self.spoken = spoken
    }
}
