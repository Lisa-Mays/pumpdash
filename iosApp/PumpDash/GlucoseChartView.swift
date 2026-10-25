import SwiftUI
import Charts
import UIKit
import PumpDashCore

/// The glucose graph, laid out like the desktop board: the glucose lane with
/// its range band, then a thin row of event symbols and the basal band under
/// it, split by hairlines, and a time axis across the bottom of the whole
/// graph (tick marks with times under them, as in CGM apps and Tandem
/// Source). Every lane shares one time scale. Tiny EVENTS and BASAL captions
/// sit in the axis gutter, as on the desktop. Event symbols carry no text;
/// tapping one shows what it was. All points arrive pre-zoned from the shared
/// module.
///
/// The chart is built from small plain-Swift values (`Plotted`, `Marker`,
/// `Step`, `TimeTick`) prepared up front, and each layer is its own builder.
/// One large Chart expression over Kotlin types is more than the Swift type
/// checker will solve in reasonable time.
///
/// Rendering cost is kept off the hot paths:
///  - everything derived from the DisplayModel is worked out once per display,
///    window, unit and layout width (`ChartMemo`), so a re-render for any other
///    reason (a card opening above it on Home, a sheet closing) re-maps nothing;
///  - the glucose, basal and time lanes are Equatable views, which SwiftUI
///    skips when their data has not changed;
///  - press-and-hold inspection and the event bubble live in their own layers
///    that own their selection, so a selection redraws only that layer, never
///    the series under it.
struct GlucoseChartView: View {
    let display: DisplayModel
    let hours: Int
    /// Glucose lane height: shorter on Home, taller on Trends.
    var chartHeight: CGFloat = 220
    /// "Glucose" over the panel. Off on Home, where the reading sits right above it.
    var showsTitle = true
    /// The colour key and the axis note under the graph. Off on Home, where the
    /// bottom bar follows the graph directly.
    var showsKey = true
    /// Draw and label the whole chart in mmol/L instead of mg/dL. The reading
    /// above the chart and this must agree, or a number reads as the wrong unit.
    var showMmol = false
    let onWindowChange: (Int) -> Void
    /// Opens the Events card from an event's bubble (Home only).
    var onOpenEvents: (() -> Void)? = nil

    // MARK: prepared values

    fileprivate struct Plotted: Identifiable, Equatable {
        let id: Int
        /// The reading's own time, so inspection stays on it when the window moves.
        let epochSeconds: Int64
        let date: Date
        /// In the chosen unit.
        let value: Double
        let segment: Int
        let color: Color
        let zoneName: String
    }

    /// One pump event, from the shared event log at its own time, with what its
    /// bubble says. Every word and number is the shared module's.
    fileprivate struct Marker: Identifiable, Equatable {
        /// Its time and type, so a bubble stays on the same event across a refresh.
        let id: String
        /// Where the symbol is drawn: its own time, or beside its neighbours
        /// where symbols would touch (EventLaneLayout).
        let date: Date
        let type: String
        /// "Meal bolus".
        let title: String
        /// "30 g · 3 u", "1.25 u", or "".
        let detail: String
        /// "8:00 AM", or "Yesterday 11:40 PM".
        let when: String
    }

    fileprivate struct Step: Identifiable, Equatable {
        let id: Int
        let date: Date
        let rate: Double
    }

    /// A mark on the bottom time axis: every hour (every half hour at 3 h),
    /// longer and labelled at the label interval.
    fileprivate struct TimeTick: Identifiable, Equatable {
        let id: Int
        let date: Date
        let labelled: Bool
    }

    /// Everything the glucose lane draws. Equatable, so an unchanged lane is skipped.
    fileprivate struct SeriesData: Equatable {
        let plotted: [Plotted]
        /// Set by the shared module: window start to the newest reading (or now)
        /// plus a little room, the same for every lane.
        let domain: ClosedRange<Date>
        /// The plot floor and top, in the chosen unit.
        let yFloor: Double
        let yTop: Double
        let lowLine: Double
        let highLine: Double
        let yAxisValues: [Double]
        /// The labelled lines: all of them, less the urgent-low label when the
        /// lane is too short to keep it clear of the low label (its line stays).
        let yLabelValues: Set<Double>
        /// The labelled times: every lane draws its vertical grid line here, so
        /// each line runs down to its label on the time axis.
        let gridTimes: [Date]
        /// The basal steps, so the inspection readout can show the rate at a reading.
        let basal: [Step]
        let unitLabel: String
        let showMmol: Bool
    }

    /// Everything the panel draws, worked out once per display.
    fileprivate struct Derived {
        let series: SeriesData
        let markers: [Marker]
        let steps: [Step]
        let ticks: [TimeTick]
        /// "Glucose chart, last 3 hours: 36 readings, … Newest 131 at 9:40 PM, in range."
        let spokenOverview: String

        var hasEvents: Bool { !markers.isEmpty }
        /// Basal arrives bounded: from the window start to the pump's last
        /// report. Past that the delivered rate is unknown, so nothing is drawn.
        var hasBasal: Bool { steps.count >= 2 }
    }

