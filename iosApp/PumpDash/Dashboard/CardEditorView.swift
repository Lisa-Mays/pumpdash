import SwiftUI

/// Dashboard cards: the order of the detail cards on Home and which are shown.
/// A native list in edit mode, so the drag handles are always there and the
/// list scrolls by itself while a card is dragged. The overview above the
/// cards is fixed and never listed here.
struct CardEditorView: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @AppStorage(CardLayout.storageKey) private var stored = ""

    /// Presented as a sheet from Home (shows Done); pushed from Settings it uses the back button.
    var showsDone = false

    private var layout: CardLayout { CardLayout(stored: stored) }

    private var pumpConnected: Bool {
        model.tandemSignedIn || model.display?.pumpConfigured == true
    }

    private var reachable: Set<DashboardContent.CardID> {
        DashboardContent.reachable(showsPump: pumpConnected)
    }

    var body: some View {
        List {
            Section {
                ForEach(layout.order, id: \.self) { id in
                    row(id)
                }
                .onMove { from, to in change { $0.move(fromOffsets: from, toOffset: to) } }
            } header: {
                ListHeader(text: "Detail cards")
            } footer: {
                ListFooter(text: "Drag the handles to change the order. A hidden card leaves Home, but its value stays in the overview, and tapping it there still opens the card.")
            }
            .clinicalRow()

            Section {
                // Borderless with its own target: plain list-row buttons don't respond while the list is editing.
                Button { change { $0 = .standard } } label: {
                    Text("Reset to default")
                        .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.borderless)
                .disabled(layout.isStandard)
            }
            .clinicalRow()
        }
        .clinicalList()
        // Always editing: the handles show without an Edit button.
        .environment(\.editMode, .constant(.active))
        .navigationTitle("Dashboard cards")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if showsDone {
                ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } }
            }
        }
        .tint(Palette.accent)
    }

    private func row(_ id: DashboardContent.CardID) -> some View {
        Toggle(isOn: Binding(
            get: { !layout.isHidden(id) },
            set: { show in change { $0.setHidden(id, !show) } }
        )) {
            HStack(spacing: Spacing.s) {
                Image(systemName: id.symbol)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(layout.isHidden(id) ? Palette.textTertiary : Palette.textSecondary)
                    .frame(width: 22)
                VStack(alignment: .leading, spacing: Spacing.tight) {
                    Text(id.title)
                        .textRole(.body, color: layout.isHidden(id) ? Palette.textSecondary : Palette.textPrimary)
                    if layout.isHidden(id) {
                        // Without a pump, nothing in the overview opens this card, so it stays.
                        Text(reachable.contains(id) || (id.needsPump && !pumpConnected)
                             ? "Hidden from Home" : "Stays on Home until your pump is connected")
                            .textRole(.caption)
                    } else if id.needsPump && !pumpConnected {
                        Text("Appears once your pump is connected").textRole(.caption)
                    }
                }
            }
        }
        .tint(Palette.accent)
    }

    private func change(_ edit: (inout CardLayout) -> Void) {
        var next = layout
        edit(&next)
        // No extra animation: the list already animates its own moves.
        stored = next.stored
    }
}
