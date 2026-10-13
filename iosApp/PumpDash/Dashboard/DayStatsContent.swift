import Foundation

/// What the four daily metric cards say, decided from DisplayModel values.
///
/// Plain Swift with no SwiftUI or Kotlin types, so the rules can be checked
/// against real shared-module output without a device. Every number is the
/// shared module's text as it comes; a trailing unit it wrote ("2.35 u") is
/// only split off so the unit can be drawn smaller. Nothing is computed.
struct DayStatsContent: Equatable {

    /// The DisplayModel fields the cards read.
    struct Input: Equatable {
        var averageText: String
        var timeInRangeText: String
        var timeInRangePercent: Int
        var lowLine: Int
        var highLine: Int
        var iobText: String
        var iobIsEstimated: Bool
        var carbsText: String
        var pumpDataText: String
        /// The shared module's pump freshness, judged by the pump's own report time.
        var pumpFreshness: String
        /// The estimated IOB is from a report too old to project.
        var iobWithheld: Bool
        /// The pump has reported since midnight; otherwise today's carbs are unknown.
        var carbsCoverToday: Bool
        /// Hours of the last 24 with readings.
        var statsCoverageHours: Int
        /// Show glucose figures in mmol/L.
        var showMmol: Bool = false
        /// 24-hour average in mmol/L, parallel to [averageText].
        var averageMmolText: String = "---"
        /// Target band in mmol/L, e.g. "3.9–10.0", parallel to [lowLine]/[highLine].
        var rangeMmolText: String = ""
    }

    /// The glucose unit label for the current setting.
    static func unit(_ mmol: Bool) -> String { mmol ? "mmol/L" : "mg/dL" }

    /// Below this, the 24-hour figures say how many hours of readings they come from.
    static let fullCoverageHours = 20

    struct Metric: Equatable, Identifiable {
        enum Kind: String { case average, timeInRange, iob, carbs }

        let kind: Kind
        var id: Kind { kind }
        let label: String
        /// The number as the shared module wrote it, or "---".
        let value: String
        /// Drawn beside the value; nil when there is no value.
        let unit: String?
        let available: Bool
        /// Grey value: unavailable, or a pump value that is no longer current.
        let valueIsMuted: Bool
        /// Where the number comes from, or why there is none.
        let subtitle: String
        let subtitleIsWarning: Bool
        /// "Est." when the value was projected rather than reported.
        let badge: String?
        /// Share of the day in range, for the bar; time in range only.
        let barFraction: Double?
        let spokenLabel: String
        let spokenValue: String
    }

    static let noValue = "---"

    let metrics: [Metric]