    /// The last Derived and what it was made from. A reference type held in
    /// @State, so filling it while the body is evaluated triggers no re-render.
    /// It keeps the DisplayModel it was built from: holding that object means a
    /// new one can never reuse its address, so the identity check stays sound.
    fileprivate final class ChartMemo {
        struct Key: Equatable {
            let showMmol: Bool
            let hours: Int
            let plotWidth: CGFloat
            let chartHeight: CGFloat
            let markerGlyphWidth: CGFloat
        }

        private var source: DisplayModel?
        private var key: Key?
        private var value: Derived?

        func derived(for display: DisplayModel, key newKey: Key, make: () -> Derived) -> Derived {
            if let value, source === display, key == newKey { return value }
            let fresh = make()
            source = display
            key = newKey
            value = fresh
            return fresh
        }
    }

    fileprivate static func date(_ epochSeconds: Int64) -> Date {
        Date(timeIntervalSince1970: TimeInterval(epochSeconds))
    }

    /// One axis-label number in the chosen unit.
    fileprivate static func axisNumber(_ v: Double, mmol: Bool) -> String {
        mmol ? String(format: "%.1f", v) : "\(Int(v))"
    }

    /// Hours between time labels: four or five labels in any window, short
    /// enough ("10 AM") that they never run into each other.
    private static func strideHours(for hours: Int) -> Int {
        switch hours {
        case ...3: return 1
        case ...6: return 2
        case ...12: return 3
        default: return 6
        }
    }

    /// The time axis's marks across the domain, on the clock: every half hour
    /// at 3 h and every hour above that, labelled on whole multiples of the
    /// label interval (12, 3, 6, 9 for a 3-hour interval).
    fileprivate static func timeTicks(in domain: ClosedRange<Date>, hours: Int) -> [TimeTick] {
        let calendar = Calendar.current
        let step: TimeInterval = hours <= 3 ? 30 * 60 : 60 * 60
        let labelEvery = strideHours(for: hours)
        guard let hourStart = calendar.dateInterval(of: .hour, for: domain.lowerBound)?.start else { return [] }
        var t = hourStart
        while t < domain.lowerBound { t = t.addingTimeInterval(step) }
        var ticks: [TimeTick] = []
        while t <= domain.upperBound, ticks.count < 200 {
            let parts = calendar.dateComponents([.hour, .minute], from: t)
            let labelled = (parts.minute ?? 0) == 0 && (parts.hour ?? 0) % labelEvery == 0
            ticks.append(TimeTick(id: ticks.count, date: t, labelled: labelled))
            t = t.addingTimeInterval(step)
        }
        return ticks
    }

    /// Every lane reserves the same width for its y-axis labels, so a time on
    /// one lane sits exactly above the same time on the others.
    @ScaledMetric(relativeTo: .caption2) private var axisLabelWidth: CGFloat = 30

    /// The bottom time axis: its tick marks and the times under them.
    @ScaledMetric(relativeTo: .caption2) private var timeAxisHeight: CGFloat = 26

    /// Event symbols scale with Dynamic Type up to a cap, so the row stays one
    /// thin lane like the desktop's at any text size.
    @ScaledMetric(relativeTo: .caption) private var markerScaledSize: CGFloat = 12
    private var markerSize: CGFloat { min(markerScaledSize, 16) }
    /// The room one symbol takes in the row: its point size, the same spacing
    /// as the desktop's fanned 12-px drops, so a crowded stretch keeps its
    /// symbols as close to their own times as they can be without covering one another.
    private var markerGlyphWidth: CGFloat { markerSize.rounded(.up) }
    private var eventLaneHeight: CGFloat { markerSize + 12 }

    /// The basal band's height, as on the desktop board.
    private static let basalLaneHeight: CGFloat = 40

    /// The plot's width, measured from the glucose lane (the card width less the y-axis labels).
    @State private var plotWidth: CGFloat = 300

    @State private var memo = ChartMemo()

    private static let windows: [SegmentOption<Int>] = [3, 6, 12, 24].map {
        SegmentOption(value: $0, label: "\($0)h", spoken: "\($0) hours")
    }

    /// Worked out once per display, window, unit and layout; every later read
    /// for the same inputs returns the stored values.
    private var derived: Derived {
        memo.derived(
            for: display,
            key: ChartMemo.Key(
                showMmol: showMmol, hours: hours, plotWidth: plotWidth, chartHeight: chartHeight,
                markerGlyphWidth: markerGlyphWidth
            ),
            make: { makeDerived() }
        )
    }

