import Foundation

/// What VoiceOver says for the glucose chart: a one-line overview of the
/// window, and each reading's value and zone in words. Plain Swift so it can
/// be checked against real shared-module output. Values are the plotted
/// whole mg/dL numbers as they come; nothing is converted or averaged.
enum ChartAccessibility {

    /// The zone in words, from the shared module's zone name, or "" for one this build does not know.
    static func zoneWord(_ zoneName: String) -> String {
        switch zoneName {
        case "UrgentLow": return "urgent low"
        case "Low": return "low"
        case "InRange": return "in range"
        case "High": return "high"
        case "UrgentHigh": return "urgent high"
        default: return ""
        }
    }

    /// The unit in words.
    static func unitWords(_ mmol: Bool) -> String {
        mmol ? "millimoles per liter" : "milligrams per deciliter"
    }

    /// A reading in the chosen unit: whole mg/dL, or one decimal mmol/L.
    static func number(_ value: Double, mmol: Bool) -> String {
        mmol ? String(format: "%.1f", value) : "\(Int(value.rounded()))"
    }

    /// One reading: "131 milligrams per deciliter, in range".
    static func pointValue(_ value: Double, zoneName: String, mmol: Bool = false) -> String {
        let word = zoneWord(zoneName)
        let num = "\(number(value, mmol: mmol)) \(unitWords(mmol))"
        return word.isEmpty ? num : "\(num), \(word)"
    }

    /// "Glucose chart, last 3 hours".
    static func label(hours: Int) -> String {
        "Glucose chart, last \(hours) \(hours == 1 ? "hour" : "hours")"
    }

    /// "36 readings, lowest 98, highest 142 milligrams per deciliter. Newest 131 at 9:40 PM, in range."
    /// [values] and [zones] are the plotted points, oldest first; [newestTime] is the newest
    /// point's clock time, so an old reading is never read out as if it were current.
    static func summary(values: [Double], zones: [String], newestTime: String, mmol: Bool = false) -> String {
        guard let newest = values.last, let lowest = values.min(), let highest = values.max() else {
            return "No readings in this window"
        }
        let unit = unitWords(mmol)
        let count = values.count == 1 ? "1 reading" : "\(values.count) readings"
        let range = lowest == highest
            ? "\(number(lowest, mmol: mmol)) \(unit)"
            : "lowest \(number(lowest, mmol: mmol)), highest \(number(highest, mmol: mmol)) \(unit)"
        let word = zoneWord(zones.last ?? "")
        let at = newestTime.isEmpty ? "" : " at \(newestTime)"
        let latest = word.isEmpty ? "Newest \(number(newest, mmol: mmol))\(at)" : "Newest \(number(newest, mmol: mmol))\(at), \(word)"
        return "\(count), \(range). \(latest)."
    }

    /// One basal step: "0.85 units per hour".
    static func basalValue(_ rate: Double) -> String {
        "\(DayStatsContent.speakable(basalText(rate)))"
    }

    /// A basal rate as written on screen: "0.85 u/h".
    static func basalText(_ rate: Double) -> String {
        "\(trimmed(rate)) u/h"
    }

    /// 0.850 -> "0.85", 1.0 -> "1": the rate as plotted, without trailing zeros.
    private static func trimmed(_ v: Double) -> String {
        let r = (v * 1000).rounded() / 1000
        if r == r.rounded() { return String(Int(r)) }
        var s = String(r)
        while s.hasSuffix("0") { s.removeLast() }
        return s
    }
}
