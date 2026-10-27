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
/// runs edge to edge. Tapping an item opens its detail card; an item that
/// switches what it shows (Site, Sensor) switches instead, and its card opens
/// from a long press or the VoiceOver action "Show details".
struct BarStack: View {
    let items: [DashboardContent.OverviewItem]
    let onOpen: (DashboardContent.CardID) -> Void
    /// Called with the item's id when an item with togglesOnTap is tapped.
    var onToggle: ((String) -> Void)? = nil
    /// Set while Home is being edited, with the place this bar is.
    var edit: BoardEditing? = nil
    var place: BoardLayout.Place = .top

    var body: some View {
        FlowRow(spacing: Self.spacing, rowSpacing: Self.spacing) {
            ForEach(items) { item in
                if let edit {
                    BarItem(item: item, accent: Self.accent(item), highlighted: Self.isIob(item), editing: true) {}
                        .boardEditing(item, among: items, in: place, edit: edit, radius: Metrics.pillRadius)
                } else if item.togglesOnTap, let onToggle {
                    BarItem(item: item, accent: Self.accent(item), highlighted: Self.isIob(item),
                            hint: "Switches between time since the last change and time until the next") { onToggle(item.id) }
                        .contentShape(.contextMenuPreview, RoundedRectangle(cornerRadius: Metrics.pillRadius, style: .continuous))
                        .contextMenu {
                            Button("Show details", systemImage: "info.circle") { onOpen(item.destination) }
                        }
                        .accessibilityAction(named: "Show details") { onOpen(item.destination) }
                } else {
                    BarItem(item: item, accent: Self.accent(item), highlighted: Self.isIob(item)) { onOpen(item.destination) }
                }
            }
        }
        // Let the bars grow for low-vision text sizes: FlowRow gives each pill
        // the full width (one per row) as it grows, so the most-used values
        // stay readable instead of being frozen small. Capped just short of
        // the maximum, past which a single pill would fill the screen.
        .dynamicTypeSize(...DynamicTypeSize.accessibility2)
    }

    static let spacing: CGFloat = 6

    /// The value's colour while current, as on the desktop board. By the
    /// item, not its card: Basal opens the IOB card too.
    static func accent(_ item: DashboardContent.OverviewItem) -> Color {
        if isIob(item) { return Palette.accent }
        return item.destination == .timeInRange ? Palette.zone("InRange").ink : Palette.textPrimary
    }

    /// Insulin on board, the one item drawn blue-tinted.
    static func isIob(_ item: DashboardContent.OverviewItem) -> Bool { item.id == "iob" }
}

extension View {
    /// A tile or bar item while Home is being edited: its menu moves it along
    /// its row, to the other places, or hides it; a drop of another item of
    /// the same place puts it here.
    func boardEditing(
        _ item: DashboardContent.OverviewItem, among items: [DashboardContent.OverviewItem], in place: BoardLayout.Place,
        edit: BoardEditing, radius: CGFloat
    ) -> some View {
        let ids = items.map(\.id)
        let at = ids.firstIndex(of: item.id) ?? 0
        return editingOnHome(
            label: item.spoken,
            payload: HomeDrag.board + item.id,
            radius: radius,
            across: true,
            canUp: at > 0,
            canDown: at < ids.count - 1,
            onUp: { edit.moveWithin(item.id, to: at - 1) },
            onDown: { edit.moveWithin(item.id, to: at + 1) },
            onRemove: { edit.remove(item.id) },
            accepts: { payload in HomeDrag.id(payload, of: HomeDrag.board).map { ids.contains($0) && $0 != item.id } ?? false },
            onDrop: { payload in
                if let dropped = HomeDrag.id(payload, of: HomeDrag.board) { edit.moveWithin(dropped, to: at) }
            }
        ) {
            Button("Move left", systemImage: "arrow.left") { edit.moveWithin(item.id, to: at - 1) }
                .disabled(at == 0)
            Button("Move right", systemImage: "arrow.right") { edit.moveWithin(item.id, to: at + 1) }
                .disabled(at >= ids.count - 1)
            ForEach(BoardEditing.otherPlaces(than: place), id: \.self) { other in
                Button("Move to \(other.title.lowercased())") { edit.move(item.id, to: other) }
            }
            Button("Hide from Home", systemImage: "minus.circle", role: .destructive) { edit.remove(item.id) }
        }
    }
}

/// A desktop-board pill: "IOB 0.36 u EST", "BOLUS 3.89 u · 1h ago",
/// "PUMP DATA 34m ago, Late". Near-black with a thin edge; IOB is tinted
/// blue. A tier is said in words with an icon, never by colour alone.
struct BarItem: View {
    let item: DashboardContent.OverviewItem
    var accent: Color = Palette.textPrimary
    var highlighted = false
    /// What a tap does, for VoiceOver.
    var hint = "Shows details"
    /// Room at the start for the remove button while Home is being edited.
    var editing = false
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
            .padding(.leading, editing ? 32 : Spacing.xs + Spacing.tight)
            .padding(.trailing, Spacing.xs + Spacing.tight)
            .frame(maxWidth: .infinity, minHeight: Self.height, maxHeight: .infinity, alignment: .leading)
            .background(highlighted ? Palette.accentSurface : Palette.card, in: shape)
            .overlay(shape.strokeBorder(highlighted ? Palette.accentEdge : Palette.edgeHighlight, lineWidth: 1))
            .contentShape(shape)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(item.spoken)
        .accessibilityHint(hint)
    }

    /// Compact, as on the desktop board, but a 44-pt tap target.
    static let height: CGFloat = 44
}

