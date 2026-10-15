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

/// The navigation bar's line: when the app last heard back from Tandem.
/// This is the app's check, not the age of any
/// reading; the hero and the pump card carry those. Once Tandem has missed
/// more than two uploads in a row it reads "Disconnected - Stale Data" in red instead.
struct CheckStatusContent: Equatable {

    struct Input: Equatable {
        /// "just now" / "2m ago" since Tandem last answered, or "".
        var checkedText: String
        /// "9:41 PM", or "".
        var checkedClockText: String
        var checkFreshness: String
        var refreshing: Bool
        /// "Tandem": the source the line follows, for VoiceOver.
        var sourceName: String
        /// The shared module's flag: Tandem has missed more than two uploads in a row.
        var tandemUpdatesMissed: Bool = false
    }

    /// "Checked 2m ago", "Last check 20m ago", "Disconnected - Stale Data", "Not checked yet", or "Refreshing".
    let text: String
    let freshness: SourceFreshness
    let spoken: String
    /// Drawn in the critical red: Tandem updates have stopped.
    let critical: Bool

    init(_ i: Input) {
        let state = SourceFreshness(shared: i.checkFreshness)
        // While a refresh is running Tandem may be about to answer (the app was
        // in the background), so the line waits for it before turning red.
        if i.tandemUpdatesMissed && !i.refreshing {
            freshness = .delayed
            critical = true
            text = "Disconnected - Stale Data"
            var spoken = "Disconnected, stale data. Tandem has missed more than two updates in a row"
            if !i.checkedText.isEmpty {
                spoken += ", last successful Tandem check \(DayStatsContent.speakable(i.checkedText))"
                if !i.checkedClockText.isEmpty { spoken += ", at \(i.checkedClockText)" }
            }
            self.spoken = spoken
            return
        }
        critical = false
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
