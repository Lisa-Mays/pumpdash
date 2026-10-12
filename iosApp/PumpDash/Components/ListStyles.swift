import SwiftUI

extension View {
    /// An inset-grouped list or form on the page colour, with the shared
    /// navigation bar treatment. Rows add `clinicalRow()`.
    func clinicalList() -> some View {
        listStyle(.insetGrouped)
            .scrollContentBackground(.hidden)
            .background(Palette.page)
            .modifier(CompactBarEdge())
    }

    /// A list row on the primary surface with the shared separator colour.
    func clinicalRow() -> some View {
        listRowBackground(Palette.card)
            .listRowSeparatorTint(Palette.gridLine)
    }
}

/// A list section heading in the label role.
struct ListHeader: View {
    let text: String

    var body: some View {
        Text(text)
            .textRole(.label)
            .accessibilityAddTraits(.isHeader)
    }
}

/// A list section footer in the caption role.
struct ListFooter: View {
    let text: String

    var body: some View {
        Text(text)
            .textRole(.caption)
            .fixedSize(horizontal: false, vertical: true)
    }
}
