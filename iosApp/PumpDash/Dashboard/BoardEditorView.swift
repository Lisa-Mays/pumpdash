import SwiftUI

/// Home layout: where each value on the board at the top of Home goes. Large
/// tiles, the top bar or the bottom bar, or left off. Each item's menu moves
/// it between places; the drag handles set the order within a place. A native
/// list in edit mode, as Dashboard cards is, so the handles are always there.
struct BoardEditorView: View {
    @AppStorage(BoardLayout.storageKey) private var stored = ""

    private var layout: BoardLayout { BoardLayout(stored: stored) }

    var body: some View {
        List {
            ForEach(BoardLayout.Place.allCases, id: \.self) { place in
                Section {
                    let items = layout.items(in: place)
                    if items.isEmpty {
                        Text(place == .hidden ? "Everything is on Home" : "Nothing here")
                            .textRole(.caption)
                            .frame(minHeight: 44, alignment: .leading)
                    }
                    ForEach(items, id: \.self) { item in
                        row(item, in: place)
                    }
                    .onMove { from, to in change { $0.move(in: place, fromOffsets: from, toOffset: to) } }
                } header: {
                    ListHeader(text: place.title)
                } footer: {
                    ListFooter(text: Self.footer(place))
                }
                .clinicalRow()
            }

            Section {
                // Borderless with its own target: plain list-row buttons don't respond while the list is editing.
                Button { change { $0 = .standard } } label: {
                    Text("Reset to default")
                        .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.borderless)
                .disabled(layout.isStandard)
            } footer: {
                ListFooter(text: "Tap Site or Sensor on Home to switch between the time since the last change and the time until the next; press and hold either to open its card. Every other item opens its card when tapped.")
            }
            .clinicalRow()
        }
        .clinicalList()
        // Always editing: the handles show without an Edit button.
        .environment(\.editMode, .constant(.active))
        .navigationTitle("Home layout")
        .navigationBarTitleDisplayMode(.inline)
        .tint(Palette.accent)
    }

    private static func footer(_ place: BoardLayout.Place) -> String {
        switch place {
        case .large: return "Shown big at the top of Home, up to three to a row."
        case .top: return "Small items above the glucose reading."
        case .bottom: return "Small items under the chart."
        case .hidden: return "Left off the board. Their detail cards stay on Home unless hidden in Dashboard cards."
        }
    }

    private func row(_ item: BoardLayout.Item, in place: BoardLayout.Place) -> some View {
        HStack(spacing: Spacing.s) {
            Image(systemName: item.symbol)
                .font(.subheadline.weight(.medium))
                .foregroundStyle(place == .hidden ? Palette.textTertiary : Palette.textSecondary)
                .frame(width: 22)
                .accessibilityHidden(true)
            Text(item.title)
                .textRole(.body, color: place == .hidden ? Palette.textSecondary : Palette.textPrimary)
            Spacer(minLength: Spacing.xs)
            // A Menu with a borderless button style, so it responds while the list is editing.
            Menu {
                Picker(item.title, selection: Binding(
                    get: { place },
                    set: { next in change { $0.move(item, to: next) } }
                )) {
                    ForEach(BoardLayout.Place.allCases, id: \.self) { option in
                        Text(option.choice).tag(option)
                    }
                }
                .pickerStyle(.inline)
            } label: {
                HStack(spacing: Spacing.xxs) {
                    Text(place.choice)
                    Image(systemName: "chevron.up.chevron.down")
                        .font(.caption.weight(.semibold))
                }
                .font(.subheadline)
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .menuStyle(.button)
            .buttonStyle(.borderless)
            .fixedSize()
            .accessibilityLabel("\(item.title), \(place.choice)")
            .accessibilityHint("Moves it to another place on Home")
        }
    }

    private func change(_ edit: (inout BoardLayout) -> Void) {
        var next = layout
        edit(&next)
        // No extra animation: the list already animates its own moves.
        stored = next.stored
    }
}
