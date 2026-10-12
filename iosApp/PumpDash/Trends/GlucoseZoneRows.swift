import Foundation

/// The glucose zones the app colours by, as ranges of whole mg/dL values,
/// read from the four thresholds in DisplayModel.
///
/// Plain Swift so it can be checked value by value against the shared
/// module's GlucoseMath.zoneFor. That rule checks in range (low...high)
/// first, so when the urgent-low threshold equals the low threshold the
/// threshold value itself is in range; and a zone with no values (the pump's
/// high equal to the urgent-high line) is left out rather than shown empty.
enum GlucoseZoneRows {

    struct Row: Equatable, Identifiable {
        /// Zone name as the shared module sends it ("UrgentLow" ... "UrgentHigh").
        let id: String
        let title: String
        /// "55 or below", "56–69", "70–180", "181–250", "above 250".
        let range: String
        let spoken: String
    }

    static func rows(urgentLow: Int, low: Int, high: Int, urgentHigh: Int) -> [Row] {
        let urgentLowTop = min(urgentLow, low - 1)
        var rows: [Row] = [
            Row(id: "UrgentLow", title: "Urgent low", range: "\(urgentLowTop) or below",
                spoken: "Urgent low, \(urgentLowTop) or below"),
        ]
        if urgentLowTop + 1 <= low - 1 {
            rows.append(Row(id: "Low", title: "Low", range: "\(urgentLowTop + 1)–\(low - 1)",
                            spoken: "Low, \(urgentLowTop + 1) to \(low - 1)"))
        }
        rows.append(Row(id: "InRange", title: "In range", range: "\(low)–\(high)",
                        spoken: "In range, \(low) to \(high)"))
        if high + 1 <= urgentHigh {
            rows.append(Row(id: "High", title: "High", range: "\(high + 1)–\(urgentHigh)",
                            spoken: "High, \(high + 1) to \(urgentHigh)"))
        }
        rows.append(Row(id: "UrgentHigh", title: "Urgent high", range: "above \(urgentHigh)",
                        spoken: "Urgent high, above \(urgentHigh)"))
        return rows
    }
}
