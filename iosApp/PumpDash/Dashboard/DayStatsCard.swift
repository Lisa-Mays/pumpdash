import SwiftUI
import PumpDashCore

/// The day at a glance: 24-hour average, time in range, insulin on board and
/// carbs today, as a two-column grid of MetricCards (one column at
/// accessibility text sizes, so nothing is squeezed). A metric shown elsewhere
/// on the screen can be left out; an odd last card spans both columns. What
/// each card says is decided in DayStatsContent from the shared module's values.
struct DayStatsCard: View {
    let display: DisplayModel
    /// Metrics already shown elsewhere on the same screen.
    var excluding: Set<DayStatsContent.Metric.Kind> = []

    @Environment(\.dynamicTypeSize) private var typeSize
    @AppStorage("units.mmol") private var showMmol = false

    private var content: DayStatsContent {
        DayStatsContent(DayStatsContent.Input(display, showMmol: showMmol))
    }

    var body: some View {
        let metrics = content.metrics.filter { !excluding.contains($0.kind) }
        if typeSize.isAccessibilitySize {
            VStack(spacing: Metrics.cardSpacing) {
                ForEach(metrics) { MetricCard(metric: $0) }
            }
        } else {
            Grid(horizontalSpacing: Metrics.cardSpacing, verticalSpacing: Metrics.cardSpacing) {
                ForEach(Array(stride(from: 0, to: metrics.count, by: 2)), id: \.self) { start in
                    GridRow {
                        if start + 1 < metrics.count {
                            MetricCard(metric: metrics[start])
                            MetricCard(metric: metrics[start + 1])
                        } else {
                            // An odd last card takes the full width rather than leaving a hole.
                            MetricCard(metric: metrics[start])
                                .gridCellColumns(2)
                        }
                    }
                }
            }
        }
    }
}

extension DayStatsContent.Input {
    /// The day-metric fields of a DisplayModel, as they come.
    init(_ d: DisplayModel, showMmol: Bool = false) {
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
            statsCoverageHours: Int(d.statsCoverageHours),
            showMmol: showMmol,
            averageMmolText: d.averageMmolText,
            rangeMmolText: d.rangeMmolText
        )
    }
}
