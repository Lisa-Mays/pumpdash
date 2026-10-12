import Foundation

/// What the History tab lists, decided from DisplayModel values.
///
/// Plain Swift with no SwiftUI or Kotlin types, so it can be checked against
/// real shared-module output without a device. Events come from the shared
/// event log at their own times (not the chart's slot times), newest first,
/// with every time, amount and age as the shared module wrote it.
struct HistoryContent: Equatable {

    struct Event: Equatable {
        var epochSeconds: Int64
        /// ChartEventType name: Food, Correction, AutoCorrection, Suspend, SiteChange.
        var type: String
        var timeText: String
        var dayText: String
        var unitsText: String
        var carbsText: String
    }

    struct Input: Equatable {
        var events: [Event]
        var extendedBolusText: String
        var siteAgeText: String
        var cgmSessionAgeText: String
        var lastChargeText: String
        var pumpDataText: String
        /// The shared module's pump freshness, judged by the pump's own report time.
        var pumpFreshness: String
        /// "9:30 PM", "10/4 9:30 PM", or "".
        var pumpDataClockText: String
    }

    struct Row: Equatable, Identifiable {
        let id: String
        let symbol: String
        let title: String
        /// "30 g · 3 u", "1.25 u", or "".
        let detail: String
        /// "8:00 AM", or an age such as "2d 4h ago".
        let time: String
        let spoken: String
    }

    struct Day: Equatable, Identifiable {
        let id: String
        let title: String
        let rows: [Row]
    }

    static let noValue = "---"

    /// An extended bolus the pump reports as still running.
    let running: Row?
    /// Events grouped by day, newest day first.
    let days: [Day]
    /// Most recent site change, sensor start and battery charge, as ages.
    let latest: [Row]
    let hasData: Bool
    /// Pump data exists but the log has no events in its 24 hours.
    let isEmpty: Bool
    let staleNotice: String?
    let footer: String

    init(_ i: Input) {
        hasData = i.pumpDataText != Self.noValue

        let isStale = hasData && SourceFreshness(shared: i.pumpFreshness) == .delayed
        running = i.extendedBolusText.isEmpty ? nil : Row(
            id: "running-extended", symbol: "timer",
            title: isStale ? "Extended bolus running at last report" : "Extended bolus running",
            detail: i.extendedBolusText, time: "",
            spoken: "Extended bolus running, \(DayStatsContent.speakable(i.extendedBolusText))"
        )

        var days: [Day] = []
        var current: (title: String, rows: [Row])?
        for (index, e) in i.events.enumerated() {
            let detail = [e.carbsText, e.unitsText].filter { !$0.isEmpty }.joined(separator: " · ")
            let title = Self.title(for: e.type)
            var spoken = title
            if !detail.isEmpty { spoken += ", \(DayStatsContent.speakable(detail))" }
            spoken += ", \(e.dayText) \(e.timeText)"
            let row = Row(id: "\(e.epochSeconds)-\(e.type)-\(index)", symbol: Self.symbol(for: e.type),
                          title: title, detail: detail, time: e.timeText, spoken: spoken)
            if current?.title == e.dayText {
                current?.rows.append(row)
            } else {
                if let done = current { days.append(Day(id: done.title, title: done.title, rows: done.rows)) }
                current = (e.dayText, [row])
            }
        }
        if let done = current { days.append(Day(id: done.title, title: done.title, rows: done.rows)) }
        self.days = days

        latest = [
            ("site", "bandage", "Site changed", i.siteAgeText),
            ("sensor", "sensor.tag.radiowaves.forward", "Sensor started", i.cgmSessionAgeText),
            ("charge", "battery.100percent.bolt", "Battery charged", i.lastChargeText),
        ].filter { $0.3 != Self.noValue }.map {
            Row(id: $0.0, symbol: $0.1, title: $0.2, detail: "", time: $0.3,
                spoken: "\($0.2), \(DayStatsContent.speakable($0.3))")
        }

        isEmpty = hasData && i.events.isEmpty
        staleNotice = isStale
            ? "Only events up to the pump's last report, \(i.pumpDataText), are listed. Anything since then appears after the next upload."
            : nil
        let when = i.pumpDataClockText.isEmpty ? i.pumpDataText : "\(i.pumpDataText) (\(i.pumpDataClockText))"
        if !hasData {
            footer = "No pump data yet."
        } else {
            footer = "The pump's log of the last 24 hours, as of pump data \(when). "
                + "An extended bolus is listed as a bolus once its extended part finishes."
        }
    }

    static func title(for type: String) -> String {
        switch type {
        case "Food": return "Meal bolus"
        case "Correction": return "Correction bolus"
        case "AutoCorrection": return "Control-IQ correction"
        case "Suspend": return "Insulin suspended"
        case "SiteChange": return "Site change"
        default: return type
        }
    }

    /// One symbol per event type, shared with the chart's markers.
    static func symbol(for type: String) -> String {
        switch type {
        case "Food": return "fork.knife"
        case "Correction": return "syringe"
        case "AutoCorrection": return "wand.and.stars"
        case "Suspend": return "pause.circle"
        case "SiteChange": return "bandage"
        default: return "circle"
        }
    }
}
