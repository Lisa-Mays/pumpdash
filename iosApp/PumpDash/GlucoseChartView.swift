import SwiftUI
import Charts
import PumpDashCore

/// Glucose line over the window with the range band, event markers and the
/// basal trace beneath. All points arrive pre-zoned from the shared module.
struct GlucoseChartView: View {
    let display: DisplayModel
    let hours: Int
    let onWindowChange: (Int) -> Void

    private var points: [ChartPoint] { display.chartPoints }
    private var markers: [ChartMarker] { display.chartMarkers }
    private var basal: [ChartPoint] { display.basalPoints }

    /// Set by the shared module: window start to the newest reading (or now)
    /// plus a little room, the same for every lane.
    private var domain: ClosedRange<Date> {
        let start = Date(timeIntervalSince1970: TimeInterval(display.chartStartEpochSeconds))
        let end = Date(timeIntervalSince1970: TimeInterval(display.chartEndEpochSeconds))
        return start...max(end, start.addingTimeInterval(60))
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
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

            Chart {
                RectangleMark(
                    xStart: .value("Start", domain.lowerBound),
                    xEnd: .value("End", domain.upperBound),
                    yStart: .value("Low", Double(display.lowLine)),
                    yEnd: .value("High", Double(display.highLine))
                )
                .foregroundStyle(Theme.zoneColor("InRange").opacity(0.12))

                RuleMark(y: .value("Low", Double(display.lowLine)))
                    .lineStyle(StrokeStyle(lineWidth: 1, dash: [4, 4]))
                    .foregroundStyle(Theme.zoneColor("Low").opacity(0.6))
                RuleMark(y: .value("High", Double(display.highLine)))
                    .lineStyle(StrokeStyle(lineWidth: 1, dash: [4, 4]))
                    .foregroundStyle(Theme.zoneColor("High").opacity(0.6))

                // One series per segment: the line breaks across any gap over
                // 15 minutes instead of drawing data that does not exist.
                ForEach(Array(points.enumerated()), id: \.offset) { _, p in
                    LineMark(
                        x: .value("Time", Date(timeIntervalSince1970: TimeInterval(p.epochSeconds))),
                        y: .value("mg/dL", p.value),
                        series: .value("Segment", Int(p.segment))
                    )
                    .interpolationMethod(.monotone)
                    .foregroundStyle(Color.primary.opacity(0.7))
                    PointMark(
                        x: .value("Time", Date(timeIntervalSince1970: TimeInterval(p.epochSeconds))),
                        y: .value("mg/dL", p.value)
                    )
                    .symbolSize(18)
                    .foregroundStyle(Theme.zoneColor(p.zone))
                }

                ForEach(Array(markers.enumerated()), id: \.offset) { _, m in
                    PointMark(
                        x: .value("Time", Date(timeIntervalSince1970: TimeInterval(m.epochSeconds))),
                        y: .value("mg/dL", 40.0)
                    )
                    .symbol {
                        // Markers sharing a slot fan out around its time.
                        Image(systemName: Theme.markerSymbol(m.type))
                            .font(.caption2)
                            .foregroundStyle(Theme.markerColor(m.type))
                            .offset(x: CGFloat(m.fan) * 12)
                    }
                    .annotation(position: .top, spacing: 2) {
                        Text(m.label).font(.system(size: 8)).foregroundStyle(.secondary)
                    }
                }
            }
            .chartXScale(domain: domain)
            .chartYScale(domain: 40...max(300, (points.map { $0.value }.max() ?? 200) + 20))
            .chartYAxis {
                AxisMarks(values: [Double(display.urgentLowLine), Double(display.lowLine), Double(display.highLine), Double(display.urgentHighLine), 300]) { v in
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

            // Basal arrives bounded: from the window start to the pump's last
            // report. Past that the delivered rate is unknown, so nothing is drawn.
            if basal.count >= 2 {
                Chart {
                    ForEach(Array(basalSteps().enumerated()), id: \.offset) { _, p in
                        AreaMark(
                            x: .value("Time", p.0),
                            y: .value("u/h", p.1)
                        )
                        .interpolationMethod(.stepEnd)
                        .foregroundStyle(Color.blue.opacity(0.25))
                        LineMark(
                            x: .value("Time", p.0),
                            y: .value("u/h", p.1)
                        )
                        .interpolationMethod(.stepEnd)
                        .foregroundStyle(Color.blue)
                    }
                }
                .chartXScale(domain: domain)
                .chartYAxis { AxisMarks(values: .automatic(desiredCount: 2)) }
                .chartXAxis(.hidden)
                .frame(height: 50)
                Text("Basal, u/h").font(.caption2).foregroundStyle(.secondary)
            }
        }
        .padding()
        .background(.thinMaterial, in: RoundedRectangle(cornerRadius: 16))
    }

    private func basalSteps() -> [(Date, Double)] {
        basal.map { (Date(timeIntervalSince1970: TimeInterval($0.epochSeconds)), $0.value) }
    }
}
