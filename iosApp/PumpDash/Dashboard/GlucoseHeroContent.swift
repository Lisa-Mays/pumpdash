import Foundation

/// Everything the glucose hero says, decided from DisplayModel values.
///
/// Plain Swift with no SwiftUI or Kotlin types, so the wording rules can be
/// checked against real shared-module output without a device. Every number,
/// age and trend word comes from the shared module as it is; this only picks
/// which of them to show where. Nothing here computes, rounds or converts a
/// glucose value.
struct GlucoseHeroContent: Equatable {

    /// The DisplayModel fields the hero reads, plus the unit preference.
    struct Input: Equatable {
        var glucoseText: String
        var glucoseMmolText: String
        var zoneName: String
        var zoneLabel: String
        var trendLevel: String
        var trendArrow: String
        var trendText: String
        var deltaText: String
        /// "+0.3 mmol/L" against the previous sample, parallel to [deltaText].
        var deltaMmolText: String = ""
        var readingAgeText: String
        var readingClockText: String
        var readingIsStale: Bool
        var glucoseSource: String
        var summaryText: String
        /// [summaryText] with its glucose change in mmol/L, parallel to [summaryText].
        var summaryMmolText: String = ""
        var showMmol: Bool
        /// The shared module's CGM freshness: "Fresh", "Delayed" or "Unavailable".
        var cgmFreshness: String
        /// "2m ago" since Tandem last answered, or "".
        var pumpCheckedText: String
    }

    /// The status chip beside the trend. Never colour alone: each case has its
    /// own word, icon and fill style.
    enum Chip: Equatable {
        case none
        /// Not used by the hero any more (a delayed reading keeps its zone chip and
        /// says "Delayed" on its age line); kept for any screen that wants the word.
        case notLive
        case inRange
        /// Out of range, with the shared module's word ("LOW", "URGENT HIGH").
        case outOfRange(label: String, urgent: Bool)
    }

    static let noValue = "---"
    static let unknownTrend = "Unknown"

    /// A minus before a number as a true minus sign (−5), not a hyphen.
    static func trueMinus(_ text: String) -> String {
        text.replacingOccurrences(of: "-(?=\\d)", with: "\u{2212}", options: .regularExpression)
    }

    let value: String
    let unit: String
    /// A current-enough reading is shown as the value. False with no reading,
    /// and with one too old to stand as the current value.
    let hasReading: Bool
    let freshness: SourceFreshness
    /// "Last reading 120 mg/dL · 1h 1m ago" when the newest reading is too old to show, or "".
    let lastReadingLine: String
    /// Grey value and arrow: only when readings have stopped (no current
    /// value to show). A late reading keeps its zone colour and is [delayed].
    let dimmed: Bool
    /// The reading is late or the link is down: shown in its zone colour, with
    /// "Delayed" and a warning icon on the age line, so it never reads as live.
    let delayed: Bool
    let zoneName: String
    let chip: Chip
    /// "Rising slightly · +5 mg/dL", "Trend unavailable", "No reading", or "".
    let trendLine: String
    /// The small line under the number, with a sensor icon: where the reading
    /// came from and how old it is. "CGM · 3 minutes ago" (Dexcom Share),
    /// "CGM via pump · 4 minutes ago", "Delayed · CGM via pump · 14 minutes ago", or "".
    let ageLine: String
    /// `ageLine` is late: a warning icon and the caution colour.
    let ageIsWarning: Bool
    /// "Reading taken at 11:42 PM", shown on request, or "".
    let clockLine: String
    /// "Pump data checked 1m ago", shown on request, or "". The app's check, not the reading's age.
    let checkLine: String
    /// The shared module's longer sentence, shown on request, or "".
    let summary: String
    /// [summary] for VoiceOver: "u IOB (est.)" read as words.
    let spokenSummary: String
    /// One sentence for VoiceOver with everything above, the exact time included.
    let spokenLabel: String

