import SwiftUI
import Charts
import PumpDashCore

/// Glucose line over the window with the range band, an event lane and the
/// basal trace beneath, in one chart container. All points arrive pre-zoned
/// from the shared module; every lane shares one time axis.
///
/// The chart is built from small plain-Swift values (`Plotted`, `Marker`,
/// `Step`) prepared up front, and each layer is its own builder. One large
/// Chart expression over Kotlin types is more than the Swift type checker
/// will solve in reasonable time.
struct GlucoseChartView: View {
    let display: DisplayModel
    let hours: Int
    /// Glucose lane height: 220 on Home, taller on Trends.
    var chartHeight: CGFloat = 220
    let onWindowChange: (Int) -> Void

    private struct Plotted: Identifiable {
        let id: Int
        let date: Date
        let value: Double
        let segment: Int
        let color: Color
        let zoneName: String
    }

    private struct Marker: Identifiable {
        let id: Int
        let date: Date
        let type: String
        let offset: CGFloat
        let label: String
    }

    private struct Step: Identifiable {
        let id: Int
        let date: Date
        let rate: Double
    }

    private static func date(_ epochSeconds: Int64) -> Date {
        Date(timeIntervalSince1970: TimeInterval(epochSeconds))
    }

    private var plotted: [Plotted] {
        var out: [Plotted] = []
        for (i, p) in display.chartPoints.enumerated() {
            out.append(Plotted(
                id: i,
                date: Self.date(p.epochSeconds),
                value: p.value,
                segment: Int(p.segment),
                color: Theme.zoneFill(p.zoneName),
                zoneName: p.zoneName
            ))
        }
        return out
    }

    private var markers: [Marker] {
        var out: [Marker] = []
        for (i, m) in display.chartMarkers.enumerated() {
            out.append(Marker(
                id: i,
                date: Self.date(m.epochSeconds),
                type: m.type,
                offset: CGFloat(m.fan) * 12,
                label: m.label
            ))
        }
        return out
    }

    private var steps: [Step] {
        var out: [Step] = []
        for (i, b) in display.basalPoints.enumerated() {
            out.append(Step(id: i, date: Self.date(b.epochSeconds), rate: b.value))
        }
        return out
    }

    /// Set by the shared module: window start to the newest reading (or now)
    /// plus a little room, the same for every lane.
    private var domain: ClosedRange<Date> {
        let start = Self.date(display.chartStartEpochSeconds)
        let end = Self.date(display.chartEndEpochSeconds)
        let floor = start.addingTimeInterval(60)
        return start...(end > floor ? end : floor)
    }

    private var yTop: Double {
        var highest = 200.0
        for p in display.chartPoints where p.value > highest { highest = p.value }
        return max(300.0, highest + 20.0)
    }

    private var lowLine: Double { Double(display.lowLine) }
    private var highLine: Double { Double(display.highLine) }

    private var yAxisValues: [Double] {
        [Double(display.urgentLowLine), lowLine, highLine, Double(display.urgentHighLine), 300.0]
    }

    /// Every lane reserves the same width for its y-axis labels, so a time on
    /// one lane sits exactly above the same time on the others.
    @ScaledMetric(relativeTo: .caption2) private var axisLabelWidth: CGFloat = 30

    /// Marker labels are readable at 3 and 6 hours; wider windows show symbols only.
    private var showMarkerLabels: Bool { hours <= 6 }

    private static let windows: [SegmentOption<Int>] = [3, 6, 12, 24].map {
        SegmentOption(value: $0, label: "\($0)h", spoken: "\($0) hours")
    }

    /// "Glucose chart, last 3 hours: 36 readings, … Newest 131 at 9:40 PM, in range."
    private var spokenOverview: String {
        let newest = display.chartPoints.last.map {
            Self.date($0.epochSeconds).formatted(date: .omitted, time: .shortened)
        } ?? ""
        let summary = ChartAccessibility.summary(
            values: display.chartPoints.map(\.value),
            zones: display.chartPoints.map(\.zoneName),
            newestTime: newest
        )
        return "\(ChartAccessibility.label(hours: hours)): \(summary)"
    }

