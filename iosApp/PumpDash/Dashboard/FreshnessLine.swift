import SwiftUI
import PumpDashCore

/// The centre of Home's navigation bar: when the app last heard back from
/// Tandem ("Checked 5 minutes ago"), green up to 10 minutes, yellow to 15 and
/// red after, and "Disconnected - Stale Data" in red once Tandem
/// has missed more than two uploads in a row. This is the app's check, not the age of any reading:
/// the glucose hero and the pump card date their own values. A refresh in
/// progress adds a spinner beside it and never hides the time.
struct FreshnessLine: View {
    let display: DisplayModel?
    let refreshing: Bool
    /// The source the line follows: Tandem.
    let sourceName: String

    private var content: CheckStatusContent {
        CheckStatusContent(.init(
            checkedText: display?.checkedText ?? "",
            checkedClockText: display?.checkedClockText ?? "",
            checkFreshness: display?.checkFreshness ?? SourceFreshness.unavailable.rawValue,
            refreshing: refreshing,
            sourceName: sourceName,
            tandemUpdatesMissed: display?.tandemUpdatesMissed ?? false,
            checkAgeTier: display?.checkAgeTier ?? AgeTier.old.rawValue
        ))
    }

    var body: some View {
        let c = content
        FreshnessLabel(
            text: c.text,
            kind: c.critical ? .late(critical: true) : (c.ageTier.map { FreshnessLabel.Kind.age($0) } ?? FreshnessLabel.Kind(c.freshness)),
            refreshing: refreshing
        )
        .lineLimit(1)
        .minimumScaleFactor(0.8)
        // The bar has a fixed height. Past this size, a long press shows the
        // text in the system's large content viewer instead of clipping it.
        .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
        .accessibilityShowsLargeContentViewer()
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(c.spoken)
    }
}
