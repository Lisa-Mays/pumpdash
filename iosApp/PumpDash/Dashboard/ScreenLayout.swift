import Foundation

/// How a screen uses the space it has.
///
/// - single: one column, as on a phone held upright.
/// - columns: two panes side by side. A tablet, an open foldable, a phone on
///   its side, or a foldable half open like a book (split at the fold).
/// - tabletop: a foldable half open like a laptop. One pane above the fold,
///   one below.
///
/// Sizes are points, in the screen's own space. The same rule as
/// ScreenLayout.kt in the shared module.
struct ScreenLayout: Equatable {
    enum Arrangement: Equatable { case single, columns, tabletop }
    enum Navigation: Equatable { case bar, rail }

    let arrangement: Arrangement
    /// Left pane width, or top pane height in tabletop. The whole width in single.
    let first: Double
    /// Space between the panes: the fold, or the usual gap. 0 in single.
    let gap: Double
    /// Right pane width, or bottom pane height in tabletop. 0 in single.
    let second: Double
    /// How tall Home's glucose chart is drawn.
    let chartHeight: Double
    /// Tabs along the bottom, or down the side.
    let navigation: Navigation
    /// The widest a single column of text or rows should get.
    let readableWidth: Double

    var isSplit: Bool { arrangement != .single }

    /// A fold the screen should lay out around. Only pass it while the device is half open.
    struct Fold: Equatable {
        let x: Double, y: Double, width: Double, height: Double
        var isHorizontal: Bool { width > height }

        init(x: Double, y: Double, width: Double, height: Double) {
            self.x = x; self.y = y; self.width = width; self.height = height
        }

        init(_ rect: CGRect) {
            self.init(x: rect.minX, y: rect.minY, width: rect.width, height: rect.height)
        }
    }

    static let minPane = 280.0
    static let minHalf = 180.0
    static let columnsWidth = 600.0
    static let landscapeWidth = 560.0
    static let gapWidth = 16.0
    static let readable = 640.0
    static let chartDefault = 150.0
    static let chartMax = 280.0
    static let tabletopChartChrome = 96.0

    init(width: Double, height: Double, fold: Fold? = nil) {
        let w = max(width, 0)
        let h = max(height, 0)
        let wide = w >= Self.columnsWidth || (w > h && w >= Self.landscapeWidth)
        let nav: Navigation = wide ? .rail : .bar
        let readable = min(w, Self.readable)

        if let f = fold {
            if f.isHorizontal {
                let top = f.y
                let bottom = h - f.y - f.height
                if top >= Self.minHalf && bottom >= Self.minHalf {
                    let chart = min(max(bottom - Self.tabletopChartChrome, 110), 320)
                    self.init(.tabletop, top, f.height, bottom, chart, nav, readable)
                    return
                }
            } else {
                let left = f.x
                let right = w - f.x - f.width
                if left >= Self.minPane && right >= Self.minPane {
                    self.init(.columns, left, f.width, right, Self.columnsChart(h), nav, readable)
                    return
                }
            }
        }

        if wide && (w - Self.gapWidth) / 2 >= Self.minPane {
            let pane = (w - Self.gapWidth) / 2
            self.init(.columns, pane, Self.gapWidth, pane, Self.columnsChart(h), nav, readable)
            return
        }
        self.init(.single, w, 0, 0, Self.chartDefault, nav, readable)
    }

    init(size: CGSize, fold: CGRect? = nil) {
        self.init(width: size.width, height: size.height, fold: fold.map { Fold($0) })
    }

    private init(_ arrangement: Arrangement, _ first: Double, _ gap: Double, _ second: Double,
                 _ chartHeight: Double, _ navigation: Navigation, _ readableWidth: Double) {
        self.arrangement = arrangement
        self.first = first
        self.gap = gap
        self.second = second
        self.chartHeight = chartHeight
        self.navigation = navigation
        self.readableWidth = readableWidth
    }

    private static func columnsChart(_ height: Double) -> Double {
        min(max(height * 0.35, chartDefault), chartMax)
    }
}
