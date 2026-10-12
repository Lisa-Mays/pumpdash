import SwiftUI

/// Tones from DashboardContent as colours. Every non-normal tone also has words.
extension DashboardContent.Tone {
    func color(normal: Color = Palette.textPrimary) -> Color {
        switch self {
        case .normal: return normal
        case .muted: return Palette.textSecondary
        case .caution: return Palette.caution
        case .critical: return Palette.critical
        }
    }
}

/// A desktop-style overview chip: a small uppercase label over the value and
/// its unit, with one short line under it. The whole chip is the button that
/// opens its detail card.
struct OverviewChip: View {
    let item: DashboardContent.OverviewItem
    /// The value's colour while current: data blue for IOB, in-range teal for TIR.
    var accent: Color = Palette.textPrimary
    let onOpen: () -> Void

    var body: some View {
        Button(action: onOpen) {
            VStack(alignment: .leading, spacing: Spacing.tight) {
                Text(item.label)
                    .textRole(.label)
                    .lineLimit(1)
                HStack(alignment: .firstTextBaseline, spacing: item.unit == "%" ? 1 : Spacing.tight) {
                    Text(item.value)
                        .textRole(.metricCompact, color: item.tone.color(normal: accent))
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)
                    if let unit = item.unit {
                        Text(unit)
                            .textRole(.unit)
                            .lineLimit(1)
                    }
                }
                if let word = item.levelWord {
                    // The tier in words, so colour is never the only signal.
                    LevelTag(word: word, critical: item.tone == .critical)
                }
                HStack(spacing: Spacing.xxs) {
                    if let badge = item.badge { TagBadge(text: badge) }
                    if let detail = item.detail {
                        Text(detail)
                            .textRole(.caption, color: item.tone == .caution || item.tone == .critical
                                      ? item.tone.color() : Palette.textSecondary)
                            .lineLimit(2)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
            }
            .frame(maxWidth: .infinity, minHeight: 44, maxHeight: .infinity, alignment: .topLeading)
            .padding(.horizontal, Spacing.s)
            .padding(.vertical, Spacing.xs + Spacing.tight)
            .surface(.card, radius: Metrics.tileRadius)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(item.spoken)
        .accessibilityHint("Shows details")
    }
}

/// A fact in the pump row: "SITE 10h ago". Tappable, with a 44-point target.
struct PumpFact: View {
    let item: DashboardContent.OverviewItem
    let onOpen: () -> Void

    var body: some View {
        Button(action: onOpen) {
            VStack(alignment: .leading, spacing: Spacing.tight) {
                Text(item.label)
                    .textRole(.label)
                    .lineLimit(1)
                Text(item.value)
                    .textRole(.metricInline, color: item.tone.color())
                    .fontWeight(.semibold)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
                if let detail = item.detail {
                    LevelTag(word: detail, critical: item.tone == .critical)
                }
            }
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .topLeading)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(item.spoken)
        .accessibilityHint("Shows details")
    }
}

/// A row of equal-width overview chips (like the desktop board) that becomes a
/// two-column grid at larger text sizes, so nothing is squeezed or clipped.
struct ChipRow<Item: Identifiable, Cell: View>: View {
    let items: [Item]
    @ViewBuilder let cell: (Item) -> Cell

    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        if typeSize >= .xxLarge || items.count > 4 {
            grid
        } else {
            HStack(alignment: .top, spacing: Metrics.tileSpacing) {
                ForEach(items) { cell($0) }
            }
            .fixedSize(horizontal: false, vertical: true)
        }
    }

    private var grid: some View {
        LazyVGrid(columns: [GridItem(.flexible(), spacing: Metrics.tileSpacing, alignment: .top),
                            GridItem(.flexible(), spacing: Metrics.tileSpacing, alignment: .top)],
                  alignment: .leading, spacing: Metrics.tileSpacing) {
            ForEach(items) { cell($0) }
        }
    }
}
