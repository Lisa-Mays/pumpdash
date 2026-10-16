import SwiftUI
import PumpDashCore

/// The centre of Home's navigation bar once the pump data on screen is over 15
/// minutes old: "Pump data 20 minutes ago" in red, the same time as PUMP DATA
/// on the board. Until then HomeView shows the PumpDash wordmark there (see
/// `shows`). A refresh in progress adds a spinner beside it and never hides
/// the time.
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
            checkAgeTier: display?.checkAgeTier ?? AgeTier.old.rawValue,
            pumpDataWords: display?.pumpDataWords ?? "",
            pumpDataClockText: display?.pumpDataClockText ?? "",
            pumpDataAgeTier: display?.pumpDataAgeTier ?? AgeTier.old.rawValue
        ))
    }

    /// Whether Home's bar shows this line rather than the wordmark.
    var shows: Bool { content.showsOnHome }

    var body: some View {
        let c = content
        FreshnessLabel(
            text: c.text,
            kind: c.ageTier.map { FreshnessLabel.Kind.age($0) } ?? FreshnessLabel.Kind(c.freshness),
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
