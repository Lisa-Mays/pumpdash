import Foundation

/// Lays out the chart's event symbols in one row, as on the desktop board.
/// A symbol sits at its own time wherever it has room. Symbols that would
/// touch are fanned out side by side, centred on their mean time, so a
/// cluster stays where it happened and every symbol in it stays visible.
/// The row is never split into extra rows, and no label is drawn: every
/// event, with its amount and exact time, is in the Events card and History.
///
/// Plain Swift in points, so it can be checked without a device.
enum EventLaneLayout {

    /// - Parameters:
    ///   - x: each symbol's own centre on the plot, in points, in any order.
    ///     Equal values keep their input order (the shared module's fan order).
    ///   - plotWidth: the plot's width; every symbol is kept inside it.
    ///   - glyphWidth: the width a symbol needs.
    ///   - gap: the clear space kept between neighbours.
    /// - Returns: each symbol's drawn centre, in input order. Only when the
    ///   whole row cannot hold every symbol side by side do they overlap,
    ///   evenly, across the full width.
    static func spread(x: [Double], plotWidth: Double, glyphWidth: Double, gap: Double) -> [Double] {
        guard !x.isEmpty else { return [] }
        let width = max(1, plotWidth)
        let count = Double(x.count)
        // Centre-to-centre distance between neighbours; squeezed only when the row is full.
        let pitch = min(glyphWidth + gap, width / count)
        // Where a symbol's centre may go: its whole width stays on the plot.
        let lo = min(glyphWidth / 2, width / 2)
        let hi = max(width - glyphWidth / 2, lo)

        let order = x.indices.sorted { x[$0] != x[$1] ? x[$0] < x[$1] : $0 < $1 }

        /// A run of neighbouring symbols drawn side by side around their mean time.
        struct Cluster {
            var size: Int
            var sum: Double
            var span: Double { Double(size - 1) }
        }

        /// The cluster's centre, moved inward just enough to keep it on the plot.
        func centre(_ c: Cluster) -> Double {
            let half = c.span * pitch / 2
            let low = lo + half
            let high = hi - half
            if low > high { return (lo + hi) / 2 }
            return min(max(c.sum / Double(c.size), low), high)
        }

        var clusters: [Cluster] = []
        for i in order {
            clusters.append(Cluster(size: 1, sum: x[i]))
            // Merge backwards while the newest cluster's first symbol would sit
            // closer than one pitch to the previous cluster's last symbol.
            while clusters.count >= 2 {
                let last = clusters[clusters.count - 1]
                let prev = clusters[clusters.count - 2]
                let lastStart = centre(last) - last.span * pitch / 2
                let prevEnd = centre(prev) + prev.span * pitch / 2
                guard lastStart - prevEnd < pitch - 1e-9 else { break }
                clusters.removeLast(2)
                clusters.append(Cluster(size: prev.size + last.size, sum: prev.sum + last.sum))
            }
        }

        var out = [Double](repeating: 0, count: x.count)
        var k = 0
        for c in clusters {
            let first = centre(c) - c.span * pitch / 2
            for j in 0..<c.size {
                out[order[k]] = first + Double(j) * pitch
                k += 1
            }
        }
        return out
    }
}
