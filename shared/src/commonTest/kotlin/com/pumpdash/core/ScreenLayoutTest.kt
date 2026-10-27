package com.pumpdash.core

import com.pumpdash.core.presentation.ScreenLayout
import com.pumpdash.core.presentation.ScreenLayout.Arrangement
import com.pumpdash.core.presentation.ScreenLayout.Fold
import com.pumpdash.core.presentation.ScreenLayout.Input
import com.pumpdash.core.presentation.ScreenLayout.Navigation
import kotlin.test.Test
import kotlin.test.assertEquals

class ScreenLayoutTest {

    private fun layout(w: Double, h: Double, fold: Fold? = null) = ScreenLayout.of(Input(w, h, fold))

    @Test
    fun phoneUprightIsOneColumnWithTabsAlongTheBottom() {
        val l = layout(402.0, 874.0)
        assertEquals(Arrangement.Single, l.arrangement)
        assertEquals(Navigation.Bar, l.navigation)
        assertEquals(402.0, l.first)
        assertEquals(150.0, l.chartHeight)
        assertEquals(402.0, l.readableWidth)
    }

    @Test
    fun phoneOnItsSideSplitsWithTabsDownTheSide() {
        val l = layout(874.0, 402.0)
        assertEquals(Arrangement.Columns, l.arrangement)
        assertEquals(Navigation.Rail, l.navigation)
        assertEquals(429.0, l.first)
        assertEquals(16.0, l.gap)
        assertEquals(429.0, l.second)
        assertEquals(150.0, l.chartHeight)
    }

    @Test
    fun smallPhoneOnItsSideStillSplits() {
        val l = layout(667.0, 375.0)
        assertEquals(Arrangement.Columns, l.arrangement)
        assertEquals(325.5, l.first)
    }

    @Test
    fun duoOuterScreenActsLikeAPhone() {
        assertEquals(Arrangement.Single, layout(466.0, 678.0).arrangement)
        assertEquals(Navigation.Bar, layout(466.0, 678.0).navigation)
        assertEquals(Arrangement.Columns, layout(678.0, 466.0).arrangement)
    }

    @Test
    fun openFoldableSplitsAndGetsATallerChart() {
        val l = layout(626.0, 890.0)
        assertEquals(Arrangement.Columns, l.arrangement)
        assertEquals(305.0, l.first)
        assertEquals(Navigation.Rail, l.navigation)
        assertEquals(280.0, l.chartHeight)
    }

    @Test
    fun halfOpenLikeABookSplitsAtTheFold() {
        val l = layout(626.0, 890.0, Fold(x = 300.0, y = 0.0, width = 26.0, height = 890.0))
        assertEquals(Arrangement.Columns, l.arrangement)
        assertEquals(300.0, l.first)
        assertEquals(26.0, l.gap)
        assertEquals(300.0, l.second)
    }

    @Test
    fun halfOpenLikeALaptopPutsOnePaneAboveTheFold() {
        val l = layout(890.0, 626.0, Fold(x = 0.0, y = 300.0, width = 890.0, height = 26.0))
        assertEquals(Arrangement.Tabletop, l.arrangement)
        assertEquals(300.0, l.first)
        assertEquals(26.0, l.gap)
        assertEquals(300.0, l.second)
        assertEquals(204.0, l.chartHeight)
    }

    @Test
    fun aFoldThatLeavesAHalfTooSmallIsIgnored() {
        val tabletop = layout(890.0, 400.0, Fold(x = 0.0, y = 100.0, width = 890.0, height = 20.0))
        assertEquals(Arrangement.Columns, tabletop.arrangement)
        assertEquals(437.0, tabletop.first)
        val book = layout(700.0, 900.0, Fold(x = 200.0, y = 0.0, width = 20.0, height = 900.0))
        assertEquals(Arrangement.Columns, book.arrangement)
        assertEquals(342.0, book.first)
    }

    @Test
    fun narrowSplitViewIsOneColumn() {
        val l = layout(320.0, 890.0)
        assertEquals(Arrangement.Single, l.arrangement)
        assertEquals(Navigation.Bar, l.navigation)
    }

    @Test
    fun textNeverRunsWiderThanReadable() {
        assertEquals(640.0, layout(1024.0, 1366.0).readableWidth)
        assertEquals(280.0, layout(1024.0, 1366.0).chartHeight)
    }

    @Test
    fun zeroSizeIsSafe() {
        val l = layout(0.0, 0.0)
        assertEquals(Arrangement.Single, l.arrangement)
        assertEquals(0.0, l.readableWidth)
    }
}
