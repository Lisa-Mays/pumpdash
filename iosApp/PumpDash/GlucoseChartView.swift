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
///
/// Rendering cost is kept off the hot paths:
///  - everything derived from the DisplayModel is worked out once per display,
///    window, unit and layout width (`ChartMemo`), so a re-render for any other
///    reason (a card opening above it on Home, a sheet closing) re-maps nothing;
///  - the glucose and basal lanes are Equatable views, which SwiftUI skips when
///    their data has not changed;
///  - press-and-hold inspection lives in its own layer that owns the selection,
///    so a finger moving along the plot redraws only the rule, the dot and the
///    readout, never the series under them.
struct GlucoseChartView: View {
    let display: DisplayModel
    let hours: Int
    /// Glucose lane height: shorter on Home, taller on Trends.
    var chartHeight: CGFloat = 220
    /// "Glucose" over the panel. Off on Home, where the reading sits right above it.
    var showsTitle = true
    /// Draw and label the whole chart in mmol/L instead of mg/dL. The reading
    /// above the chart and this must agree, or a number reads as the wrong unit.
    var showMmol = false
    let onWindowChange: (Int) -> Void
    /// Opens the Events card from the event lane (Home only).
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

    fileprivate struct Marker: Identifiable, Equatable {
        let id: Int
        let date: Date
        let type: String
        let label: String
        /// Event-lane row from EventLaneLayout; 0 is the top row.
        let row: Int
        let showsLabel: Bool
    }

    fileprivate struct Step: Identifiable, Equatable {
        let id: Int
        let date: Date
        let rate: Double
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
        /// Hours between time labels.
        let labelStrideHours: Int
        let unitLabel: String
        let showMmol: Bool
    }