    private func makeDerived() -> Derived {
        let mmol = showMmol

        var plotted: [Plotted] = []
        plotted.reserveCapacity(display.chartPoints.count)
        for (i, p) in display.chartPoints.enumerated() {
            plotted.append(Plotted(
                id: i,
                epochSeconds: p.epochSeconds,
                date: Self.date(p.epochSeconds),
                value: mmol ? p.valueMmol : p.value,
                segment: Int(p.segment),
                color: Theme.zoneFill(p.zoneName),
                zoneName: p.zoneName
            ))
        }

        let start = Self.date(display.chartStartEpochSeconds)
        let end = Self.date(display.chartEndEpochSeconds)
        let earliestEnd = start.addingTimeInterval(60)
        let domain = start...(end > earliestEnd ? end : earliestEnd)

        // The vertical range comes from the shared module, the same as on Android:
        // 40–300 mg/dL, widened so every reading sits inside the plot (never on or
        // past its edge), with a label on a raised top.
        let yFloor = mmol ? display.chartFloorMmol : display.chartFloor
        let yTop = mmol ? display.chartTopMmol : display.chartTop
        let topTick = mmol ? display.chartTopTickMmol : display.chartTopTick
        // The usual top, labelled on every chart.
        let usualTop = mmol ? 16.7 : 300.0

        let lowLine = mmol ? display.lowLineMmol : Double(display.lowLine)
        let highLine = mmol ? display.highLineMmol : Double(display.highLine)
        let urgentLowLine = mmol ? display.urgentLowLineMmol : Double(display.urgentLowLine)
        let urgentHighLine = mmol ? display.urgentHighLineMmol : Double(display.urgentHighLine)
        var yAxisValues = [urgentLowLine, lowLine, highLine, urgentHighLine, usualTop]
        let pointsPerUnit = Double(chartHeight) / (yTop - yFloor)
        let gap = (lowLine - urgentLowLine) * pointsPerUnit
        var yLabelValues = Set(gap < 16 ? yAxisValues.filter { $0 != urgentLowLine } : yAxisValues)
        if topTick > usualTop {
            yAxisValues.append(topTick)
            // Its line always; its label only where it stays clear of the usual top's.
            if (topTick - usualTop) * pointsPerUnit >= 16 { yLabelValues.insert(topTick) }
        }

        // Events from the shared log at their own times (the chart's slot
        // markers can be minutes off), inside the window. Symbols only, in one
        // row: each at its own time where it has room, fanned out side by side
        // where symbols would touch.
        var markers: [Marker] = []
        let startSeconds = Double(display.chartStartEpochSeconds)
        let endSeconds = Double(display.chartEndEpochSeconds)
        let events = display.eventLog
            .filter { Double($0.epochSeconds) >= startSeconds && Double($0.epochSeconds) <= endSeconds }
            .sorted { $0.epochSeconds < $1.epochSeconds }
        if !events.isEmpty {
            let span = max(60, endSeconds - startSeconds)
            let width = Double(plotWidth)
            let xs = events.map { (Double($0.epochSeconds) - startSeconds) / span * width }
            let drawn = EventLaneLayout.spread(
                x: xs, plotWidth: width, glyphWidth: Double(markerGlyphWidth), gap: 0
            )
            var seen: [String: Int] = [:]
            markers = events.enumerated().map { i, e in
                let key = "\(e.epochSeconds)-\(e.type)"
                let repeatIndex = seen[key, default: 0]
                seen[key] = repeatIndex + 1
                let detail = [e.carbsText, e.unitsText].filter { !$0.isEmpty }.joined(separator: " · ")
                return Marker(
                    id: "\(key)-\(repeatIndex)",
                    date: Date(timeIntervalSince1970: startSeconds + drawn[i] / width * span),
                    type: e.type,
                    title: HistoryContent.title(for: e.type),
                    detail: detail,
                    when: e.dayText == "Today" || e.dayText.isEmpty ? e.timeText : "\(e.dayText) \(e.timeText)"
                )
            }
        }

        var steps: [Step] = []
        steps.reserveCapacity(display.basalPoints.count)
        for (i, b) in display.basalPoints.enumerated() {
            steps.append(Step(id: i, date: Self.date(b.epochSeconds), rate: b.value))
        }

        let ticks = Self.timeTicks(in: domain, hours: hours)

        let newest = plotted.last.map { $0.date.formatted(date: .omitted, time: .shortened) } ?? ""
        let summary = ChartAccessibility.summary(
            values: plotted.map(\.value),
            zones: plotted.map(\.zoneName),
            newestTime: newest,
            mmol: mmol
        )

        return Derived(
            series: SeriesData(
                plotted: plotted,
                domain: domain,
                yFloor: yFloor,
                yTop: yTop,
                lowLine: lowLine,
                highLine: highLine,
                yAxisValues: yAxisValues,
                yLabelValues: yLabelValues,
                gridTimes: ticks.filter(\.labelled).map(\.date),
                basal: steps.count >= 2 ? steps : [],
                unitLabel: mmol ? "mmol/L" : "mg/dL",
                showMmol: mmol
            ),
            markers: markers,
            steps: steps,
            ticks: ticks,
            spokenOverview: "\(ChartAccessibility.label(hours: hours)): \(summary)"
        )
    }

    // MARK: layout

