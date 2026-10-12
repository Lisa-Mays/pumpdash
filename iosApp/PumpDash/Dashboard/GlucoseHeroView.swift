import SwiftUI
import PumpDashCore

/// The central instrument: current glucose, its trend, its zone in words, and
/// how old the reading is. Tap for the exact reading time and the longer
/// trend sentence. What it says is decided in GlucoseHeroContent.
///
/// A thin status rail on the leading edge carries the zone colour while the
/// reading is live, and turns neutral grey once it is not, so an old reading
/// never wears a zone colour. It only repeats what the chip says in words;
/// it never replaces it.
struct GlucoseHeroView: View {
    let display: DisplayModel

    /// Same key Settings writes; observed, so switching units updates at once.
    @AppStorage("units.mmol") private var showMmol = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var showDetails = false

    private var content: GlucoseHeroContent {
        GlucoseHeroContent(GlucoseHeroContent.Input(
            glucoseText: display.glucoseText,
            glucoseMmolText: display.glucoseMmolText,
            zoneName: display.zoneName,
            zoneLabel: display.zoneLabel,
            trendLevel: display.trendLevel,
            trendArrow: display.trendArrow,
            trendText: display.trendText,
            deltaText: display.deltaText,
            readingAgeText: display.readingAgeText,
            readingClockText: display.readingClockText,
            readingIsStale: display.readingIsStale,
            glucoseSource: display.glucoseSource,
            summaryText: display.summaryText,
            showMmol: showMmol,
            cgmFreshness: display.cgmFreshness,
            cgmCheckedText: display.cgmCheckedText
        ))
    }

    /// Zone colour while live; secondary once the reading is old or missing.
    private func valueColor(_ c: GlucoseHeroContent) -> Color {
        c.dimmed ? Palette.textSecondary : Palette.zone(c.zoneName).ink
    }

    private func railColor(_ c: GlucoseHeroContent) -> Color {
        if !c.hasReading { return Palette.elevated }
        if c.dimmed { return Palette.textTertiary }
        return Palette.zone(c.zoneName).fill
    }

    private static let railWidth: CGFloat = 3

    private func hasDetails(_ c: GlucoseHeroContent) -> Bool {
        !c.clockLine.isEmpty || !c.checkLine.isEmpty || !c.summary.isEmpty
    }

    private var motion: Animation? { Motion.state(reduceMotion: reduceMotion) }

    var body: some View {
        let c = content
        Button {
            guard hasDetails(c) else { return }
            withAnimation(motion) { showDetails.toggle() }
        } label: {
            VStack(alignment: .leading, spacing: Spacing.s) {
                reading(c)
                status(c)
                age(c)
                if showDetails && hasDetails(c) {
                    details(c)
                        .transition(.opacity.combined(with: .move(edge: .top)))
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.leading, Self.railWidth + Spacing.s)
            // Behind the content, so it always runs the full height of the hero.
            .background(alignment: .leading) {
                Capsule()
                    .fill(railColor(c))
                    .frame(width: Self.railWidth)
                    .accessibilityHidden(true)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(SteadyPressStyle())
        .animation(motion, value: c.value)
        .animation(motion, value: c.dimmed)
        .animation(motion, value: display.trendLevel)
        .animation(motion, value: c.zoneName)
        // A Button is already one VoiceOver element; its label is replaced, its action kept.
        .accessibilityLabel(c.spokenLabel)
        .accessibilityValue(c.spokenSummary)
        .accessibilityHint(hasDetails(c) ? "Shows or hides the reading time and recent trend." : "")
        .accessibilityRemoveTraits(hasDetails(c) ? [] : .isButton)
    }

    // MARK: value, arrow, unit

    /// 88 pt where it fits, 76 pt on narrow widths, and shrinks rather than
    /// truncates as a last resort (long mmol values, Display Zoom).
    private func reading(_ c: GlucoseHeroContent) -> some View {
        ViewThatFits(in: .horizontal) {
            readingRow(c, size: Typography.heroLarge)
            readingRow(c, size: Typography.heroCompact)
            readingRow(c, size: Typography.heroCompact)
                .minimumScaleFactor(0.5)
        }
    }

    private func readingRow(_ c: GlucoseHeroContent, size: CGFloat) -> some View {
        HStack(alignment: .lastTextBaseline, spacing: size * 0.08) {
            Text(c.value)
                .font(.system(size: size, weight: .semibold).monospacedDigit())
                .foregroundStyle(valueColor(c))
                .contentTransition(.numericText(value: Double(display.glucoseValue)))
                .lineLimit(1)
            VStack(alignment: .leading, spacing: Spacing.xxs) {
                TrendGlyph(level: display.trendLevel, fallbackArrow: display.trendArrow, size: size * 0.4)
                    .foregroundStyle(valueColor(c))
                if c.hasReading {
                    Text(c.unit)
                        .textRole(.unit)
                }
            }
        }
    }

    // MARK: zone and trend

    private func status(_ c: GlucoseHeroContent) -> some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: Spacing.xs) { statusParts(c) }
            VStack(alignment: .leading, spacing: Spacing.xs) { statusParts(c) }
        }
    }

    @ViewBuilder
    private func statusParts(_ c: GlucoseHeroContent) -> some View {
        if let chip = StatusChip.glucose(c.chip, zoneName: c.zoneName) {
            chip
        }
        if !c.trendLine.isEmpty {
            Text(c.trendLine)
                .textRole(.callout, color: c.dimmed ? Palette.textSecondary : Palette.textPrimary)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    // MARK: reading age

    @ViewBuilder
    private func age(_ c: GlucoseHeroContent) -> some View {
        if !c.lastReadingLine.isEmpty {
            // Unavailable: a muted explanation in place of a current value.
            HStack(spacing: Spacing.xxs) {
                Image(systemName: "clock")
                    .imageScale(.small)
                Text(c.lastReadingLine)
                    .fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: Spacing.xs)
                if hasDetails(c) {
                    Image(systemName: "chevron.down")
                        .imageScale(.small)
                        .rotationEffect(.degrees(showDetails ? 180 : 0))
                        .foregroundStyle(Palette.textTertiary)
                }
            }
            .textRole(.caption)
        } else if !c.ageLine.isEmpty {
            HStack(spacing: Spacing.xxs) {
                Image(systemName: c.ageIsWarning ? "exclamationmark.triangle.fill" : "sensor.tag.radiowaves.forward")
                    .imageScale(.small)
                Text(c.ageLine)
                    .fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: Spacing.xs)
                if hasDetails(c) {
                    Image(systemName: "chevron.down")
                        .imageScale(.small)
                        .rotationEffect(.degrees(showDetails ? 180 : 0))
                        .foregroundStyle(Palette.textTertiary)
                }
            }
            .textRole(.caption, color: c.ageIsWarning ? Palette.caution : Palette.textSecondary)
        }
    }

    // MARK: on request

    private func details(_ c: GlucoseHeroContent) -> some View {
        VStack(alignment: .leading, spacing: Spacing.xs) {
            Divider().overlay(Palette.gridLine)
            if !c.clockLine.isEmpty {
                Label(c.clockLine, systemImage: "clock")
            }
            if !c.checkLine.isEmpty {
                Label(c.checkLine, systemImage: "arrow.clockwise")
            }
            if !c.summary.isEmpty {
                Label(c.summary, systemImage: "text.alignleft")
            }
        }
        .textRole(.caption)
        .fixedSize(horizontal: false, vertical: true)
    }
}

/// The hero never flickers when pressed: the chevron turning and the details
/// appearing are the feedback, and the glucose number stays perfectly still.
private struct SteadyPressStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
    }
}