    var body: some View {
        ChartContainer("Glucose", summary: spokenOverview) {
            SegmentedPicker(
                title: "Chart window",
                options: Self.windows,
                selection: Binding(get: { hours }, set: { onWindowChange($0) })
            )
        } content: {
            glucoseChart
            // Events have their own lane, so a marker never covers a reading near the floor.
            if !markers.isEmpty {
                eventLane
            }
            // Basal arrives bounded: from the window start to the pump's last
            // report. Past that the delivered rate is unknown, so nothing is drawn.
            if display.basalPoints.count >= 2 {
                basalChart
            }
        } footer: {
            // The axis is always mg/dL, whatever unit the hero shows, so it is said.
            Text(footerText)
                .textRole(.caption)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    /// "Glucose, mg/dL", then the basal lane and where it stops (the pump's last report).
    private var footerText: String {
        guard display.basalPoints.count >= 2 else { return "Glucose, mg/dL" }
        let basal = display.pumpDataClockText.isEmpty
            ? "Basal, u/h"
            : "Basal, u/h · pump data to \(display.pumpDataClockText)"
        return "Glucose, mg/dL · \(basal)"
    }

    private var glucoseChart: some View {
        Chart {
            rangeBand
            glucoseLine
        }
        .chartXScale(domain: domain)
        .chartYScale(domain: 40.0...yTop)
        .chartYAxis {
            AxisMarks(position: .trailing, values: yAxisValues) { value in
                AxisGridLine()
                    .foregroundStyle(Palette.gridLine)
                AxisValueLabel {
                    if let v = value.as(Double.self) {
                        Text(verbatim: "\(Int(v))")
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(Palette.textSecondary)
                            .frame(width: axisLabelWidth, alignment: .trailing)
                    }
                }
            }
        }
        .chartXAxis {
            AxisMarks(values: .automatic(desiredCount: 4)) { _ in
                AxisGridLine()
                    .foregroundStyle(Palette.gridLine)
                AxisValueLabel(format: .dateTime.hour().minute())
                    .font(.caption2)
                    .foregroundStyle(Palette.textSecondary)
            }
        }
        .frame(height: chartHeight)
        // VoiceOver: the overview is on the heading above; here each reading is read
        // with its time, value and zone in words, and the system audio graph stays intact.
    }

    @ChartContentBuilder
    private var rangeBand: some ChartContent {
        RectangleMark(
            xStart: .value("Start", domain.lowerBound),
            xEnd: .value("End", domain.upperBound),
            yStart: .value("Low", lowLine),
            yEnd: .value("High", highLine)
        )
        .foregroundStyle(Theme.zoneFill("InRange").opacity(0.10))
        .accessibilityHidden(true)

        RuleMark(y: .value("Low", lowLine))
            .lineStyle(StrokeStyle(lineWidth: 1, dash: [4, 4]))
            .foregroundStyle(Theme.zoneFill("Low").opacity(0.6))
            .accessibilityHidden(true)

        RuleMark(y: .value("High", highLine))
            .lineStyle(StrokeStyle(lineWidth: 1, dash: [4, 4]))
            .foregroundStyle(Theme.zoneFill("High").opacity(0.6))
            .accessibilityHidden(true)
    }

    /// One series per segment: the line breaks across any gap over 15 minutes
    /// instead of drawing data that does not exist.
    @ChartContentBuilder
    private var glucoseLine: some ChartContent {
        ForEach(plotted) { p in
            LineMark(
                x: .value("Time", p.date),
                y: .value("mg/dL", p.value),
                series: .value("Segment", p.segment)
            )
            .interpolationMethod(.monotone)
            .foregroundStyle(Palette.glucoseLine)
            // Each reading is read once, from its point.
            .accessibilityHidden(true)

            PointMark(
                x: .value("Time", p.date),
                y: .value("mg/dL", p.value)
            )
            .symbolSize(18)
            .foregroundStyle(p.color)
            .accessibilityLabel(p.date.formatted(date: .omitted, time: .shortened))
            .accessibilityValue(ChartAccessibility.pointValue(p.value, zoneName: p.zoneName))
        }
    }

    /// Event markers in their own lane: monochrome symbols, one per event
    /// type (the same as History), fanned out where they share a slot.
    private var eventLane: some View {
        Chart {
            ForEach(markers) { m in
                PointMark(
                    x: .value("Time", m.date),
                    y: .value("Lane", 0.0)
                )
                .symbol {
                    EventMarkerGlyph(type: m.type)
                        .font(.caption)
                        .offset(x: m.offset)
                }
                .annotation(position: .top, spacing: Spacing.tight) {
                    if showMarkerLabels {
                        Text(m.label)
                            .font(.caption2)
                            .foregroundStyle(Palette.textSecondary)
                            .fixedSize()
                            .offset(x: m.offset)
                    }
                }
            }
        }
        .chartXScale(domain: domain)
        .chartYScale(domain: -1.0...1.0)
        .chartXAxis(.hidden)
        .chartYAxis {
            AxisMarks(position: .trailing, values: [0.0]) { _ in
                AxisValueLabel {
                    Color.clear.frame(width: axisLabelWidth, height: 1)
                }
            }
        }
        .frame(height: showMarkerLabels ? 40 : 24)
        // Every event is listed, with its exact time, in History.
        .accessibilityHidden(true)
    }

    private var basalChart: some View {
        Chart {
            ForEach(steps) { s in
                AreaMark(
                    x: .value("Time", s.date),
                    y: .value("u/h", s.rate)
                )
                .interpolationMethod(.stepEnd)
                .foregroundStyle(Palette.basal.opacity(0.18))
                .accessibilityHidden(true)

                LineMark(
                    x: .value("Time", s.date),
                    y: .value("u/h", s.rate)
                )
                .interpolationMethod(.stepEnd)
                .foregroundStyle(Palette.basal)
                .accessibilityLabel(s.date.formatted(date: .omitted, time: .shortened))
                .accessibilityValue(ChartAccessibility.basalValue(s.rate))
            }
        }
        .chartXScale(domain: domain)
        .chartYAxis {
            AxisMarks(position: .trailing, values: .automatic(desiredCount: 2)) { value in
                AxisGridLine()
                    .foregroundStyle(Palette.gridLine)
                AxisValueLabel {
                    if let v = value.as(Double.self) {
                        Text(verbatim: v.formatted(.number.precision(.fractionLength(0...2))))
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(Palette.textSecondary)
                            .frame(width: axisLabelWidth, alignment: .trailing)
                    }
                }
            }
        }
        .chartXAxis(.hidden)
        .frame(height: 50)
        // The footer below names this lane and where it stops.
    }
}
