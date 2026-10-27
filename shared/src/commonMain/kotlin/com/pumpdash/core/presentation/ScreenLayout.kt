package com.pumpdash.core.presentation

import kotlin.math.max
import kotlin.math.min

/**
 * How a screen uses the space it has.
 *
 * - Single: one column, as on a phone held upright.
 * - Columns: two panes side by side. A tablet, an open foldable, a phone on
 *   its side, or a foldable half open like a book (split at the fold).
 * - Tabletop: a foldable half open like a laptop. One pane above the fold,
 *   one below.
 *
 * Sizes are points on iPhone and dp on Android, in the screen's own space.
 * The same rule as ScreenLayout.swift.
 */
data class ScreenLayout(
    val arrangement: Arrangement,
    /** Left pane width, or top pane height in Tabletop. The whole width in Single. */
    val first: Double,
    /** Space between the panes: the fold, or the usual gap. 0 in Single. */
    val gap: Double,
    /** Right pane width, or bottom pane height in Tabletop. 0 in Single. */
    val second: Double,
    /** How tall Home's glucose chart is drawn. */
    val chartHeight: Double,
    /** Tabs along the bottom, or down the side. */
    val navigation: Navigation,
    /** The widest a single column of text or rows should get. */
    val readableWidth: Double,
) {
    enum class Arrangement { Single, Columns, Tabletop }
    enum class Navigation { Bar, Rail }

    val isSplit: Boolean get() = arrangement != Arrangement.Single

    /** A fold the screen should lay out around, in the screen's space. Only pass it while the device is half open. */
    data class Fold(val x: Double, val y: Double, val width: Double, val height: Double) {
        val isHorizontal: Boolean get() = width > height
    }

    data class Input(val width: Double, val height: Double, val fold: Fold? = null)

    companion object {
        /** Narrowest pane worth splitting for. */
        const val MIN_PANE = 280.0
        /** Shortest half worth using in Tabletop. */
        const val MIN_HALF = 180.0
        /** Width at which two columns start, held upright. */
        const val COLUMNS_WIDTH = 600.0
        /** Width at which a phone on its side splits. */
        const val LANDSCAPE_WIDTH = 560.0
        const val GAP = 16.0
        const val READABLE = 640.0
        const val CHART_HEIGHT = 150.0
        const val CHART_MAX = 280.0
        /** Room under the chart in Tabletop for its window pills and time axis. */
        const val TABLETOP_CHART_CHROME = 96.0

        fun of(input: Input): ScreenLayout {
            val w = max(input.width, 0.0)
            val h = max(input.height, 0.0)
            val nav = if (w >= COLUMNS_WIDTH || (w > h && w >= LANDSCAPE_WIDTH)) Navigation.Rail else Navigation.Bar
            val readable = min(w, READABLE)

            input.fold?.let { f ->
                if (f.isHorizontal) {
                    val top = f.y
                    val bottom = h - f.y - f.height
                    if (top >= MIN_HALF && bottom >= MIN_HALF) {
                        val chart = (bottom - TABLETOP_CHART_CHROME).coerceIn(110.0, 320.0)
                        return ScreenLayout(Arrangement.Tabletop, top, f.height, bottom, chart, nav, readable)
                    }
                } else {
                    val left = f.x
                    val right = w - f.x - f.width
                    if (left >= MIN_PANE && right >= MIN_PANE) {
                        return ScreenLayout(Arrangement.Columns, left, f.width, right, columnsChart(h), nav, readable)
                    }
                }
            }

            val wide = w >= COLUMNS_WIDTH || (w > h && w >= LANDSCAPE_WIDTH)
            if (wide && (w - GAP) / 2 >= MIN_PANE) {
                val pane = (w - GAP) / 2
                return ScreenLayout(Arrangement.Columns, pane, GAP, pane, columnsChart(h), nav, readable)
            }
            return ScreenLayout(Arrangement.Single, w, 0.0, 0.0, CHART_HEIGHT, nav, readable)
        }

        private fun columnsChart(height: Double): Double = (height * 0.35).coerceIn(CHART_HEIGHT, CHART_MAX)
    }
}
