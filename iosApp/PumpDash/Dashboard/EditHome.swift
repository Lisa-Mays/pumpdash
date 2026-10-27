import SwiftUI

/*
 * Edit Home: the pieces every section of Home shares while it is being
 * arranged in place. A remove button on each item, an Add button at the end
 * of each section, and the drag and drop that reorders a section: the
 * system's lift after a hold, with the item dropped onto the one whose place
 * it should take.
 */

/// The dragged item's name on the pasteboard: which kind it is, then its id.
enum HomeDrag {
    static let card = "pumpdash-card:"
    static let board = "pumpdash-board:"

    static func id(_ payload: String, of kind: String) -> String? {
        payload.hasPrefix(kind) ? String(payload.dropFirst(kind.count)) : nil
    }
}

/// Lets an item be dragged, and takes a drop of another item of its section
/// as "put that one here". The item is outlined while one is held over it.
struct Reorderable: ViewModifier {
    let payload: String
    let radius: CGFloat
    /// Whether a dropped payload belongs to this section.
    let accepts: (String) -> Bool
    let onDrop: (String) -> Void

    @State private var targeted = false

    func body(content: Content) -> some View {
        content
            .draggable(payload)
            .dropDestination(for: String.self) { items, _ in
                guard let first = items.first, accepts(first) else { return false }
                onDrop(first)
                return true
            } isTargeted: { targeted = $0 }
            .overlay {
                RoundedRectangle(cornerRadius: radius, style: .continuous)
                    .strokeBorder(Palette.accent, lineWidth: targeted ? 2 : 0)
                    .allowsHitTesting(false)
            }
    }
}

/// The small remove button in a corner of an item while Home is being edited.
struct RemoveButton: View {
    let label: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            ZStack {
                Circle().fill(Palette.page)
                Circle().strokeBorder(Palette.edgeHighlight, lineWidth: 1)
                Image(systemName: "minus")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(Palette.textPrimary)
            }
            .frame(width: 22, height: 22)
            .frame(width: 32, height: 32)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Hide \(label) from Home")
    }
}

/// One thing Add can put on Home: its saved name and its title.
struct AddChoice: Identifiable {
    let id: String
    let title: String
}

/// "Add" at the end of a section while Home is being edited: a menu of what
/// is not on Home. Nothing to add says so.
struct AddButton: View {
    let what: String
    let choices: [AddChoice]
    let onAdd: (String) -> Void

    var body: some View {
        Menu {
            if choices.isEmpty {
                Text("Everything is on Home")
            }
            ForEach(choices) { choice in
                Button(choice.title) { onAdd(choice.id) }
            }
        } label: {
            Label("Add", systemImage: "plus")
                .font(.callout.weight(.semibold))
                .padding(.horizontal, Spacing.s)
                .frame(minHeight: 44)
                .overlay(RoundedRectangle(cornerRadius: Metrics.pillRadius, style: .continuous).strokeBorder(Palette.accentEdge, lineWidth: 1))
                .contentShape(Rectangle())
        }
        .tint(Palette.accent)
        .accessibilityLabel("Add \(what)")
    }
}

/// A section's name and its Add button while editing, so an empty section can still be filled.
struct AddRow: View {
    let title: String
    let choices: [AddChoice]
    let onAdd: (String) -> Void

    var body: some View {
        HStack {
            Text(title).textRole(.label)
            Spacer()
            AddButton(what: "to \(title)", choices: choices, onAdd: onAdd)
        }
        .padding(.bottom, Spacing.xs)
    }
}

/// Edit Home's hold on the board: the items of each place by their ids, so a
/// drag, a remove or a move can change the saved layout. The content's lists
/// follow the layout's places item for item, so the two zip together.
struct BoardEditing {
    let layout: BoardLayout
    let change: (BoardLayout) -> Void
    private let itemOf: [String: BoardLayout.Item]

    init(content: DashboardContent, layout: BoardLayout, change: @escaping (BoardLayout) -> Void) {
        self.layout = layout
        self.change = change
        var map: [String: BoardLayout.Item] = [:]
        for (item, shown) in zip(layout.items(in: .large), content.largeTiles) { map[shown.id] = item }
        for (item, shown) in zip(layout.items(in: .top), content.topBar) { map[shown.id] = item }
        for (item, shown) in zip(layout.items(in: .bottom), content.bottomBar) { map[shown.id] = item }
        itemOf = map
    }

    /// What Add offers: every item not on Home.
    var addable: [AddChoice] { layout.addable.map { AddChoice(id: $0.rawValue, title: $0.title) } }

    func add(_ raw: String, to place: BoardLayout.Place) {
        guard let item = BoardLayout.Item(rawValue: raw) else { return }
        edit { $0.move(item, to: place) }
    }

    func remove(_ id: String) {
        guard let item = itemOf[id] else { return }
        edit { $0.move(item, to: .hidden) }
    }

    func move(_ id: String, to place: BoardLayout.Place) {
        guard let item = itemOf[id] else { return }
        edit { $0.move(item, to: place) }
    }

    /// Puts the item with [id] at [index] in its own place.
    func moveWithin(_ id: String, to index: Int) {
        guard let item = itemOf[id] else { return }
        edit { $0.moveWithin(item, to: index) }
    }

    func title(_ id: String) -> String { itemOf[id]?.title ?? id }

    static func otherPlaces(than place: BoardLayout.Place) -> [BoardLayout.Place] {
        BoardLayout.Place.allCases.filter { $0 != place && $0 != .hidden }
    }

    private func edit(_ body: (inout BoardLayout) -> Void) {
        var next = layout
        body(&next)
        change(next)
    }
}

extension View {
    /// A tile, bar item or card while Home is being edited: a tap opens its
    /// menu ([menu]), the corner button hides it, a hold lifts it, and a
    /// drop of another item of its section puts that item here. The item's
    /// own taps are off, so nothing opens or switches. Cards move up and
    /// down; tiles and bar items, which run across, move left and right.
    func editingOnHome<M: View>(
        label: String,
        payload: String,
        radius: CGFloat,
        across: Bool = false,
        canUp: Bool,
        canDown: Bool,
        onUp: @escaping () -> Void,
        onDown: @escaping () -> Void,
        onRemove: @escaping () -> Void,
        accepts: @escaping (String) -> Bool,
        onDrop: @escaping (String) -> Void,
        @ViewBuilder menu: @escaping () -> M
    ) -> some View {
        Menu {
            menu()
        } label: {
            self.allowsHitTesting(false)
        }
        .menuStyle(.button)
        .buttonStyle(.plain)
        .overlay(alignment: .topLeading) {
            RemoveButton(label: label, action: onRemove)
                .padding(2)
        }
        .modifier(Reorderable(payload: payload, radius: radius, accepts: accepts, onDrop: onDrop))
        .accessibilityLabel("\(label), editing")
        .accessibilityAction(named: across ? "Move left" : "Move up") { if canUp { onUp() } }
        .accessibilityAction(named: across ? "Move right" : "Move down") { if canDown { onDown() } }
        .accessibilityAction(named: "Hide from Home", onRemove)
    }
}
