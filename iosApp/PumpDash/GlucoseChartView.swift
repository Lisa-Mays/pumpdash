import SwiftUI
import Charts
import UIKit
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
    /// Glucose lane height: shorter on Home, taller on Trends.
    var chartHeight: CGFloat = 220
    /// "Glucose" over the panel. Off on Home, where the reading sits right above it.
    var showsTitle = true
    let onWindowChange: (Int) -> Void
    /// Opens the Events card from the event lane (Home only).
    var onOpenEvents: (() -> Void)? = nil

    private struct Plotted: Identifiable {
        let id: Int
        /// The reading's own time, so inspection stays on it when the window moves.
        let epochSeconds: Int64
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
        let label: String
        /// Event-lane row from EventLaneLayout; 0 is the top row.
        let row: Int
        let showsLabel: Bool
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
                epochSeconds: p.epochSeconds,
                date: Self.date(p.epochSeconds),
                value: p.value,
                segment: Int(p.segment),
                color: Theme.zoneFill(p.zoneName),
                zoneName: p.zoneName
            ))
        }
        return out
    }

    /// Markers at their own times, placed in rows so none covers another
    /// (the shared module's fan offsets only separate markers within one slot).
    private var markers: [Marker] {
        let source = display.chartMarkers
        guard !source.isEmpty else { return [] }
        let start = Double(display.chartStartEpochSeconds)
        let span = max(60, Double(display.chartEndEpochSeconds) - start)
        let width = Double(plotWidth)
        let xs = source.map { (Double($0.epochSeconds) - start) / span * width }
        let labelWidths = source.map { showMarkerLabels ? Double($0.label.count) * Double(labelCharWidth) : 0 }
        let placed = EventLaneLayout.place(
            x: xs, labelWidths: labelWidths, plotWidth: width,
            glyphWidth: Double(markerGlyphWidth), gap: 2, maxRows: Self.markerRows
        )
        return source.enumerated().map { i, m in
            Marker(id: i, date: Self.date(m.epochSeconds), type: m.type, label: m.label,
                   row: placed[i].row, showsLabel: placed[i].showsLabel)
        }
    }

    /// The event lane grows to at most this many rows of markers.
    private static let markerRows = 4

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

    /// The labelled lines: all of them, less the urgent-low label when the
    /// lane is too short to keep it clear of the low label (its line stays).
    private var yLabelValues: Set<Double> {
        let urgentLow = Double(display.urgentLowLine)
        let gap = (lowLine - urgentLow) / (yTop - 40.0) * Double(chartHeight)
        return Set(gap < 16 ? yAxisValues.filter { $0 != urgentLow } : yAxisValues)
    }

    /// Every lane reserves the same width for its y-axis labels, so a time on
    /// one lane sits exactly above the same time on the others.
    @ScaledMetric(relativeTo: .caption2) private var axisLabelWidth: CGFloat = 30

    /// Event-lane geometry, scaled with Dynamic Type: a symbol's width, a row's
    /// height, and an estimate of one label character's width.
    @ScaledMetric(relativeTo: .caption) private var markerGlyphWidth: CGFloat = 16
    @ScaledMetric(relativeTo: .caption) private var markerRowHeight: CGFloat = 20
    @ScaledMetric(relativeTo: .caption2) private var labelCharWidth: CGFloat = 6.4

    /// The plot's width, measured from the glucose lane (the card width less the y-axis labels).
    @State private var plotWidth: CGFloat = 300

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

    /// One bordered panel, as on the desktop board: the window pills (and the
    /// title, off Home) on top, the glucose lane, the event and basal lanes,
    /// then the colour key and what the axes measure.
    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.xs) {
            header
            glucoseChart
            // Events have their own lane, so a marker never covers a reading near the floor.
            if !markers.isEmpty {
                eventSection
            }
            // Basal arrives bounded: from the window start to the pump's last
            // report. Past that the delivered rate is unknown, so nothing is drawn.
            if display.basalPoints.count >= 2 {
                VStack(alignment: .leading, spacing: Spacing.tight) {
                    laneTitle("Basal")
                    basalChart
                }
            }
            VStack(alignment: .leading, spacing: Spacing.xxs) {
                legend
                // The axis is always mg/dL, whatever unit the hero shows, so it is said.
                Text(footerText)
                    .textRole(.caption)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.top, Spacing.xxs)
        }
        // On Home, a board panel (tighter, so the plot is wider); on Trends, a card like its neighbours.
        .padding(.horizontal, showsTitle ? Metrics.cardPadding : Spacing.s)
        .padding(.bottom, showsTitle ? Metrics.cardPadding : Spacing.s)
        .padding(.top, showsTitle ? Spacing.xs : Spacing.tight)
        .frame(maxWidth: .infinity, alignment: .leading)
        .surface(.card, radius: showsTitle ? Metrics.cardRadius : Metrics.tileRadius)
    }

    /// The title and window pills side by side where they fit, stacked where not.
    private var header: some View {
        ViewThatFits(in: .horizontal) {
            HStack(alignment: .center, spacing: Spacing.xs) {
                if showsTitle {
                    title
                    Spacer(minLength: Spacing.xs)
                }
                windowPicker
                if !showsTitle { Spacer(minLength: 0) }
            }
            VStack(alignment: .leading, spacing: 0) {
                if showsTitle { title.padding(.top, Spacing.xs) }
                windowPicker
            }
        }
    }

    private var title: some View {
        Text("Glucose")
            .textRole(.label)
            .accessibilityAddTraits(.isHeader)
            .accessibilityValue(spokenOverview)
    }

    private var windowPicker: some View {
        PillPicker(
            title: "Chart window",
            options: Self.windows,
            selection: Binding(get: { hours }, set: { onWindowChange($0) })
        )
    }

    /// A lane's name above it, as on the desktop board.
    private func laneTitle(_ title: String) -> some View {
        Text(title)
            .textRole(.label)
            .accessibilityHidden(true)
    }

    /// The event lane under its name. On Home a tap anywhere on it opens the
    /// Events card (a plain tap, so a swipe here still scrolls the page).
    @ViewBuilder
    private var eventSection: some View {
        let lane = VStack(alignment: .leading, spacing: Spacing.tight) {
            HStack(spacing: Spacing.xxs) {
                laneTitle("Events")
                if onOpenEvents != nil {
                    Image(systemName: "chevron.right")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(Palette.textTertiary)
                        .accessibilityHidden(true)
                }
            }
            eventLane
        }
        if let onOpenEvents {
            lane
                .contentShape(Rectangle())
                .onTapGesture(perform: onOpenEvents)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("Events")
                .accessibilityHint("Shows the pump's events")
                .accessibilityAddTraits(.isButton)
        } else {
            lane
        }
    }

    /// Hours between time labels: at most four labels in any window, short
    /// enough ("10 AM") that they never run into each other.
    private var labelStrideHours: Int {
        switch hours {
        case ...3: return 1
        case ...6: return 2
        case ...12: return 3
        default: return 6
        }
    }

    /// The colours on the chart, each with its word, so colour is never the only key.
    private var legend: some View {
        let items: [(String, Color)] = [
            ("In range", Theme.zoneFill("InRange")),
            ("High", Theme.zoneFill("High")),
            ("Low", Theme.zoneFill("Low")),
        ] + (display.basalPoints.count >= 2 ? [("Basal", Palette.basal)] : [])
        return HStack(spacing: Spacing.s) {
            ForEach(items, id: \.0) { item in
                HStack(spacing: Spacing.xxs) {
                    // Readings are dots; basal is an area, so a square, as on the desktop.
                    RoundedRectangle(cornerRadius: item.0 == "Basal" ? 1.5 : 3.5, style: .continuous)
                        .fill(item.0 == "Basal" ? item.1.opacity(0.45) : item.1)
                        .frame(width: 7, height: 7)
                    Text(item.0).textRole(.caption)
                }
            }
        }
        .accessibilityHidden(true)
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
        // Worked out once per draw, not once per axis label.
        let labelled = yLabelValues
        return Chart {
            rangeBand
            glucoseLine
            selectionMarks
        }
        .chartXScale(domain: domain)
        .chartYScale(domain: 40.0...yTop)
        .chartYAxis {
            AxisMarks(position: .trailing, values: yAxisValues) { value in
                AxisGridLine()
                    .foregroundStyle(Palette.gridLine)
                AxisValueLabel {
                    if let v = value.as(Double.self), labelled.contains(v) {
                        Text(verbatim: "\(Int(v))")
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(Palette.textSecondary)
                            .frame(width: axisLabelWidth, alignment: .trailing)
                    }
                }
            }
        }
        .chartXAxis {
            AxisMarks(values: .stride(by: .hour, count: labelStrideHours)) { _ in
                AxisGridLine()
                    .foregroundStyle(Palette.gridLine)
                AxisValueLabel(format: .dateTime.hour())
                    .font(.caption2)
                    .foregroundStyle(Palette.textSecondary)
            }
        }
        .frame(height: chartHeight)
        // Inspect: press and hold, then drag. A swipe that starts moving on the
        // chart scrolls the page (a UIKit long press, which the page's scroll
        // view wins against until the hold registers).
        .chartOverlay { proxy in
            GeometryReader { geo in
                HoldToInspect(
                    onMove: { location in select(at: location, proxy: proxy, geometry: geo) },
                    onEnd: { selectedPointID = nil }
                )
                .accessibilityHidden(true)
            }
        }
        .sensoryFeedback(.selection, trigger: selectedPointID) { _, new in new != nil }
        // The plot width the event lane lays its markers out against.
        .background {
            GeometryReader { g in
                Color.clear
                    .onAppear { plotWidth = max(1, g.size.width - axisLabelWidth - 6) }
                    .onChange(of: g.size.width) { _, w in plotWidth = max(1, w - axisLabelWidth - 6) }
            }
        }
        // VoiceOver: the overview is on the heading above; here each reading is read
        // with its time, value and zone in words, and the system audio graph stays intact.
    }

    // MARK: inspection

    /// The reading under the finger while inspecting, or nil.
    @State private var selectedPointID: Int64?

    private var selectedPoint: Plotted? {
        guard let id = selectedPointID else { return nil }
        return plotted.first { $0.epochSeconds == id }
    }

    /// Snaps to the nearest actual reading within five minutes of the finger,
    /// never an in-between value; further than that from any reading, nothing is shown.
    private func select(at location: CGPoint, proxy: ChartProxy, geometry: GeometryProxy) {
        guard let plot = proxy.plotFrame else { return }
        let x = location.x - geometry[plot].origin.x
        guard let date: Date = proxy.value(atX: x) else { return }
        let nearest = plotted.min { abs($0.date.timeIntervalSince(date)) < abs($1.date.timeIntervalSince(date)) }
        if let nearest, abs(nearest.date.timeIntervalSince(date)) <= 5 * 60 {
            if selectedPointID != nearest.epochSeconds { selectedPointID = nearest.epochSeconds }
        } else if selectedPointID != nil {
            selectedPointID = nil
        }
    }

    @ChartContentBuilder
    private var selectionMarks: some ChartContent {
        if let p = selectedPoint {
            RuleMark(x: .value("Selected", p.date))
                .foregroundStyle(Palette.textSecondary)
                .lineStyle(StrokeStyle(lineWidth: 1))
                .annotation(position: .top, spacing: 0,
                            overflowResolution: .init(x: .fit(to: .chart), y: .disabled)) {
                    readout(p)
                }
                .accessibilityHidden(true)
            PointMark(x: .value("Time", p.date), y: .value("mg/dL", p.value))
                .symbolSize(80)
                .foregroundStyle(p.color)
                .accessibilityHidden(true)
        }
    }

    /// "131 mg/dL", then "9:40 PM · In range": the reading's own value, time and zone.
    private func readout(_ p: Plotted) -> some View {
        let word = ChartAccessibility.zoneWord(p.zoneName)
        let when = p.date.formatted(date: .omitted, time: .shortened)
        return VStack(alignment: .leading, spacing: 0) {
            Text(verbatim: "\(Int(p.value.rounded())) mg/dL")
                .textRole(.metricInline)
                .fontWeight(.semibold)
            Text(word.isEmpty ? when : "\(when) · \(word.prefix(1).uppercased() + word.dropFirst())")
                .textRole(.caption)
        }
        .padding(.horizontal, Spacing.xs)
        .padding(.vertical, Spacing.xxs)
        .background(Palette.elevated, in: RoundedRectangle(cornerRadius: Metrics.chipRadius, style: .continuous))
        .fixedSize()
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
        let placed = markers
        let rows = max(1, (placed.map(\.row).max() ?? 0) + 1)
        return Chart {
            ForEach(placed) { m in
                PointMark(
                    x: .value("Time", m.date),
                    y: .value("Row", Double(-m.row))
                )
                .symbol {
                    EventMarkerGlyph(type: m.type)
                        .font(.caption)
                }
                // Beside the symbol, and only where it fits without covering another marker.
                .annotation(position: .trailing, alignment: .leading, spacing: Spacing.tight) {
                    if m.showsLabel {
                        Text(m.label)
                            .font(.caption2)
                            .foregroundStyle(Palette.textSecondary)
                            .fixedSize()
                    }
                }
            }
        }
        .chartXScale(domain: domain)
        .chartYScale(domain: (-Double(rows) + 0.5)...0.5)
        .chartXAxis(.hidden)
        .chartYAxis {
            AxisMarks(position: .trailing, values: [0.0]) { _ in
                AxisValueLabel {
                    Color.clear.frame(width: axisLabelWidth, height: 1)
                }
            }
        }
        .frame(height: CGFloat(rows) * markerRowHeight)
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

/// Press and hold, then drag: a UIKit long-press recogniser over the plot.
/// A SwiftUI drag on the chart held the page still; this one only begins
/// once the finger has stayed put for a quarter second, so a swipe that
/// starts on the chart scrolls the page as usual. While inspecting, the page
/// stops scrolling until the finger lifts.
struct HoldToInspect: UIViewRepresentable {
    var onMove: (CGPoint) -> Void
    var onEnd: () -> Void

    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        view.backgroundColor = .clear
        let hold = UILongPressGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.changed(_:)))
        hold.minimumPressDuration = 0.25
        // Moving further than this before the hold registers means a scroll.
        hold.allowableMovement = 10
        view.addGestureRecognizer(hold)
        return view
    }

    func updateUIView(_ uiView: UIView, context: Context) {
        context.coordinator.onMove = onMove
        context.coordinator.onEnd = onEnd
    }

    /// Removed mid-hold (the chart redraws or leaves): the page scrolls again.
    static func dismantleUIView(_ uiView: UIView, coordinator: Coordinator) {
        coordinator.resumeScrolling()
    }

    final class Coordinator: NSObject {
        var onMove: (CGPoint) -> Void = { _ in }
        var onEnd: () -> Void = {}
        private weak var pausedScroll: UIScrollView?

        deinit { pausedScroll?.isScrollEnabled = true }

        @objc func changed(_ hold: UILongPressGestureRecognizer) {
            switch hold.state {
            case .began:
                pauseScrolling(above: hold.view)
                onMove(hold.location(in: hold.view))
            case .changed:
                onMove(hold.location(in: hold.view))
            default:
                // Ended, cancelled or failed: always give the page its scrolling back.
                resumeScrolling()
                onEnd()
            }
        }

        private func pauseScrolling(above view: UIView?) {
            var current = view?.superview
            while let v = current, !(v is UIScrollView) { current = v.superview }
            guard let scroll = current as? UIScrollView, scroll.isScrollEnabled else { return }
            scroll.isScrollEnabled = false
            pausedScroll = scroll
        }

        func resumeScrolling() {
            pausedScroll?.isScrollEnabled = true
            pausedScroll = nil
        }
    }
}