    /// One bordered panel, as on the desktop board: the window pills (and the
    /// title, off Home) on top, then the graph. Off Home, the colour key and
    /// what the axes measure follow it.
    var body: some View {
        let d = derived
        VStack(alignment: .leading, spacing: Spacing.xs) {
            header(d)
            graph(d)
            if showsKey {
                VStack(alignment: .leading, spacing: Spacing.xxs) {
                    legend
                    // The axis follows the unit the reading shows; the footer names it.
                    Text(footerText(d))
                        .textRole(.caption)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .padding(.top, Spacing.xxs)
            }
        }
        // On Home, a board panel (tighter, so the plot is wider); on Trends, a card like its neighbours.
        .padding(.horizontal, showsTitle ? Metrics.cardPadding : Spacing.s)
        .padding(.bottom, showsTitle ? Metrics.cardPadding : Spacing.xs)
        .padding(.top, showsTitle ? Spacing.xs : Spacing.tight)
        .frame(maxWidth: .infinity, alignment: .leading)
        .surface(.card, radius: showsTitle ? Metrics.cardRadius : Metrics.tileRadius)
    }

    /// The lanes stacked into one graph: glucose, then events and basal under
    /// it, then the time axis, with a hairline between each.
    private func graph(_ d: Derived) -> some View {
        VStack(spacing: 0) {
            SeriesChart(data: d.series, chartHeight: chartHeight, axisLabelWidth: axisLabelWidth)
                .equatable()
                // The plot width the event row lays its symbols out against.
                .background {
                    GeometryReader { g in
                        Color.clear
                            .onAppear { plotWidth = max(1, g.size.width - axisLabelWidth - 6) }
                            .onChange(of: g.size.width) { _, w in plotWidth = max(1, w - axisLabelWidth - 6) }
                    }
                }
            // Events have their own row, so a symbol never covers a reading near the floor.
            if d.hasEvents {
                LaneDivider()
                // A later sibling, so its bubble draws and takes taps above the glucose lane.
                eventSection(d)
            }
            if d.hasBasal {
                LaneDivider()
                BasalLane(
                    steps: d.steps,
                    domain: d.series.domain,
                    gridTimes: d.series.gridTimes,
                    axisLabelWidth: axisLabelWidth,
                    height: Self.basalLaneHeight
                )
                .equatable()
            }
            // The axis line, with the ticks hanging from it.
            LaneDivider(color: TimeAxisLane.lineColor)
            TimeAxisLane(
                ticks: d.ticks,
                domain: d.series.domain,
                axisLabelWidth: axisLabelWidth,
                height: timeAxisHeight
            )
            .equatable()
        }
    }

    /// The title and window pills side by side where they fit, stacked where not.
    private func header(_ d: Derived) -> some View {
        ViewThatFits(in: .horizontal) {
            HStack(alignment: .center, spacing: Spacing.xs) {
                if showsTitle {
                    title(d)
                    Spacer(minLength: Spacing.xs)
                }
                windowPicker
                if !showsTitle { Spacer(minLength: 0) }
            }
            VStack(alignment: .leading, spacing: 0) {
                if showsTitle { title(d).padding(.top, Spacing.xs) }
                windowPicker
            }
        }
    }

    private func title(_ d: Derived) -> some View {
        Text("Glucose")
            .textRole(.label)
            .accessibilityAddTraits(.isHeader)
            .accessibilityValue(d.spokenOverview)
    }

    private var windowPicker: some View {
        PillPicker(
            title: "Chart window",
            options: Self.windows,
            selection: Binding(get: { hours }, set: { onWindowChange($0) })
        )
    }

    /// The event row. A tap on a symbol shows its bubble; on Home, VoiceOver
    /// reads the row as one button that opens the Events card.
    @ViewBuilder
    private func eventSection(_ d: Derived) -> some View {
        let lane = eventLane(d)
        if let onOpenEvents {
            lane
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("Events")
                .accessibilityHint("Shows the pump's events")
                .accessibilityAddTraits(.isButton)
                .accessibilityAction { onOpenEvents() }
        } else {
            // Every event is listed, with its exact time, in History.
            lane.accessibilityHidden(true)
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

    /// "Glucose, mmol/L", then the basal lane and where it stops (the pump's last report).
    private func footerText(_ d: Derived) -> String {
        let unit = d.series.unitLabel
        guard d.hasBasal else { return "Glucose, \(unit)" }
        let basal = display.pumpDataClockText.isEmpty
            ? "Basal, u/h"
            : "Basal, u/h · pump data to \(display.pumpDataClockText)"
        return "Glucose, \(unit) · \(basal)"
    }

    /// Event symbols in one thin row, no text: one symbol per event type (the
    /// same as History), tinted as on the desktop board. Tapping one opens its bubble.
    private func eventLane(_ d: Derived) -> some View {
        let size = markerSize
        let markers = d.markers
        let open = onOpenEvents
        return Chart {
            ForEach(markers) { m in
                PointMark(
                    x: .value("Time", m.date),
                    y: .value("Lane", 0.0)
                )
                .symbol {
                    EventMarkerGlyph(type: m.type, tinted: true)
                        .font(.system(size: size, weight: .semibold))
                }
            }
        }
        .chartXScale(domain: d.series.domain)
        .chartYScale(domain: -0.5...0.5)
        .chartXAxis {
            AxisMarks(values: d.series.gridTimes) { _ in
                AxisGridLine()
                    .foregroundStyle(Palette.gridLine)
            }
        }
        .chartYAxis {
            AxisMarks(position: .trailing, values: [0.0]) { _ in
                AxisValueLabel {
                    LaneCaption(text: "Events", width: axisLabelWidth)
                }
            }
        }
        .chartOverlay { proxy in
            GeometryReader { geo in
                EventTapLayer(
                    markers: markers,
                    proxy: proxy,
                    plotFrame: proxy.plotFrame.map { geo[$0] } ?? .zero,
                    size: geo.size,
                    // Snug, so in a packed stretch it marks one symbol, not its neighbours too.
                    ringSize: size + 6,
                    onOpenEvents: open
                )
            }
        }
        .frame(height: eventLaneHeight)
    }

    // MARK: lanes

    /// The glucose lane: the range band, the line and its dots, the glucose
    /// scale, and the grid lines that run down to the time axis. Equatable, so
    /// SwiftUI skips it when the panel re-renders with the same data. The
    /// press-and-hold layer sits in its overlay and redraws on its own.
    fileprivate struct SeriesChart: View, Equatable {
        let data: SeriesData
        let chartHeight: CGFloat
        let axisLabelWidth: CGFloat

        var body: some View {
            Chart {
                rangeBand
                glucoseLine
            }
            .chartXScale(domain: data.domain)
            .chartYScale(domain: data.yFloor...data.yTop)
            .chartYAxis {
                AxisMarks(position: .trailing, values: data.yAxisValues) { value in
                    AxisGridLine()
                        .foregroundStyle(Palette.gridLine)
                    AxisValueLabel {
                        if let v = value.as(Double.self), data.yLabelValues.contains(v) {
                            Text(verbatim: GlucoseChartView.axisNumber(v, mmol: data.showMmol))
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(Palette.textSecondary)
                                .frame(width: axisLabelWidth, alignment: .trailing)
                        }
                    }
                }
            }
            // Times are on the axis under the whole graph; here only their grid lines.
            .chartXAxis {
                AxisMarks(values: data.gridTimes) { _ in
                    AxisGridLine()
                        .foregroundStyle(Palette.gridLine)
                }
            }
            .frame(height: chartHeight)
            // Inspect: press and hold, then drag. A swipe that starts moving on the
            // chart scrolls the page (a UIKit long press, which the page's scroll
            // view wins against until the hold registers).
            .chartOverlay { proxy in
                GeometryReader { geo in
                    SelectionLayer(
                        points: data.plotted,
                        basal: data.basal,
                        proxy: proxy,
                        plotFrame: proxy.plotFrame.map { geo[$0] } ?? .zero,
                        size: geo.size,
                        unitLabel: data.unitLabel,
                        showMmol: data.showMmol
                    )
                }
            }
            // VoiceOver: the overview is on the heading above; here each reading is read
            // with its time, value and zone in words, and the system audio graph stays intact.
        }

        @ChartContentBuilder
        private var rangeBand: some ChartContent {
            RectangleMark(
                xStart: .value("Start", data.domain.lowerBound),
                xEnd: .value("End", data.domain.upperBound),
                yStart: .value("Low", data.lowLine),
                yEnd: .value("High", data.highLine)
            )
            .foregroundStyle(Theme.zoneFill("InRange").opacity(0.10))
            .accessibilityHidden(true)

            RuleMark(y: .value("Low", data.lowLine))
                .lineStyle(StrokeStyle(lineWidth: 1, dash: [4, 4]))
                .foregroundStyle(Theme.zoneFill("Low").opacity(0.6))
                .accessibilityHidden(true)

            RuleMark(y: .value("High", data.highLine))
                .lineStyle(StrokeStyle(lineWidth: 1, dash: [4, 4]))
                .foregroundStyle(Theme.zoneFill("High").opacity(0.6))
                .accessibilityHidden(true)
        }

        /// One series per segment: the line breaks across any gap over 15 minutes
        /// instead of drawing data that does not exist.
        @ChartContentBuilder
        private var glucoseLine: some ChartContent {
            ForEach(data.plotted) { p in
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
                .accessibilityValue(ChartAccessibility.pointValue(p.value, zoneName: p.zoneName, mmol: data.showMmol))
            }
        }
    }

    /// Press-and-hold inspection over the glucose lane: a rule through the
    /// plot, a dot on the reading and its readout. It owns the selection, so a
    /// moving finger re-renders only this layer, never the series under it.
    fileprivate struct SelectionLayer: View {
        let points: [Plotted]
        let basal: [Step]
        let proxy: ChartProxy
        /// The plot area, in this layer's coordinates.
        let plotFrame: CGRect
        let size: CGSize
        let unitLabel: String
        let showMmol: Bool

        /// The reading under the finger, by its own time, so a refresh keeps it.
        @State private var selectedPointID: Int64?

        private var selected: Plotted? {
            guard let id = selectedPointID else { return nil }
            return points.first { $0.epochSeconds == id }
        }

        var body: some View {
            Color.clear
                .frame(width: size.width, height: size.height)
                // Drawn only; the readout can reach above the plot over the
                // window pills, so it must never take a tap meant for them.
                .overlay(alignment: .topLeading) { marks.allowsHitTesting(false) }
                .overlay {
                    HoldToInspect(
                        onMove: { location in select(at: location) },
                        onEnd: { selectedPointID = nil }
                    )
                }
                .sensoryFeedback(.selection, trigger: selectedPointID) { _, new in new != nil }
                .accessibilityHidden(true)
        }

        @ViewBuilder
        private var marks: some View {
            if let p = selected,
               let x = proxy.position(forX: p.date),
               let y = proxy.position(forY: p.value) {
                let px = plotFrame.minX + x
                let py = plotFrame.minY + y
                Canvas { context, _ in
                    // The rule through the whole plot height, then the dot on the reading.
                    context.fill(
                        Path(CGRect(x: px - 0.5, y: plotFrame.minY, width: 1, height: plotFrame.height)),
                        with: .color(Palette.textSecondary)
                    )
                    context.fill(
                        Path(ellipseIn: CGRect(x: px - 5, y: py - 5, width: 10, height: 10)),
                        with: .color(p.color)
                    )
                }
                .frame(width: size.width, height: size.height)
                .overlay(alignment: .topLeading) {
                    Readout(point: p, unitLabel: unitLabel, showMmol: showMmol, basalText: basalText(at: p.date))
                        // Centred on the rule but kept inside the chart's width,
                        // sitting just above the plot.
                        .alignmentGuide(.leading) { dims in
                            -min(max(px - dims.width / 2, 0), max(0, size.width - dims.width))
                        }
                        .alignmentGuide(.top) { dims in
                            -(plotFrame.minY - dims.height)
                        }
                }
            }
        }

        /// The basal rate in effect at a reading: the step that began at or
        /// before it. Nil outside the basal lane (past the pump's last report
        /// the delivered rate is unknown), so no rate is ever guessed.
        private func basalText(at date: Date) -> String? {
            guard let first = basal.first, let last = basal.last,
                  date >= first.date, date <= last.date,
                  let step = basal.last(where: { $0.date <= date }) else { return nil }
            return "Basal \(ChartAccessibility.basalText(step.rate))"
        }

        /// Snaps to the nearest actual reading within five minutes of the finger,
        /// never an in-between value; further than that from any reading, nothing is shown.
        private func select(at location: CGPoint) {
            guard let date: Date = proxy.value(atX: location.x - plotFrame.minX) else { return }
            let target = date.timeIntervalSince1970
            var nearestId: Int64? = nil
            var nearestDelta = Double.greatestFiniteMagnitude
            for p in points {
                let delta = abs(TimeInterval(p.epochSeconds) - target)
                if delta < nearestDelta {
                    nearestDelta = delta
                    nearestId = p.epochSeconds
                }
            }
            if let nearestId, nearestDelta <= 5 * 60 {
                if selectedPointID != nearestId { selectedPointID = nearestId }
            } else if selectedPointID != nil {
                selectedPointID = nil
            }
        }
    }

    /// "131 mg/dL", then "9:40 PM · In range", then "Basal 0.85 u/h" where the
    /// rate at that time is known: the reading's own value, time and zone.
    fileprivate struct Readout: View {
        let point: Plotted
        let unitLabel: String
        let showMmol: Bool
        let basalText: String?

        var body: some View {
            let word = ChartAccessibility.zoneWord(point.zoneName)
            let when = point.date.formatted(date: .omitted, time: .shortened)
            VStack(alignment: .leading, spacing: 0) {
                Text(verbatim: "\(GlucoseChartView.axisNumber(point.value, mmol: showMmol)) \(unitLabel)")
                    .textRole(.metricInline)
                    .fontWeight(.semibold)
                Text(word.isEmpty ? when : "\(when) · \(word.prefix(1).uppercased() + word.dropFirst())")
                    .textRole(.caption)
                if let basalText {
                    Text(basalText)
                        .textRole(.caption)
                }
            }
            .padding(.horizontal, Spacing.xs)
            .padding(.vertical, Spacing.xxs)
            .background(Palette.elevated, in: RoundedRectangle(cornerRadius: Metrics.chipRadius, style: .continuous))
            .fixedSize()
        }
    }

    /// Taps on the event row: a tap on or near a symbol opens its bubble above
    /// the row and rings the symbol; a second tap on it, a tap on empty space,
    /// or eight seconds closes it. On Home the bubble opens the Events card.
    fileprivate struct EventTapLayer: View {
        let markers: [Marker]
        let proxy: ChartProxy
        /// The plot area, in this layer's coordinates.
        let plotFrame: CGRect
        let size: CGSize
        let ringSize: CGFloat
        let onOpenEvents: (() -> Void)?

        /// The event whose bubble is open, by its time and type, so a refresh keeps it.
        @State private var selectedID: String?

        /// A tap this close to a symbol's centre picks it: a 44-point target.
        private static let reach: CGFloat = 22

        var body: some View {
            Color.clear
                .frame(width: size.width, height: size.height)
                .contentShape(Rectangle())
                .onTapGesture(coordinateSpace: .local) { location in select(at: location) }
                .overlay(alignment: .topLeading) { bubble }
                .sensoryFeedback(.selection, trigger: selectedID) { _, new in new != nil }
                .task(id: selectedID) {
                    guard selectedID != nil else { return }
                    try? await Task.sleep(for: .seconds(8))
                    if !Task.isCancelled { selectedID = nil }
                }
        }

        @ViewBuilder
        private var bubble: some View {
            if let id = selectedID,
               let m = markers.first(where: { $0.id == id }),
               let x = proxy.position(forX: m.date) {
                let px = plotFrame.minX + x
                let py = plotFrame.midY
                let tint = EventMarkerGlyph.tint(for: m.type)
                Canvas { context, _ in
                    let r = ringSize / 2
                    context.stroke(
                        Path(ellipseIn: CGRect(x: px - r, y: py - r, width: ringSize, height: ringSize)),
                        with: .color(tint),
                        lineWidth: 1.5
                    )
                }
                .frame(width: size.width, height: size.height)
                .allowsHitTesting(false)
                .overlay(alignment: .topLeading) {
                    EventBubble(marker: m, showsAllEvents: onOpenEvents != nil)
                        .onTapGesture {
                            selectedID = nil
                            onOpenEvents?()
                        }
                        // Centred on the symbol but kept inside the chart's width,
                        // sitting just above the row.
                        .alignmentGuide(.leading) { dims in
                            -min(max(px - dims.width / 2, 0), max(0, size.width - dims.width))
                        }
                        .alignmentGuide(.top) { dims in
                            -(plotFrame.minY - dims.height - Spacing.xxs)
                        }
                }
            }
        }

        /// The symbol nearest the tap within reach, or none; tapping the open one closes it.
        private func select(at location: CGPoint) {
            var bestID: String?
            var bestDistance = CGFloat.greatestFiniteMagnitude
            for m in markers {
                guard let x = proxy.position(forX: m.date) else { continue }
                let distance = abs(plotFrame.minX + x - location.x)
                if distance <= Self.reach, distance < bestDistance {
                    bestDistance = distance
                    bestID = m.id
                }
            }
            if let bestID, bestID != selectedID {
                selectedID = bestID
            } else {
                selectedID = nil
            }
        }
    }

    /// What an event was: its symbol and name, the amounts, and its exact time,
    /// all as the shared event log wrote them. "All events" on Home.
    fileprivate struct EventBubble: View {
        let marker: Marker
        let showsAllEvents: Bool

        var body: some View {
            VStack(alignment: .leading, spacing: Spacing.tight) {
                HStack(spacing: Spacing.xxs) {
                    EventMarkerGlyph(type: marker.type, tinted: true)
                        .font(.footnote.weight(.semibold))
                    Text(marker.title)
                        .textRole(.caption, color: Palette.textPrimary)
                }
                if !marker.detail.isEmpty {
                    Text(marker.detail)
                        .textRole(.metricInline)
                        .fontWeight(.semibold)
                }
                Text(marker.when)
                    .textRole(.caption)
                if showsAllEvents {
                    HStack(spacing: Spacing.tight) {
                        Text("All events")
                        Image(systemName: "chevron.right")
                            .font(.caption2.weight(.semibold))
                    }
                    .textRole(.caption, color: Palette.accent)
                    .padding(.top, Spacing.tight)
                }
            }
            .padding(.horizontal, Spacing.xs)
            .padding(.vertical, Spacing.xs)
            .background(Palette.elevated, in: RoundedRectangle(cornerRadius: Metrics.chipRadius, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: Metrics.chipRadius, style: .continuous)
                    .strokeBorder(Palette.edgeHighlight, lineWidth: 1)
            )
            .fixedSize()
            .contentShape(Rectangle())
            .accessibilityHidden(true)
        }
    }

    /// The basal band, as on the desktop board: a filled step area from zero
    /// with a soft edge, and no scale of its own (the inspection readout gives
    /// the rate at any reading). Equatable, so it is skipped when its steps
    /// have not changed.
    fileprivate struct BasalLane: View, Equatable {
        let steps: [Step]
        let domain: ClosedRange<Date>
        let gridTimes: [Date]
        let axisLabelWidth: CGFloat
        let height: CGFloat

        /// A stretch where the rate is 0, from its step to the next.
        struct ZeroRun: Identifiable {
            let start: Date
            var end: Date
            var id: Date { start }
        }

        private var zeroRuns: [ZeroRun] {
            var runs: [ZeroRun] = []
            for i in steps.indices.dropLast() where steps[i].rate <= 0 {
                if let last = runs.last, last.end == steps[i].date {
                    runs[runs.count - 1].end = steps[i + 1].date
                } else {
                    runs.append(ZeroRun(start: steps[i].date, end: steps[i + 1].date))
                }
            }
            return runs
        }

        var body: some View {
            // A little headroom over the highest rate; a flat zero still shows a floor.
            let top = max(steps.map(\.rate).max() ?? 0, 0.1) * 1.15
            Chart {
                ForEach(steps) { s in
                    AreaMark(
                        x: .value("Time", s.date),
                        y: .value("u/h", s.rate)
                    )
                    .interpolationMethod(.stepEnd)
                    .foregroundStyle(Palette.basal.opacity(0.22))
                    .accessibilityHidden(true)

                    LineMark(
                        x: .value("Time", s.date),
                        y: .value("u/h", s.rate)
                    )
                    .interpolationMethod(.stepEnd)
                    .lineStyle(StrokeStyle(lineWidth: 1))
                    .foregroundStyle(Palette.basal.opacity(0.7))
                    .accessibilityLabel(s.date.formatted(date: .omitted, time: .shortened))
                    .accessibilityValue(ChartAccessibility.basalValue(s.rate))
                }

                // No basal going in: the floor of the lane in red while the rate is 0.
                ForEach(zeroRuns) { run in
                    RuleMark(
                        xStart: .value("Time", run.start),
                        xEnd: .value("Time", run.end),
                        y: .value("u/h", 0)
                    )
                    .lineStyle(StrokeStyle(lineWidth: 2))
                    .foregroundStyle(Palette.critical)
                    .accessibilityHidden(true)
                }
            }
            .chartXScale(domain: domain)
            .chartYScale(domain: 0...top)
            .chartYAxis {
                AxisMarks(position: .trailing, values: [top / 2]) { _ in
                    AxisValueLabel {
                        LaneCaption(text: "Basal", width: axisLabelWidth)
                    }
                }
            }
            .chartXAxis {
                AxisMarks(values: gridTimes) { _ in
                    AxisGridLine()
                        .foregroundStyle(Palette.gridLine)
                }
            }
            .frame(height: height)
        }
    }

    /// The time axis under the whole graph, as in CGM apps and Tandem
    /// Source: short ticks hanging from the axis line every hour (every half
    /// hour at 3 h), and longer ticks with the time under them at the label
    /// interval. Drawn as marks on its own lane with the same gutter as the
    /// lanes above, so every tick sits exactly under the same time above it.
    fileprivate struct TimeAxisLane: View, Equatable {
        let ticks: [TimeTick]
        let domain: ClosedRange<Date>
        let axisLabelWidth: CGFloat
        let height: CGFloat

        /// The axis line and the short ticks: a step brighter than the grid,
        /// so the axis reads as one. The long ticks are full strength.
        static let lineColor = Palette.textTertiary.opacity(0.55)

        /// Tick lengths in points.
        private static let longTick: CGFloat = 6
        private static let shortTick: CGFloat = 3

        var body: some View {
            // The lane runs 0 (bottom) to 1 (top, the axis line); ticks hang from the top.
            let longEnd = Double(1 - Self.longTick / max(height, 1))
            let shortEnd = Double(1 - Self.shortTick / max(height, 1))
            Chart {
                ForEach(ticks) { t in
                    RuleMark(
                        x: .value("Time", t.date),
                        yStart: .value("Axis", 1.0),
                        yEnd: .value("Tick", t.labelled ? longEnd : shortEnd)
                    )
                    .lineStyle(StrokeStyle(lineWidth: 1))
                    .foregroundStyle(t.labelled ? Palette.textTertiary : Self.lineColor)
                    .annotation(
                        position: .bottom,
                        alignment: .center,
                        spacing: 1,
                        overflowResolution: .init(x: .fit(to: .chart), y: .disabled)
                    ) {
                        if t.labelled {
                            Text(t.date, format: .dateTime.hour())
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(Palette.textSecondary)
                                .fixedSize()
                        }
                    }
                }
            }
            .chartXScale(domain: domain)
            .chartYScale(domain: 0...1)
            .chartXAxis(.hidden)
            .chartYAxis {
                AxisMarks(position: .trailing, values: [0.0]) { _ in
                    AxisValueLabel {
                        Color.clear.frame(width: axisLabelWidth, height: 1)
                    }
                }
            }
            .frame(height: height)
            // The times are read with each reading and in the window picker.
            .accessibilityHidden(true)
        }
    }
}

/// A lane's name in the axis gutter beside it, as on the desktop board:
/// "EVENTS", "BASAL". Small and muted; the lane's own marks carry the data.
private struct LaneCaption: View {
    let text: String
    let width: CGFloat

    var body: some View {
        Text(text.uppercased())
            .font(.system(size: 9, weight: .semibold))
            .tracking(0.4)
            .foregroundStyle(Palette.textSecondary)
            .lineLimit(1)
            .minimumScaleFactor(0.6)
            .frame(width: width, alignment: .trailing)
            .accessibilityHidden(true)
    }
}

/// The hairline between two lanes of the graph, across its full width.
private struct LaneDivider: View {
    var color: Color = Palette.gridLine

    var body: some View {
        Rectangle()
            .fill(color)
            .frame(height: 1)
            .accessibilityHidden(true)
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
