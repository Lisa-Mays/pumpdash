import SwiftUI

/// One detail card below the overview. Collapsed, it still shows its value and
/// where the value comes from; expanded, it adds the source time, the
/// supporting rows, any lists and a note. Cards open and close independently:
/// opening one never closes another.
struct DetailCardView: View {
    let card: DashboardContent.Card
    let expanded: Bool
    /// Briefly true after an overview element brought the user here.
    let highlighted: Bool
    /// False where the card is always open (a hidden card shown in a sheet): no chevron, no toggle.
    var collapsible = true
    /// Home is being edited: the header alone, with room at the start for the remove button.
    var editing = false
    let onToggle: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            header
            if expanded && !editing {
                details
                    .transition(reduceMotion ? .identity : .opacity.combined(with: .move(edge: .top)))
            }
        }
        .padding(Metrics.cardPadding)
        .frame(maxWidth: .infinity, alignment: .leading)
        .surface(.card)
        .overlay {
            // The arrival highlight: the accent edge, fading out.
            RoundedRectangle(cornerRadius: Metrics.cardRadius, style: .continuous)
                .strokeBorder(Palette.accent, lineWidth: 1.5)
                .opacity(highlighted ? 1 : 0)
                .allowsHitTesting(false)
                .accessibilityHidden(true)
        }
        .accessibilityElement(children: .contain)
    }

    // MARK: header (always shown; the toggle)

    @ViewBuilder
    private var header: some View {
        if collapsible && !editing {
            Button(action: onToggle) { headerContent }
                .buttonStyle(.plain)
                .accessibilityLabel(card.title)
                .accessibilityValue("\(spokenValue), \(expanded ? "expanded" : "collapsed")")
                .accessibilityHint(expanded ? "Hides details" : "Shows details")
                .accessibilityAddTraits(.isHeader)
        } else {
            headerContent
        }
    }

    private var headerContent: some View {
        VStack(alignment: .leading, spacing: Spacing.xs) {
            HStack(alignment: .firstTextBaseline, spacing: Spacing.xs) {
                if editing {
                    Color.clear.frame(width: 24, height: 1)
                }
                Image(systemName: card.symbol)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(Palette.textSecondary)
                    .frame(width: 22)
                    .accessibilityHidden(true)
                Text(card.title)
                    .textRole(.title)
                    .fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: Spacing.xs)
                if editing {
                    Image(systemName: "line.3.horizontal")
                        .font(.body.weight(.medium))
                        .foregroundStyle(Palette.textTertiary)
                        .accessibilityHidden(true)
                } else if collapsible {
                    Image(systemName: "chevron.down")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(Palette.textTertiary)
                        .rotationEffect(.degrees(expanded ? 180 : 0))
                        .accessibilityHidden(true)
                }
            }
            HStack(alignment: .firstTextBaseline, spacing: card.unit == "%" ? 1 : Spacing.xxs) {
                Text(card.value)
                    .textRole(.metric, color: card.zoneName.map { Palette.zone($0).ink } ?? card.tone.color())
                    .lineLimit(1)
                    .minimumScaleFactor(0.6)
                if let unit = card.unit {
                    Text(unit).textRole(.unit)
                }
                if let badge = card.badge {
                    TagBadge(text: badge)
                }
                if let word = card.levelWord {
                    LevelTag(word: word, critical: card.tone == .critical)
                }
            }
            // Glucose: the same status chip as the hero (urgent zones solid).
            if let chip = card.glucoseChip, let view = StatusChip.glucose(chip, zoneName: card.zoneName ?? "Unknown") {
                view
            }
            Text(card.summary)
                .textRole(.callout, color: card.tone == .caution || card.tone == .critical ? card.tone.color() : Palette.textSecondary)
                .fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(Rectangle())
    }

    /// The card's spoken text without its title, which the label already says.
    private var spokenValue: String {
        guard card.spoken.hasPrefix(card.title) else { return card.spoken }
        return String(card.spoken.dropFirst(card.title.count)).trimmingCharacters(in: CharacterSet(charactersIn: ", "))
    }

    // MARK: details (expanded only)

    private var details: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            Divider().overlay(Palette.gridLine)
            if let timestamp = card.timestamp {
                Label(timestamp, systemImage: "clock")
                    .textRole(.caption)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if !card.rows.isEmpty {
                VStack(spacing: Spacing.xs) {
                    ForEach(card.rows) { row in
                        DetailRow(row: row)
                    }
                }
            }
            ForEach(card.lists) { section in
                DetailList(section: section)
            }
            if let note = card.note {
                Text(note)
                    .textRole(.caption)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }
}

/// A label and its value, side by side where they fit and stacked where not.
private struct DetailRow: View {
    let row: DashboardContent.Row

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(alignment: .firstTextBaseline, spacing: Spacing.s) {
                label
                Spacer(minLength: Spacing.s)
                value.multilineTextAlignment(.trailing)
            }
            VStack(alignment: .leading, spacing: Spacing.tight) {
                label
                value
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(row.label), \(DayStatsContent.speakable(row.value))")
    }

    private var label: some View {
        Text(row.label).textRole(.callout)
    }

    private var value: some View {
        Text(row.value)
            .textRole(.metricInline, color: row.tone.color())
            .fixedSize(horizontal: false, vertical: true)
    }
}

/// A titled list inside a card: recent readings, today's meals, the pump log.
private struct DetailList: View {
    let section: DashboardContent.ListSection

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.xs) {
            Text(section.title)
                .textRole(.label)
                .accessibilityAddTraits(.isHeader)
            if section.items.isEmpty {
                if !section.empty.isEmpty {
                    Text(section.empty)
                        .textRole(.callout)
                        .fixedSize(horizontal: false, vertical: true)
                }
            } else {
                ForEach(section.items) { item in
                    HStack(alignment: .firstTextBaseline, spacing: Spacing.s) {
                        if let symbol = item.symbol {
                            Image(systemName: symbol)
                                .foregroundStyle(item.tone == .critical ? Palette.critical : Palette.marker)
                                .frame(width: 22)
                                .accessibilityHidden(true)
                        }
                        VStack(alignment: .leading, spacing: Spacing.tight) {
                            Text(item.title)
                                .textRole(.body, color: item.tone.color())
                                .fixedSize(horizontal: false, vertical: true)
                            if !item.detail.isEmpty {
                                Text(item.detail)
                                    .textRole(.callout)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                        }
                        Spacer(minLength: Spacing.xs)
                        if !item.time.isEmpty {
                            Text(item.time)
                                .textRole(.metricInline, color: Palette.textSecondary)
                                .fixedSize()
                        }
                    }
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel(item.spoken)
                }
            }
        }
    }
}
