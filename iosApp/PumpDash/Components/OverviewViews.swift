import SwiftUI

/// Tones from DashboardContent as colours. Every caution and critical tone also has words.
extension DashboardContent.Tone {
    func color(normal: Color = Palette.textPrimary) -> Color {
        switch self {
        case .normal: return normal
        case .positive: return Palette.teal
        case .muted: return Palette.textSecondary
        case .caution: return Palette.caution
        case .critical: return Palette.critical
        }
    }
}

/// One bar of the board: compact items, label and value on one line, as on
/// the desktop. Items keep their own widths and wrap onto another row when
/// the next one doesn't fit; each row then shares what is left, so the bar
/// runs edge to edge. Tapping an item opens its detail card.
struct BarStack: View {
    let items: [DashboardContent.OverviewItem]
    let onOpen: (DashboardContent.CardID) -> Void

    var body: some View {
        FlowRow(spacing: Self.spacing, rowSpacing: Self.spacing) {
            ForEach(items) { item in
                BarItem(item: item, accent: Self.accent(item.destination),
                        highlighted: item.destination == .iob) { onOpen(item.destination) }
            }
        }
        // Let the bars grow for low-vision text sizes: FlowRow gives each pill
        // the full width (one per row) as it grows, so the most-used values
        // stay readable instead of being frozen small. Capped just short of
        // the maximum, past which a single pill would fill the screen.
        .dynamicTypeSize(...DynamicTypeSize.accessibility2)
    }

    static let spacing: CGFloat = 6

    /// The value's colour while current, as on the desktop board.
    static func accent(_ id: DashboardContent.CardID) -> Color {
        switch id {
        case .iob: return Palette.accent
        case .timeInRange: return Palette.zone("InRange").ink
        default: return Palette.textPrimary
        }
    }
}

/// A desktop-board pill: "IOB 0.36 u EST", "BOLUS 3.89 u · 1h ago",
/// "PUMP DATA 34m ago ⚠ Late". Near-black with a thin edge; IOB is tinted
/// blue. A tier is said in words with an icon, never by colour alone.
struct BarItem: View {
    let item: DashboardContent.OverviewItem
    var accent: Color = Palette.textPrimary
    var highlighted = false
    let onOpen: () -> Void

    private var shape: RoundedRectangle {
        RoundedRectangle(cornerRadius: Metrics.pillRadius, style: .continuous)
    }

    var body: some View {
        Button(action: onOpen) {
            HStack(alignment: .firstTextBaseline, spacing: Spacing.xxs + 1) {
                Text(item.label)
                    .font(.caption.weight(.medium))
                    .textCase(.uppercase)
                    .tracking(0.5)
                    .foregroundStyle(Palette.textSecondary)
                HStack(alignment: .firstTextBaseline, spacing: item.unit == "%" ? 1 : 2) {
                    Text(item.value)
                        .font(Typography.numeral(.callout))
                        .foregroundStyle(item.tone.color(normal: accent))
                        // The number is the last thing to give way.
                        .layoutPriority(1)
                    if let unit = item.unit {
                        Text(unit)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(Palette.textSecondary)
                    }
                }
                if let badge = item.badge {
                    TagBadge(text: badge)
                }
                if let word = item.levelWord {
                    LevelTag(word: word, critical: item.tone == .critical)
                }
                if let detail = item.detail {
                    Text("· \(detail)")
                        .font(.caption)
                        .foregroundStyle(item.tone == .caution || item.tone == .critical
                                         ? item.tone.color() : Palette.textSecondary)
                        .truncationMode(.tail)
                        // Gives way first if a bar is ever too narrow for the whole line.
                        .layoutPriority(-1)
                }
            }
            .lineLimit(1)
            .padding(.horizontal, Spacing.xs + Spacing.tight)
            .frame(maxWidth: .infinity, minHeight: Self.height, maxHeight: .infinity, alignment: .leading)
            .background(highlighted ? Palette.accentSurface : Palette.card, in: shape)
            .overlay(shape.strokeBorder(highlighted ? Palette.accentEdge : Palette.edgeHighlight, lineWidth: 1))
            .contentShape(shape)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(item.spoken)
        .accessibilityHint("Shows details")
    }

    /// Compact, as on the desktop board, but a 44-pt tap target.
    static let height: CGFloat = 44
}

/// Items at their own widths, wrapping onto a new row when the next one
/// doesn't fit; each row shares its leftover space equally, and its items
/// take the row's tallest height. An item wider than the bar gets the bar.
/// Asked for its ideal size, it reports one line at the items' own widths.
struct FlowRow: Layout {
    var spacing: CGFloat
    var rowSpacing: CGFloat

    private struct Line {
        var indices: [Int]
        var widths: [CGFloat]
        var height: CGFloat
    }

    private func lines(in width: CGFloat, _ subviews: Subviews) -> [Line] {
        let ideal = subviews.map { $0.sizeThatFits(.unspecified).width }
        var lines: [Line] = []
        var current: [Int] = []
        var used: CGFloat = 0
        for (index, w) in ideal.enumerated() {
            let needed = current.isEmpty ? w : used + spacing + w
            if !current.isEmpty && needed > width {
                lines.append(line(current, ideal, width, subviews))
                current = [index]
                used = w
            } else {
                current.append(index)
                used = needed
            }
        }
        if !current.isEmpty { lines.append(line(current, ideal, width, subviews)) }
        return lines
    }

    private func line(_ indices: [Int], _ ideal: [CGFloat], _ width: CGFloat, _ subviews: Subviews) -> Line {
        let natural = indices.reduce(0) { $0 + ideal[$1] } + spacing * CGFloat(indices.count - 1)
        let extra = max(0, width - natural) / CGFloat(indices.count)
        let widths = indices.map { min(width, ideal[$0] + extra) }
        let height = zip(indices, widths)
            .map { subviews[$0].sizeThatFits(ProposedViewSize(width: $1, height: nil)).height }
            .max() ?? 0
        return Line(indices: indices, widths: widths, height: height)
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        guard let width = proposal.width, width.isFinite else {
            let ideal = subviews.map { $0.sizeThatFits(.unspecified) }
            return CGSize(width: ideal.map(\.width).reduce(0, +) + spacing * CGFloat(max(0, subviews.count - 1)),
                          height: ideal.map(\.height).max() ?? 0)
        }
        let all = lines(in: width, subviews)
        let height = all.map(\.height).reduce(0, +) + rowSpacing * CGFloat(max(0, all.count - 1))
        return CGSize(width: width, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var y = bounds.minY
        for line in lines(in: bounds.width, subviews) {
            var x = bounds.minX
            for (index, width) in zip(line.indices, line.widths) {
                subviews[index].place(at: CGPoint(x: x, y: y), anchor: .topLeading,
                                      proposal: ProposedViewSize(width: width, height: line.height))
                x += width + spacing
            }
            y += line.height + rowSpacing
        }
    }
}

extension View {
    /// A board bar's rule: a thin line along one edge that runs the full width
    /// of the screen, past the page inset, as the desktop board's bars do.
    func barRule(_ edge: VerticalEdge) -> some View {
        overlay(alignment: edge == .top ? .top : .bottom) {
            Rectangle()
                .fill(Palette.gridLine)
                .frame(height: 1)
                .padding(.horizontal, -Metrics.pageInset)
                .allowsHitTesting(false)
                .accessibilityHidden(true)
        }
    }
}