    /// Everything the panel draws, worked out once per display.
    fileprivate struct Derived {
        let series: SeriesData
        let markers: [Marker]
        let markerRows: Int
        let steps: [Step]
        /// "Glucose chart, last 3 hours: 36 readings, … Newest 131 at 9:40 PM, in range."
        let spokenOverview: String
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
            let labelCharWidth: CGFloat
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

    /// Hours between time labels: at most four labels in any window, short
    /// enough ("10 AM") that they never run into each other.
    private static func strideHours(for hours: Int) -> Int {
        switch hours {
        case ...3: return 1
        case ...6: return 2
        case ...12: return 3
        default: return 6
        }
    }

    /// The event lane grows to at most this many rows of markers.
    private static let maxMarkerRows = 4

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
                labelCharWidth: labelCharWidth, markerGlyphWidth: markerGlyphWidth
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

        // Markers at their own times, placed in rows so none covers another
        // (the shared module's fan offsets only separate markers within one slot).
        // Marker labels are readable at 3 and 6 hours; wider windows show symbols only.
        var markers: [Marker] = []
        let source = display.chartMarkers
        if !source.isEmpty {
            let startSeconds = Double(display.chartStartEpochSeconds)
            let span = max(60, Double(display.chartEndEpochSeconds) - startSeconds)
            let width = Double(plotWidth)
            let showLabels = hours <= 6
            let xs = source.map { (Double($0.epochSeconds) - startSeconds) / span * width }
            let labelWidths = source.map { showLabels ? Double($0.label.count) * Double(labelCharWidth) : 0 }
            let placed = EventLaneLayout.place(
                x: xs, labelWidths: labelWidths, plotWidth: width,
                glyphWidth: Double(markerGlyphWidth), gap: 2, maxRows: Self.maxMarkerRows
            )
            markers = source.enumerated().map { i, m in
                Marker(id: i, date: Self.date(m.epochSeconds), type: m.type, label: m.label,
                       row: placed[i].row, showsLabel: placed[i].showsLabel)
            }
        }
        let markerRows = max(1, (markers.map(\.row).max() ?? 0) + 1)

        var steps: [Step] = []
        steps.reserveCapacity(display.basalPoints.count)
        for (i, b) in display.basalPoints.enumerated() {
            steps.append(Step(id: i, date: Self.date(b.epochSeconds), rate: b.value))
        }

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
                labelStrideHours: Self.strideHours(for: hours),
                unitLabel: mmol ? "mmol/L" : "mg/dL",
                showMmol: mmol
            ),
            markers: markers,
            markerRows: markerRows,
            steps: steps,
            spokenOverview: "\(ChartAccessibility.label(hours: hours)): \(summary)"
        )
    }

    // MARK: layout

    /// One bordered panel, as on the desktop board: the window pills (and the
    /// title, off Home) on top, the glucose lane, the event and basal lanes,
    /// then the colour key and what the axes measure.
    var body: some View {
        let d = derived
        VStack(alignment: .leading, spacing: Spacing.xs) {
            header(d)
            SeriesChart(data: d.series, chartHeight: chartHeight, axisLabelWidth: axisLabelWidth)
                .equatable()
                // The plot width the event lane lays its markers out against.
                .background {
                    GeometryReader { g in
                        Color.clear
                            .onAppear { plotWidth = max(1, g.size.width - axisLabelWidth - 6) }
                            .onChange(of: g.size.width) { _, w in plotWidth = max(1, w - axisLabelWidth - 6) }
                    }
                }
            // Events have their own lane, so a marker never covers a reading near the floor.
            if !d.markers.isEmpty {
                eventSection(d)
            }
            // Basal arrives bounded: from the window start to the pump's last
            // report. Past that the delivered rate is unknown, so nothing is drawn.
            if d.steps.count >= 2 {
                VStack(alignment: .leading, spacing: Spacing.tight) {
                    laneTitle("Basal")
                    BasalLane(steps: d.steps, domain: d.series.domain, axisLabelWidth: axisLabelWidth)
                        .equatable()
                }
            }
            VStack(alignment: .leading, spacing: Spacing.xxs) {
                legend
                // The axis follows the unit the reading shows; the footer names it.
                Text(footerText(d))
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

    /// A lane's name above it, as on the desktop board.
    private func laneTitle(_ title: String) -> some View {
        Text(title)
            .textRole(.label)
            .accessibilityHidden(true)
    }

    /// The event lane under its name. On Home a tap anywhere on it opens the
    /// Events card (a plain tap, so a swipe here still scrolls the page).
    @ViewBuilder
    private func eventSection(_ d: Derived) -> some View {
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
            eventLane(d)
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
        guard d.steps.count >= 2 else { return "Glucose, \(unit)" }
        let basal = display.pumpDataClockText.isEmpty
            ? "Basal, u/h"
            : "Basal, u/h · pump data to \(display.pumpDataClockText)"
        return "Glucose, \(unit) · \(basal)"
    }

    /// Event markers in their own lane: monochrome symbols, one per event
    /// type (the same as History), fanned out where they share a slot.
    private func eventLane(_ d: Derived) -> some View {
        let placed = d.markers
        let rows = d.markerRows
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
        .chartXScale(domain: d.series.domain)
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

    // MARK: lanes

    /// The glucose lane: the range band, the line and its dots, and both axes.
    /// Equatable, so SwiftUI skips it when the panel re-renders with the same
    /// data. The press-and-hold layer sits in its overlay and redraws on its own.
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
            .chartXAxis {
                AxisMarks(values: .stride(by: .hour, count: data.labelStrideHours)) { _ in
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
                    SelectionLayer(
                        points: data.plotted,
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
                    Readout(point: p, unitLabel: unitLabel, showMmol: showMmol)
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

    /// "131 mg/dL", then "9:40 PM · In range": the reading's own value, time and zone.
    fileprivate struct Readout: View {
        let point: Plotted
        let unitLabel: String
        let showMmol: Bool

        var body: some View {
            let word = ChartAccessibility.zoneWord(point.zoneName)
            let when = point.date.formatted(date: .omitted, time: .shortened)
            VStack(alignment: .leading, spacing: 0) {
                Text(verbatim: "\(GlucoseChartView.axisNumber(point.value, mmol: showMmol)) \(unitLabel)")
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
    }

    /// The basal lane. Equatable, so it is skipped when its steps have not changed.
    fileprivate struct BasalLane: View, Equatable {
        let steps: [Step]
        let domain: ClosedRange<Date>
        let axisLabelWidth: CGFloat

        var body: some View {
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