/// The board's large tiles: the values checked most, big enough to read at
/// arm's length. Up to three to a row, sharing the width equally; more start
/// a new row. At accessibility text sizes each tile takes a row of its own.
/// Tapping a tile opens its card; Site and Sensor switch instead, as in the bars.
struct GlanceTiles: View {
    let items: [DashboardContent.OverviewItem]
    let onOpen: (DashboardContent.CardID) -> Void
    var onToggle: ((String) -> Void)? = nil
    /// Set while Home is being edited.
    var edit: BoardEditing? = nil

    @Environment(\.dynamicTypeSize) private var typeSize

    private var columns: Int {
        max(1, min(items.count, typeSize.isAccessibilitySize ? 1 : 3))
    }

    private var rows: [[DashboardContent.OverviewItem]] {
        stride(from: 0, to: items.count, by: columns).map { Array(items[$0..<min($0 + columns, items.count)]) }
    }

    var body: some View {
        VStack(spacing: BarStack.spacing) {
            ForEach(rows, id: \.first?.id) { row in
                HStack(spacing: BarStack.spacing) {
                    ForEach(row) { item in
                        tile(item)
                    }
                    // A short last row keeps the same tile width as the rows above.
                    ForEach(0..<(columns - row.count), id: \.self) { _ in
                        Color.clear.frame(maxWidth: .infinity)
                    }
                }
                // Tiles in a row share the tallest one's height.
                .fixedSize(horizontal: false, vertical: true)
            }
        }
        .dynamicTypeSize(...DynamicTypeSize.accessibility2)
    }

    @ViewBuilder
    private func tile(_ item: DashboardContent.OverviewItem) -> some View {
        if let edit {
            GlanceTile(item: item, accent: BarStack.accent(item), highlighted: BarStack.isIob(item), editing: true) {}
                .boardEditing(item, among: items, in: .large, edit: edit, radius: Metrics.tileRadius)
        } else if item.togglesOnTap, let onToggle {
            GlanceTile(item: item, accent: BarStack.accent(item), highlighted: BarStack.isIob(item),
                       hint: "Switches between time since the last change and time until the next") { onToggle(item.id) }
                .contentShape(.contextMenuPreview, RoundedRectangle(cornerRadius: Metrics.tileRadius, style: .continuous))
                .contextMenu {
                    Button("Show details", systemImage: "info.circle") { onOpen(item.destination) }
                }
                .accessibilityAction(named: "Show details") { onOpen(item.destination) }
        } else {
            GlanceTile(item: item, accent: BarStack.accent(item), highlighted: BarStack.isIob(item)) { onOpen(item.destination) }
        }
    }
}

/// One large tile: the label, the value in a big numeral, and one line for an
/// estimate mark, a tier word or a short detail. The same tones and words as a
/// bar pill, only larger.
struct GlanceTile: View {
    let item: DashboardContent.OverviewItem
    var accent: Color = Palette.textPrimary
    var highlighted = false
    /// What a tap does, for VoiceOver.
    var hint = "Shows details"
    /// Room before the label for the hide button while Home is being edited.
    var editing = false
    let onTap: () -> Void

    private var shape: RoundedRectangle {
        RoundedRectangle(cornerRadius: Metrics.tileRadius, style: .continuous)
    }

    private var hasStatus: Bool {
        item.badge != nil || item.levelWord != nil || item.detail != nil
    }

    var body: some View {
        Button(action: onTap) {
            VStack(alignment: .leading, spacing: Spacing.xxs) {
                Text(item.label)
                    .font(.caption.weight(.medium))
                    .textCase(.uppercase)
                    .tracking(0.5)
                    .foregroundStyle(Palette.textSecondary)
                    .lineLimit(1)
                    // Shrinks to fit a narrow tile (three to a row on a small phone).
                    .minimumScaleFactor(0.7)
                    .padding(.leading, editing ? 22 : 0)
                HStack(alignment: .firstTextBaseline, spacing: item.unit == "%" ? 1 : Spacing.tight) {
                    Text(item.value)
                        .font(Typography.numeral(.largeTitle, weight: .bold))
                        .foregroundStyle(item.tone.color(normal: accent))
                    if let unit = item.unit {
                        Text(unit)
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(Palette.textSecondary)
                    }
                }
                .lineLimit(1)
                // A long value ("2d 4h ago") shrinks to fit rather than truncating.
                .minimumScaleFactor(0.5)
                if hasStatus {
                    HStack(spacing: Spacing.xxs) {
                        if let badge = item.badge {
                            TagBadge(text: badge)
                        }
                        if let word = item.levelWord {
                            LevelTag(word: word, critical: item.tone == .critical)
                        }
                        if let detail = item.detail {
                            Text(detail)
                                .font(.caption)
                                .foregroundStyle(item.tone == .caution || item.tone == .critical
                                                 ? item.tone.color() : Palette.textSecondary)
                                .lineLimit(1)
                                .truncationMode(.tail)
                        }
                    }
                }
                Spacer(minLength: 0)
            }
            .padding(Spacing.s)
            .frame(maxWidth: .infinity, minHeight: Self.minHeight, maxHeight: .infinity, alignment: .topLeading)
            .background(highlighted ? Palette.accentSurface : Palette.card, in: shape)
            .overlay(shape.strokeBorder(highlighted ? Palette.accentEdge : Palette.edgeHighlight, lineWidth: 1))
            .contentShape(shape)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(item.spoken)
        .accessibilityHint(hint)
    }

    static let minHeight: CGFloat = 88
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