    init(_ i: Input) {
        let pumpAge = i.pumpDataText == Self.noValue ? nil : i.pumpDataText
        // Anything but fresh is never presented as current.
        let pumpIsStale = SourceFreshness(shared: i.pumpFreshness) != .fresh
        let partial = i.statsCoverageHours < Self.fullCoverageHours
        let coverage = "\(i.statsCoverageHours) h of readings"
        let spokenCoverage = "\(i.statsCoverageHours) hours of readings"

        let unit = Self.unit(i.showMmol)
        let unitSpoken = i.showMmol ? "millimoles per liter" : "milligrams per deciliter"

        // 24-hour average: the shared module needs 3 hours of readings first.
        // mg/dL and mmol/L go "---" together, so either text gates availability.
        let averageAvailable = i.averageText != Self.noValue
        let averageValue = i.showMmol ? i.averageMmolText : i.averageText
        let average = Metric(
            kind: .average,
            label: "24-hour average",
            value: averageValue,
            unit: averageAvailable ? unit : nil,
            available: averageAvailable,
            valueIsMuted: !averageAvailable,
            subtitle: averageAvailable ? (partial ? "From \(coverage)" : "Last 24 hours") : "Not enough readings",
            subtitleIsWarning: false,
            badge: nil,
            barFraction: nil,
            spokenLabel: "24-hour average glucose",
            spokenValue: averageAvailable
                ? "\(averageValue) \(unitSpoken)\(partial ? ", from \(spokenCoverage)" : "")"
                : "Not available, not enough readings"
        )

        let tirAvailable = i.timeInRangeText != Self.noValue
        let range = i.showMmol && !i.rangeMmolText.isEmpty
            ? "\(i.rangeMmolText) \(unit)"
            : "\(i.lowLine)–\(i.highLine) \(unit)"
        let rangeSpoken = i.showMmol && !i.rangeMmolText.isEmpty
            ? "\(i.rangeMmolText.replacingOccurrences(of: "\u{2013}", with: " to ")) \(unitSpoken)"
            : "between \(i.lowLine) and \(i.highLine) \(unitSpoken)"
        let timeInRange = Metric(
            kind: .timeInRange,
            label: "Time in range",
            value: i.timeInRangeText,
            unit: tirAvailable ? "%" : nil,
            available: tirAvailable,
            valueIsMuted: !tirAvailable,
            subtitle: tirAvailable ? "\(range) · \(partial ? coverage : "24 h")" : "Not enough readings",
            subtitleIsWarning: false,
            badge: nil,
            // Drawn from the same percentage as the number, and never for "---":
            // a missing value must not show as an empty (zero) bar.
            barFraction: tirAvailable ? min(max(Double(i.timeInRangePercent) / 100, 0), 1) : nil,
            spokenLabel: "Time in range, last 24 hours",
            spokenValue: tirAvailable
                ? "\(i.timeInRangeText) percent, \(rangeSpoken)\(partial ? ", from \(spokenCoverage)" : "")"
                : "Not available, not enough readings"
        )

        // IOB: estimated (projected forward from the pump's last report) is
        // marked apart from reported, in the badge and the subtitle.
        // Withheld: projected from a report too old to say anything about now.
        let iobAvailable = i.iobText != Self.noValue && !i.iobWithheld
        let iobSplit = iobAvailable ? Self.split(i.iobText) : (value: Self.noValue, unit: nil)
        let iobWhat: String
        if i.iobIsEstimated {
            iobWhat = pumpIsStale ? "Estimated · last pump data" : "Estimated · pump data"
        } else {
            iobWhat = pumpIsStale ? "Last pump report" : "Pump report"
        }
        let iobSubtitle: String
        if i.iobWithheld && i.iobText != Self.noValue {
            iobSubtitle = "Pump data too old to estimate"
        } else if !iobAvailable {
            iobSubtitle = "No pump data"
        } else if let pumpAge {
            iobSubtitle = i.iobIsEstimated ? "\(iobWhat) \(pumpAge)" : "\(iobWhat) · \(pumpAge)"
        } else {
            // A value with no pump time at all: never presented as current.
            iobSubtitle = "\(i.iobIsEstimated ? "Estimated" : iobWhat) · time unknown"
        }
        let iob = Metric(
            kind: .iob,
            label: "Insulin on board",
            value: iobSplit.value,
            unit: iobAvailable ? iobSplit.unit : nil,
            available: iobAvailable,
            valueIsMuted: !iobAvailable || pumpIsStale,
            subtitle: iobSubtitle,
            subtitleIsWarning: iobAvailable && pumpIsStale,
            badge: iobAvailable && i.iobIsEstimated ? "Est." : nil,
            barFraction: nil,
            spokenLabel: "Insulin on board",
            spokenValue: iobAvailable
                ? "\(Self.speakable(i.iobText)), \(Self.speakable(iobSubtitle))"
                : "Not available, \(iobSubtitle.lowercased())"
        )

        // Today's carbs are known only up to the pump's last report: with no
        // report since midnight, "0 g" would mean no data, not no carbs.
        let carbsReported = i.carbsText != Self.noValue
        let carbsAvailable = carbsReported && i.carbsCoverToday
        let carbsSplit = carbsAvailable ? Self.split(i.carbsText) : (value: Self.noValue, unit: nil)
        let carbsSubtitle: String
        if carbsReported && !i.carbsCoverToday {
            carbsSubtitle = "No pump data yet today"
        } else if !carbsAvailable {
            carbsSubtitle = "No pump data"
        } else if let pumpAge {
            carbsSubtitle = pumpIsStale ? "Last pump data · \(pumpAge)" : "Pump data · \(pumpAge)"
        } else {
            carbsSubtitle = "From pump"
        }
        let carbs = Metric(
            kind: .carbs,
            label: "Carbs today",
            value: carbsSplit.value,
            unit: carbsAvailable ? carbsSplit.unit : nil,
            available: carbsAvailable,
            valueIsMuted: !carbsAvailable || pumpIsStale,
            subtitle: carbsSubtitle,
            subtitleIsWarning: carbsAvailable && pumpIsStale,
            badge: nil,
            barFraction: nil,
            spokenLabel: "Carbs today",
            spokenValue: carbsAvailable
                ? "\(Self.speakable(i.carbsText)), \(Self.speakable(carbsSubtitle))"
                : "Not available, \(carbsSubtitle.lowercased())"
        )

        metrics = [average, timeInRange, iob, carbs]
    }

    /// Units the shared module writes after a value.
    static let knownUnits: Set<String> = ["u", "g", "u/h", "%", "mg/dL"]

    /// "2.35 u" -> ("2.35", "u"). Only a known trailing unit is split off;
    /// anything else is kept whole so it is never shown wrong.
    static func split(_ text: String) -> (value: String, unit: String?) {
        guard let space = text.lastIndex(of: " ") else { return (text, nil) }
        let unit = String(text[text.index(after: space)...])
        guard knownUnits.contains(unit) else { return (text, nil) }
        return (String(text[..<space]), unit)
    }

    /// For VoiceOver only: "2.35 u" -> "2.35 units", "26m ago" -> "26 minutes ago".
    static func speakable(_ text: String) -> String {
        var s = text.replacingOccurrences(of: " · ", with: ", ")
        let words: [(String, String)] = [
            (#"(\d) u/h\b"#, "$1 units per hour"),
            (#"(\d) u\b"#, "$1 units"),
            (#"(\d) g\b"#, "$1 grams"),
            (#"(\d+)d\b"#, "$1 days"),
            (#"(\d+)h\b"#, "$1 hours"),
            (#"(\d+)m\b"#, "$1 minutes"),
            // A whole 1 is singular; 0.1 and 11 are not.
            (#"(?<![\d.])1 (unit|gram|day|hour|minute)s\b"#, "1 $1"),
        ]
        for (pattern, template) in words {
            s = s.replacingOccurrences(of: pattern, with: template, options: .regularExpression)
        }
        return s
    }
}