    init(_ i: Input) {
        freshness = SourceFreshness(shared: i.cgmFreshness)
        let anyReading = i.glucoseText != Self.noValue
        // Past the unavailable cutoff the old value is not shown as the current one.
        hasReading = anyReading && freshness != .unavailable
        delayed = hasReading && (i.readingIsStale || freshness != .fresh)
        dimmed = !hasReading
        let shown = i.showMmol ? i.glucoseMmolText : i.glucoseText
        value = hasReading ? shown : Self.noValue
        unit = i.showMmol ? "mmol/L" : "mg/dL"
        zoneName = i.zoneName
        let source = i.glucoseSource == "Pump" ? "CGM via pump" : "CGM"
        lastReadingLine = (anyReading && !hasReading && !i.readingAgeText.isEmpty)
            ? "Last reading \(shown) \(unit) · \(Self.ageOnly(i.readingAgeText))"
            : ""

        if !hasReading {
            chip = .none
        } else if i.zoneName == "InRange" {
            chip = .inRange
        } else if !i.zoneLabel.isEmpty {
            chip = .outOfRange(label: i.zoneLabel, urgent: Self.isUrgent(i.zoneName))
        } else {
            chip = .none
        }

        // The shared module decides when a trend exists: it blanks the trend
        // once the reading itself is stale, and keeps it for a recent reading
        // whose link is down. The hero follows that decision exactly.
        // The delta beside the trend follows the chosen unit, so it never reads
        // "+5 mg/dL" next to a mmol/L number. A falling delta gets a true minus sign.
        let deltaShown = Self.trueMinus(i.showMmol ? i.deltaMmolText : i.deltaText)
        let hasTrend = !i.trendText.isEmpty && i.trendLevel != Self.unknownTrend
        if !hasReading {
            trendLine = anyReading ? "No recent reading" : "No reading"
        } else if hasTrend {
            trendLine = deltaShown.isEmpty ? i.trendText : "\(i.trendText) · \(deltaShown)"
        } else {
            trendLine = "Trend unavailable"
        }

        if hasReading && !i.readingAgeText.isEmpty {
            ageLine = delayed
                ? "Delayed · \(source) · \(Self.ageOnly(i.readingAgeText))"
                : "\(source) · \(i.readingAgeText)"
        } else {
            ageLine = ""
        }
        ageIsWarning = delayed
        clockLine = i.readingClockText.isEmpty ? "" : "Reading taken at \(i.readingClockText)"
        checkLine = i.pumpCheckedText.isEmpty ? "" : "Pump data checked \(i.pumpCheckedText)"
        let summaryShown = i.showMmol ? i.summaryMmolText : i.summaryText
        summary = hasReading ? Self.trueMinus(summaryShown) : ""
        spokenSummary = Self.speakable(summary
            .replacingOccurrences(of: " • ", with: ", ")
            .replacingOccurrences(of: " u IOB (est.)", with: " units insulin on board, estimated")
            .replacingOccurrences(of: " u IOB", with: " units insulin on board"))

        var spoken: [String] = []
        if hasReading {
            spoken.append("Glucose \(value) \(i.showMmol ? "millimoles per liter" : "milligrams per deciliter")")
            switch chip {
            case .notLive: spoken.append("not live")
            case .inRange: spoken.append("in range")
            case .outOfRange(let label, _): spoken.append(label.lowercased())
            case .none: break
            }
            if !trendLine.isEmpty { spoken.append(Self.speakable(trendLine)) }
            if !ageLine.isEmpty {
                spoken.append("\(delayed ? "delayed, " : "")\(source) reading \(Self.speakable(Self.ageOnly(i.readingAgeText)))")
            }
            if !i.readingClockText.isEmpty { spoken.append("taken at \(i.readingClockText)") }
        } else if !lastReadingLine.isEmpty {
            spoken.append("Glucose, no recent reading")
            spoken.append("last reading \(shown) \(i.showMmol ? "millimoles per liter" : "milligrams per deciliter") from \(source), \(Self.speakable(Self.ageOnly(i.readingAgeText)))")
            if !i.readingClockText.isEmpty { spoken.append("taken at \(i.readingClockText)") }
        } else {
            spoken.append("Glucose, no reading")
        }
        spokenLabel = spoken.joined(separator: ", ")
    }

    /// "1h 1m ago · stale" -> "1h 1m ago": the qualifier says what the line already says.
    static func ageOnly(_ ageText: String) -> String {
        ageText.components(separatedBy: " · ").first ?? ageText
    }

    static func isUrgent(_ zoneName: String) -> Bool {
        zoneName == "UrgentLow" || zoneName == "UrgentHigh"
    }

    /// SF Symbol for the shared module's trend level name, and whether it is
    /// drawn twice (the CGM double arrow). nil for "Unknown" and for any
    /// level this build does not know; the view then shows the shared arrow
    /// character as it is, so a direction is never guessed.
    static func trendSymbol(_ level: String) -> (name: String, double: Bool)? {
        switch level {
        case "RisingFast": return ("arrow.up", true)
        case "Rising": return ("arrow.up", false)
        case "RisingSlightly": return ("arrow.up.right", false)
        case "Steady": return ("arrow.right", false)
        case "FallingSlightly": return ("arrow.down.right", false)
        case "Falling": return ("arrow.down", false)
        case "FallingFast": return ("arrow.down", true)
        default: return nil
        }
    }

    private static func speakable(_ text: String) -> String {
        // "1h 15m ago" reads as "1 hour 15 minutes ago".
        DayStatsContent.speakable(text
            .replacingOccurrences(of: "mg/dL", with: "milligrams per deciliter")
            .replacingOccurrences(of: "mmol/L", with: "millimoles per liter"))
    }
}
