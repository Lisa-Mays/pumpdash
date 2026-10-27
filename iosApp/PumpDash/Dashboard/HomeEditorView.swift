import SwiftUI

/// Settings > Home: everything Edit Home arranges, as lists. The board's
/// places first (large tiles, the top bar, the bottom bar, hidden), where each
/// item's menu moves it between places and the handles set the order within
/// one; then the detail cards, their order and which are on Home. A native
/// list in edit mode, so the handles are always there and the list scrolls by
/// itself while a row is dragged.
struct HomeEditorView: View {
    @EnvironmentObject private var model: AppModel
    @AppStorage(BoardLayout.storageKey) private var boardStored = ""
    @AppStorage(CardLayout.storageKey) private var cardsStored = ""
    @State private var confirmReset = false

    private var board: BoardLayout { BoardLayout(stored: boardStored) }
    private var cards: CardLayout { CardLayout(stored: cardsStored) }

    private var pumpConnected: Bool {
        model.tandemSignedIn || model.display?.pumpConfigured == true
    }

    var body: some View {
        List {
            ForEach(BoardLayout.Place.allCases, id: \.self) { place in
                Section {
                    let items = board.items(in: place)
                    if items.isEmpty {
                        Text(place == .hidden ? "Everything is on Home" : "Nothing here")
                            .textRole(.caption)
                            .frame(minHeight: 44, alignment: .leading)
                    }
                    ForEach(items, id: \.self) { item in
                        boardRow(item, in: place)
                    }
                    .onMove { from, to in changeBoard { $0.move(in: place, fromOffsets: from, toOffset: to) } }
                } header: {
                    ListHeader(text: place.title)
                } footer: {
                    ListFooter(text: Self.footer(place))
                }
                .clinicalRow()
            }

            Section {
                ForEach(cards.order, id: \.self) { id in
                    cardRow(id)
                }
                .onMove { from, to in changeCards { $0.move(fromOffsets: from, toOffset: to) } }
            } header: {
                ListHeader(text: "Detail cards")
            } footer: {
                ListFooter(text: "Drag the handles to change the order; a hidden card still opens from its board item.")
            }
            .clinicalRow()

            Section {
                // Borderless with its own target: plain list-row buttons don't respond while the list is editing.
                Button { confirmReset = true } label: {
                    Text("Reset to default")
                        .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.borderless)
                .disabled(board.isStandard && cards.isStandard)
            }
            .clinicalRow()
        }
        .clinicalList()
        // Always editing: the handles show without an Edit button.
        .environment(\.editMode, .constant(.active))
        .resetHomeDialog(isPresented: $confirmReset) {
            boardStored = BoardLayout.standard.stored
            cardsStored = CardLayout.standard.stored
        }
        .navigationTitle("Home")
        .navigationBarTitleDisplayMode(.inline)
        .tint(Palette.accent)
    }

    static func footer(_ place: BoardLayout.Place) -> String {
        switch place {
        case .large: return "Shown big at the top of Home, up to three to a row."
        case .top: return "Small items above the glucose reading."
        case .bottom: return "Small items under the chart."
        case .hidden: return "Left off the board; their cards are set in Detail cards below."
        }
    }

    private func boardRow(_ item: BoardLayout.Item, in place: BoardLayout.Place) -> some View {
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
                    set: { next in changeBoard { $0.move(item, to: next) } }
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

    private func cardRow(_ id: DashboardContent.CardID) -> some View {
        Toggle(isOn: Binding(
            get: { !cards.isHidden(id) },
            set: { show in changeCards { $0.setHidden(id, !show) } }
        )) {
            HStack(spacing: Spacing.s) {
                Image(systemName: id.symbol)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(cards.isHidden(id) ? Palette.textTertiary : Palette.textSecondary)
                    .frame(width: 22)
                VStack(alignment: .leading, spacing: Spacing.tight) {
                    Text(id.title)
                        .textRole(.body, color: cards.isHidden(id) ? Palette.textSecondary : Palette.textPrimary)
                    if cards.isHidden(id) {
                        Text("Hidden from Home").textRole(.caption)
                    } else if id.needsPump && !pumpConnected {
                        Text("Appears once your pump is connected").textRole(.caption)
                    }
                }
            }
        }
        .tint(Palette.accent)
    }

    // No extra animation: the list already animates its own moves.
    private func changeBoard(_ edit: (inout BoardLayout) -> Void) {
        var next = board
        edit(&next)
        boardStored = next.stored
    }

    private func changeCards(_ edit: (inout CardLayout) -> Void) {
        var next = cards
        edit(&next)
        cardsStored = next.stored
    }
}

extension View {
    /// Asks before putting every tile, bar item and card back where they started.
    func resetHomeDialog(isPresented: Binding<Bool>, onReset: @escaping () -> Void) -> some View {
        confirmationDialog("Reset Home?", isPresented: isPresented, titleVisibility: .visible) {
            Button("Reset to default", role: .destructive, action: onReset)
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Every tile, bar item and card goes back to where it started.")
        }
    }
}
