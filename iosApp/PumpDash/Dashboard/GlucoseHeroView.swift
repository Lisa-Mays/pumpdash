import SwiftUI
import PumpDashCore

/// The central instrument, as on the desktop board: current glucose and its
/// trend, its zone in words, how old the reading is, and the shared module's
/// sentence about the recent pattern. Tapping opens the Glucose detail card.
/// What it says is decided in GlucoseHeroContent.
///
/// A thin status rail on the leading edge carries the zone colour while the
/// reading is live, and turns neutral grey once it is not, so an old reading
/// never wears a zone colour. It only repeats what the chip says in words;
/// it never replaces it.
struct GlucoseHeroView: View {
    let display: DisplayModel
    /// Opens the Glucose detail card.
    let onOpen: () -> Void

    /// Same key Settings writes; observed, so switching units updates at once.
    @AppStorage("units.mmol") private var showMmol = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var content: GlucoseHeroContent {
        GlucoseHeroContent(GlucoseHeroContent.Input(display, showMmol: showMmol))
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

    private var motion: Animation? { Motion.state(reduceMotion: reduceMotion) }

    var body: some View {
        let c = content
        Button(action: onOpen) {
            VStack(alignment: .leading, spacing: Spacing.xs) {
                reading(c)
                status(c)
                age(c)
                if !c.summary.isEmpty {
                    Text(c.summary)
                        .textRole(.callout)
                        .fixedSize(horizontal: false, vertical: true)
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
        .accessibilityHint("Shows glucose details")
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
            Label(c.lastReadingLine, systemImage: "clock")
                .textRole(.caption)
                .fixedSize(horizontal: false, vertical: true)
        } else if !c.ageLine.isEmpty {
            Label(c.ageLine, systemImage: c.ageIsWarning ? "exclamationmark.triangle.fill" : "sensor.tag.radiowaves.forward")
                .textRole(.caption, color: c.ageIsWarning ? Palette.caution : Palette.textSecondary)
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}

/// The hero never flickers when pressed: the glucose number stays perfectly
/// still, and arriving at the Glucose card is the feedback.
private struct SteadyPressStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
    }
}

extension GlucoseHeroContent.Input {
    /// The glucose fields of a DisplayModel, as they come, with the unit preference.
    init(_ d: DisplayModel, showMmol: Bool) {
        self.init(
            glucoseText: d.glucoseText,
            glucoseMmolText: d.glucoseMmolText,
            zoneName: d.zoneName,
            zoneLabel: d.zoneLabel,
            trendLevel: d.trendLevel,
            trendArrow: d.trendArrow,
            trendText: d.trendText,
            deltaText: d.deltaText,
            readingAgeText: d.readingAgeText,
            readingClockText: d.readingClockText,
            readingIsStale: d.readingIsStale,
            glucoseSource: d.glucoseSource,
            summaryText: d.summaryText,
            showMmol: showMmol,
            cgmFreshness: d.cgmFreshness,
            cgmCheckedText: d.cgmCheckedText
        )
    }
}
