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

/// The shared module's AgeTier: how old IOB and the check line are, judged on
/// the whole minutes the screen prints. Fresh is green (up to 10 minutes),
/// aging yellow (11 to 15), old red (16 and over, or no time at all).
enum AgeTier: String, Equatable {
    case fresh = "Fresh"
    case aging = "Aging"
    case old = "Old"

    /// A name this build does not know is old, so it is never shown as current.
    init(shared name: String) { self = AgeTier(rawValue: name) ?? .old }
}

/// The navigation bar's line: how old the pump data on screen is ("Pump data
/// 20 minutes ago"), in whole minutes, coloured by the IOB rule. It matches the
/// board's PUMP DATA, not the time of the app's last check. Home shows it only
/// once it is red (`showsOnHome`); it never says "Disconnected".
struct CheckStatusContent: Equatable {

    struct Input: Equatable {
        /// "just now", "1 minute ago", "5 minutes ago" since Tandem last answered, or "".
        var checkedText: String
        /// "9:41 PM", or "".
        var checkedClockText: String
        var checkFreshness: String
        var refreshing: Bool
        /// "Tandem": the source the line follows, for VoiceOver.
        var sourceName: String
        /// The shared module's AgeTier for [checkedText].
        var checkAgeTier: String = AgeTier.old.rawValue
        /// "just now", "1 minute ago", "3 minutes ago" since the pump data on screen, or "" without it.
        var pumpDataWords: String = ""
        /// "9:30 PM", "10/4 9:30 PM", or "": when the pump data on screen is from.
        var pumpDataClockText: String = ""
        /// The shared module's AgeTier for [pumpDataWords]: the line's colour, by the same rule as IOB.
        var pumpDataAgeTier: String = AgeTier.old.rawValue
    }

    /// "Pump data just now", "Pump data 3 minutes ago", "No pump data yet", "Not checked yet", or "Refreshing".
    let text: String
    let freshness: SourceFreshness
    let spoken: String
    /// The colour of a "Pump data ..." line: green to 10 minutes, yellow to 15, red after. Nil otherwise.
    let ageTier: AgeTier?

    /// Whether Home shows the line: only once the pump data on screen is red,
    /// over 15 minutes old. Otherwise Home's bar shows the PumpDash wordmark.
    var showsOnHome: Bool { ageTier == .old }

    init(_ i: Input) {
        let state = SourceFreshness(shared: i.checkFreshness)
        if i.pumpDataWords.isEmpty {
            freshness = .unavailable
            ageTier = nil
            if !i.checkedText.isEmpty {
                text = "No pump data yet"
            } else {
                text = i.refreshing ? "Refreshing" : "Not checked yet"
            }
            var spoken = text
            if !i.checkedText.isEmpty { spoken += ", last successful \(i.sourceName) check \(DayStatsContent.speakable(i.checkedText))" }
            if i.refreshing && !i.checkedText.isEmpty { spoken += ", refreshing" }
            self.spoken = spoken
            return
        }
        freshness = state
        let tier = AgeTier(shared: i.pumpDataAgeTier)
        ageTier = tier
        // Whole minutes since the pump data on screen; the colour says when it is getting old.
        text = "Pump data \(i.pumpDataWords)"
        var spoken = (tier == .fresh ? "Pump data from " : "Pump data delayed, from ") + DayStatsContent.speakable(i.pumpDataWords)
        if !i.pumpDataClockText.isEmpty { spoken += ", at \(i.pumpDataClockText)" }
        if i.refreshing { spoken += ", refreshing" }
        self.spoken = spoken
    }
}
