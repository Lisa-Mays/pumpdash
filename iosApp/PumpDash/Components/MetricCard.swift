import SwiftUI

/// One information module: a muted label, a prominent value with its unit,
/// and a subtitle saying where the number comes from. Primary surface, lit
/// edge, no shadow. Heights match within a grid row because the card fills
/// the height it is offered.
struct MetricCard: View {
    let metric: DayStatsContent.Metric
    var barColor: Color = Palette.inRange.fill

    /// Keeps a row of cards the same height at every text size.
    @ScaledMetric(relativeTo: .title) private var minHeight: CGFloat = 116
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.xs) {
            HStack(alignment: .firstTextBaseline, spacing: Spacing.xxs) {
                Text(metric.label)
                    .textRole(.label)
                    .fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: Spacing.xxs)
                if let badge = metric.badge {
                    TagBadge(text: badge)
                }
            }

            // "75%" sits tight; "2.35 u" and "153 mg/dL" get a normal space.
            HStack(alignment: .firstTextBaseline, spacing: metric.unit == "%" ? 1 : Spacing.xxs) {
                Text(metric.value)
                    .textRole(.metric, color: metric.valueIsMuted ? Palette.textSecondary : Palette.textPrimary)
                    .lineLimit(1)
                    // Shrinks a little rather than ever cutting a value off.
                    .minimumScaleFactor(0.7)
                    .contentTransition(.numericText())
                if let unit = metric.unit {
                    Text(unit)
                        .textRole(.unit)
                }
            }
            .animation(Motion.state(reduceMotion: reduceMotion), value: metric.value)

            if let fraction = metric.barFraction {
                MeterBar(fraction: fraction, color: barColor)
            }

            Spacer(minLength: 0)

            Text(metric.subtitle)
                .textRole(.caption, color: metric.subtitleIsWarning ? Palette.caution : Palette.textSecondary)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(Metrics.cardPadding)
        .frame(maxWidth: .infinity, minHeight: minHeight, maxHeight: .infinity, alignment: .topLeading)
        .surface(.card)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(metric.spokenLabel)
        .accessibilityValue(metric.spokenValue)
    }
}

/// A thin horizontal proportion bar on the elevated track.
struct MeterBar: View {
    let fraction: Double
    let color: Color

    var body: some View {
        GeometryReader { geo in
            ZStack(alignment: .leading) {
                Capsule().fill(Palette.elevated)
                Capsule()
                    .fill(color)
                    .frame(width: geo.size.width * CGFloat(min(max(fraction, 0), 1)))
            }
        }
        .frame(height: 6)
        .accessibilityHidden(true)
    }
}
