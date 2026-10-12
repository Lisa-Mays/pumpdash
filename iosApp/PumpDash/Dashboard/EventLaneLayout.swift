import Foundation

/// Lays out the chart's event markers so no two overlap. Each marker stays at
/// its own time (its x never moves); markers that would touch go to another
/// row of the event lane instead. A marker's label is drawn beside its symbol
/// only where it fits without covering another marker; otherwise the symbol
/// is shown alone (every event, with its amounts, is listed in History).
///
/// Plain Swift in points, so it can be checked without a device.
enum EventLaneLayout {

    struct Placement: Equatable {
        /// 0 is the top row.
        let row: Int
        let showsLabel: Bool
    }

    /// - Parameters:
    ///   - x: each marker's centre on the plot, in points, in any order.
    ///   - labelWidths: each marker's label width in points (0 for none).
    ///   - plotWidth: the plot's width; a label never runs past it.
    ///   - glyphWidth: the width a symbol needs.
    ///   - gap: the clear space kept between neighbours in a row.
    ///   - maxRows: rows available; with every row full the marker goes to the
    ///     row that frees up first, the only case where two can touch.
    static func place(
        x: [Double], labelWidths: [Double], plotWidth: Double,
        glyphWidth: Double, gap: Double, maxRows: Int
    ) -> [Placement] {
        precondition(x.count == labelWidths.count)
        let rows = max(1, maxRows)
        var rowEnd = [Double](repeating: -.infinity, count: rows)
        var out = [Placement?](repeating: nil, count: x.count)
        // Oldest first, so rows fill from the left.
        for i in x.indices.sorted(by: { x[$0] < x[$1] }) {
            let start = x[i] - glyphWidth / 2
            let glyphEnd = x[i] + glyphWidth / 2
            let labelled = labelWidths[i] > 0 ? glyphEnd + 2 + labelWidths[i] : glyphEnd
            let labelFits = labelWidths[i] > 0 && labelled <= plotWidth
            func freeRow() -> Int? { rowEnd.indices.first { rowEnd[$0] + gap <= start } }
            if labelFits, let r = freeRow() {
                out[i] = Placement(row: r, showsLabel: true)
                rowEnd[r] = labelled
            } else if let r = freeRow() {
                out[i] = Placement(row: r, showsLabel: false)
                rowEnd[r] = glyphEnd
            } else {
                let r = rowEnd.indices.min { rowEnd[$0] < rowEnd[$1] }!
                out[i] = Placement(row: r, showsLabel: false)
                rowEnd[r] = max(rowEnd[r], glyphEnd)
            }
        }
        return out.map { $0! }
    }

    /// Rows actually used, at least one.
    static func rowCount(_ placements: [Placement]) -> Int {
        (placements.map(\.row).max() ?? 0) + 1
    }
}
