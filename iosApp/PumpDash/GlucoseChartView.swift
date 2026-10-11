import SwiftUI
import Charts
import PumpDashCore

/// Glucose line over the window with the range band, event markers and the
/// basal trace beneath. All points arrive pre-zoned from the shared module.
///
/// The chart is built from small plain-Swift values (`Plotted`, `Marker`,
/// `Step`) prepared up front, and each layer is its own builder. One large
/// Chart expression over Kotlin types is more than the Swift type checker
/// will solve in reasonable time.
struct GlucoseChartView: View {
    let display: DisplayModel
    let hours: Int
    let onWindowChange: (Int) -> Void

    private struct Plotted: Identifiable {
        let id: Int
        let date: Date
        let value: Double
        let segment: Int
        let color: Color
    }

    private struct Marker: Identifiable {
        let id: Int
        let date: Date
        let symbol: String
        let color: Color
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
                color: Theme.zoneColor(p.zoneName)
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
                symbol: Theme.markerSymbol(m.type),
                color: Theme.markerColor(m.type),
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

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            header
            glucoseChart
            // Basal arrives bounded: from the window start to the pump's last
            // report. Past that the delivered rate is unknown, so nothing is drawn.
            if display.basalPoints.count >= 2 {
                basalChart
                Text("Basal, u/h").font(.caption2).foregroundStyle(.secondary)
            }
        }
        .padding()
        .background(.thinMaterial, in: RoundedRectangle(cornerRadius: 16))
    }

    private var header: some View {
        HStack {
            Text("Glucose").font(.headline)
            Spacer()
            Picker("Window", selection: Binding(get: { hours }, set: { onWindowChange($0) })) {
                Text("3h").tag(3)
                Text("6h").tag(6)
                Text("12h").tag(12)
                Text("24h").tag(24)
            }
            .pickerStyle(.segmented)
            .frame(width: 200)
        }
    }

    private var glucoseChart: some View {
        Chart {
            rangeBand
            glucoseLine
            eventMarkers
        }
        .chartXScale(domain: domain)
        .chartYScale(domain: 40.0...yTop)
        .chartYAxis {
            AxisMarks(values: yAxisValues) { _ in
                AxisGridLine()
                AxisValueLabel()
            }
        }
        .chartXAxis {
            AxisMarks(values: .automatic(desiredCount: 4)) { _ in
                AxisGridLine()
                AxisValueLabel(format: .dateTime.hour().minute())
            }
        }
        .frame(height: 220)
    }

    @ChartContentBuilder
    private var rangeBand: some ChartContent {
        RectangleMark(
            xStart: .value("Start", domain.lowerBound),
            xEnd: .value("End", domain.upperBound),
            yStart: .value("Low", lowLine),
            yEnd: .value("High", highLine)
        )
        .foregroundStyle(Theme.zoneColor("InRange").opacity(0.12))

        RuleMark(y: .value("Low", lowLine))
            .lineStyle(StrokeStyle(lineWidth: 1, dash: [4, 4]))
            .foregroundStyle(Theme.zoneColor("Low").opacity(0.6))

        RuleMark(y: .value("High", highLine))
            .lineStyle(StrokeStyle(lineWidth: 1, dash: [4, 4]))
            .foregroundStyle(Theme.zoneColor("High").opacity(0.6))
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
            .foregroundStyle(Color.primary.opacity(0.7))

            PointMark(
                x: .value("Time", p.date),
                y: .value("mg/dL", p.value)
            )
            .symbolSize(18)
            .foregroundStyle(p.color)
        }
    }

    /// Markers sharing a slot fan out around its time.
    @ChartContentBuilder
    private var eventMarkers: some ChartContent {
        ForEach(markers) { m in
            PointMark(
                x: .value("Time", m.date),
                y: .value("mg/dL", 40.0)
            )
            .symbol {
                Image(systemName: m.symbol)
                    .font(.caption2)
                    .foregroundStyle(m.color)
                    .offset(x: m.offset)
            }
            .annotation(position: .top, spacing: 2) {
                Text(m.label).font(.system(size: 8)).foregroundStyle(.secondary)
            }
        }
    }

    private var basalChart: some View {
        Chart {
            ForEach(steps) { s in
                AreaMark(
                    x: .value("Time", s.date),
                    y: .value("u/h", s.rate)
                )
                .interpolationMethod(.stepEnd)
                .foregroundStyle(Color.blue.opacity(0.25))

                LineMark(
                    x: .value("Time", s.date),
                    y: .value("u/h", s.rate)
                )
                .interpolationMethod(.stepEnd)
                .foregroundStyle(Color.blue)
            }
        }
        .chartXScale(domain: domain)
        .chartYAxis { AxisMarks(values: .automatic(desiredCount: 2)) }
        .chartXAxis(.hidden)
        .frame(height: 50)
    }
}
