import SwiftUI
import PumpDashCore

/// Trends: the glucose chart at full height, the shared module's description
/// of the recent pattern, the 24-hour metrics, and the zones the chart is
/// coloured by. Everything here already exists; nothing new is computed. The
/// chart window is the same one Home uses, so switching tabs never fetches twice.
struct TrendsView: View {
    @EnvironmentObject private var model: AppModel
    @AppStorage("units.mmol") private var showMmol = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        GeometryReader { geo in
            let screen = ScreenLayout(size: geo.size)
            ScrollView {
                Group {
                    if let d = model.display {
                        if screen.isSplit {
                            // Wide: the chart on the left, the cards on the right.
                            HStack(alignment: .top, spacing: screen.gap) {
                                GlucoseChartView(display: d, hours: model.chartHours, chartHeight: 320, showMmol: showMmol) { model.changeWindow(hours: $0) }
                                    .frame(width: screen.first)
                                VStack(spacing: Metrics.cardSpacing) { cards(d) }
                                    .frame(width: screen.second)
                            }
                        } else {
                            VStack(spacing: Metrics.cardSpacing) { content(d) }
                        }
                    } else {
                        LoadingStateView(message: "Loading readings")
                    }
                }
                .padding(.horizontal, Metrics.pageInset)
                .padding(.top, Spacing.xs)
                .padding(.bottom, Spacing.xl)
                .frame(maxWidth: screen.isSplit ? .infinity : screen.readableWidth)
                .frame(maxWidth: .infinity)
            }
            .animation(Motion.state(reduceMotion: reduceMotion), value: screen)
        }
        .background(Palette.page)
        .navigationTitle("Trends")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                SettingsButton()
            }
        }
        .modifier(CompactBarEdge())
    }

    @ViewBuilder
    private func content(_ d: DisplayModel) -> some View {
        GlucoseChartView(display: d, hours: model.chartHours, chartHeight: 300, showMmol: showMmol) { model.changeWindow(hours: $0) }
        cards(d)
    }

    /// The pattern, the day's metrics and the zones.
    @ViewBuilder
    private func cards(_ d: DisplayModel) -> some View {
        DataCard {
            Text("Recent pattern")
                .textRole(.label)
                .accessibilityAddTraits(.isHeader)
            Text(patternText(d))
                .textRole(.body, color: d.summaryText.isEmpty ? Palette.textSecondary : Palette.textPrimary)
                .fixedSize(horizontal: false, vertical: true)
        }

        let metrics = DayStatsContent(DayStatsContent.Input(d, showMmol: showMmol)).metrics.filter {
            $0.kind == .average || $0.kind == .timeInRange
        }
        ViewThatFits(in: .horizontal) {
            HStack(alignment: .top, spacing: Metrics.cardSpacing) {
                ForEach(metrics) { MetricCard(metric: $0) }
            }
            .fixedSize(horizontal: false, vertical: true)
            VStack(spacing: Metrics.cardSpacing) {
                ForEach(metrics) { MetricCard(metric: $0) }
            }
        }

        zones(d)
    }

    /// The shared module's sentence, or why there is none.
    private func patternText(_ d: DisplayModel) -> String {
        let summary = showMmol ? d.summaryMmolText : d.summaryText
        if !summary.isEmpty { return summary }
        if d.glucoseText == "---" { return "No readings yet." }
        if d.readingIsStale { return "Not described while the reading is not live." }
        return "No clear pattern to describe right now."
    }

    private func zones(_ d: DisplayModel) -> some View {
        let rows = GlucoseZoneRows.rows(
            urgentLow: Int(d.urgentLowLine), low: Int(d.lowLine),
            high: Int(d.highLine), urgentHigh: Int(d.urgentHighLine)
        )
        return DataCard {
            HStack(alignment: .firstTextBaseline) {
                Text("Glucose zones")
                    .textRole(.label)
                    .accessibilityAddTraits(.isHeader)
                Spacer()
                Text("mg/dL")
                    .textRole(.caption)
            }
            VStack(spacing: Spacing.s) {
                ForEach(rows) { row in
                    HStack(spacing: Spacing.s) {
                        Circle()
                            .fill(Palette.zone(row.id).fill)
                            .frame(width: 10, height: 10)
                            .accessibilityHidden(true)
                        Text(row.title)
                            .textRole(.callout, color: Palette.textPrimary)
                        Spacer(minLength: Spacing.xs)
                        Text(row.range)
                            .textRole(.metricInline, color: Palette.textSecondary)
                    }
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel(row.spoken + " milligrams per deciliter")
                }
            }
            Text("The chart's colours and the time-in-range figure use these. Low and high come from your pump profile when it reports them.")
                .textRole(.caption)
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}
