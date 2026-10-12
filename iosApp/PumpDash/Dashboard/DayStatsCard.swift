import SwiftUI
import PumpDashCore

/// The day at a glance: 24-hour average, time in range, insulin on board and
/// carbs today, as a two-column grid of MetricCards (one column at
/// accessibility text sizes, so nothing is squeezed). What each card says is
/// decided in DayStatsContent from the shared module's values.
struct DayStatsCard: View {
    let display: DisplayModel

    @Environment(\.dynamicTypeSize) private var typeSize

    private var content: DayStatsContent {
        DayStatsContent(DayStatsContent.Input(display))
    }

    var body: some View {
        let metrics = content.metrics
        if typeSize.isAccessibilitySize {
            VStack(spacing: Metrics.cardSpacing) {
                ForEach(metrics) { MetricCard(metric: $0) }
            }
        } else {
            Grid(horizontalSpacing: Metrics.cardSpacing, verticalSpacing: Metrics.cardSpacing) {
                ForEach(Array(stride(from: 0, to: metrics.count, by: 2)), id: \.self) { start in
                    GridRow {
                        MetricCard(metric: metrics[start])
                        if start + 1 < metrics.count {
                            MetricCard(metric: metrics[start + 1])
                        }
                    }
                }
            }
        }
    }
}

extension DayStatsContent.Input {
    /// The day-metric fields of a DisplayModel, as they come.
    init(_ d: DisplayModel) {
        self.init(
            averageText: d.averageText,
            timeInRangeText: d.timeInRangeText,
            timeInRangePercent: Int(d.timeInRangePercent),
            lowLine: Int(d.lowLine),
            highLine: Int(d.highLine),
            iobText: d.iobText,
            iobIsEstimated: d.iobIsEstimated,
            carbsText: d.carbsText,
            pumpDataText: d.pumpDataText,
            pumpFreshness: d.pumpFreshness,
            iobWithheld: d.iobWithheld,
            carbsCoverToday: d.carbsCoverToday,
            statsCoverageHours: Int(d.statsCoverageHours)
        )
    }
}
