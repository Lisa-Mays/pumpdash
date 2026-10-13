package com.pumpdash.core

import com.pumpdash.core.dashboard.DashboardEngine
import com.pumpdash.core.dashboard.DisplayModelBuilder
import com.pumpdash.core.math.ChartData
import com.pumpdash.core.model.ConnectionStatus
import com.pumpdash.core.provider.CgmState
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** M1: every reading is drawn inside the glucose lane, and a raised top can be read. */
class ChartRangeTest {

    private val zone = TimeZone.UTC

    @Test
    fun readingsInsideTheUsualRangeKeepIt() {
        assertEquals(ChartData.YRange(40.0, 300.0, 0.0), ChartData.glucoseYRange(listOf(55, 120, 250, 280)))
    }

    @Test
    fun noReadingsKeepTheUsualRange() {
        assertEquals(ChartData.YRange(40.0, 300.0, 0.0), ChartData.glucoseYRange(emptyList()))
    }

    @Test
    fun aReadingUnder40LowersTheFloorBelowIt() {
        val r = ChartData.glucoseYRange(listOf(38, 60, 110))
        assertEquals(20.0, r.floor)
        assertTrue(38 - r.floor >= ChartData.Y_LOW_ROOM)
    }

    @Test
    fun aReadingJustAbove40StillGetsRoomUnderIt() {
        // 45 would sit 5 mg/dL off a 40 floor; the floor drops to the next whole 10.
        assertEquals(30.0, ChartData.glucoseYRange(listOf(45, 90)).floor)
        assertEquals(40.0, ChartData.glucoseYRange(listOf(50, 90)).floor)
    }

    @Test
    fun theLowestAcceptedReadingStaysAboveTheFloor() {
        // Providers accept readings down to 20 mg/dL.
        val r = ChartData.glucoseYRange(listOf(20))
        assertEquals(10.0, r.floor)
    }

    @Test
    fun aHighReadingRaisesTheTopAndLabelsIt() {
        val r = ChartData.glucoseYRange(listOf(120, 400))
        assertEquals(420.0, r.top)
        assertEquals(400.0, r.topTick)
    }

    @Test
    fun aTopRaisedLessThanOneStepAddsNoSecondLabel() {
        // 310 + 20 = 330: the nearest whole 50 under it is 300, which is already labelled.
        val r = ChartData.glucoseYRange(listOf(310))
        assertEquals(330.0, r.top)
        assertEquals(0.0, r.topTick)
        assertEquals(350.0, ChartData.glucoseYRange(listOf(340)).topTick)
    }

    @Test
    fun theHighestAcceptedReadingIsLabelledToo() {
        // Providers accept readings up to 500 mg/dL.
        val r = ChartData.glucoseYRange(listOf(500))
        assertEquals(520.0, r.top)
        assertEquals(500.0, r.topTick)
    }

    @Test
    fun mmolRangeMatchesTheUsualAxis() {
        assertEquals(ChartData.YRange(2.2, 16.7, 0.0), DisplayModelBuilder.mmolYRange(ChartData.YRange(40.0, 300.0, 0.0)))
    }

    @Test
    fun mmolRangeWidensWithTheMgDlOneAndLabelsAWholeEvenNumber() {
        val r = DisplayModelBuilder.mmolYRange(ChartData.glucoseYRange(listOf(38, 400)))
        assertEquals(1.1, r.floor)
        assertEquals(23.4, r.top)
        assertEquals(22.0, r.topTick)
    }

    @Test
    fun theDisplayModelKeepsEveryPlottedReadingInsideItsRangeInBothUnits() {
        val engine = DashboardEngine()
        val feed = readings(120, 90, 62, 41, 38, 52, 140, 260, 360, 410, base = T0 - 50.minutes)
        val now = feed.last().timestamp + 1.minutes
        val snap = engine.build(CgmState(feed.last(), feed, ConnectionStatus.Connected), null, now, true, false)
        val d = DisplayModelBuilder.build(snap, engine.lastTrend, now, zone, 3, false)

        assertEquals(feed.size, d.chartPoints.size)
        assertTrue(d.chartFloor < 38.0, "floor ${d.chartFloor}")
        assertTrue(d.chartTop > 410.0, "top ${d.chartTop}")
        assertEquals(400.0, d.chartTopTick)
        for (p in d.chartPoints) {
            assertTrue(p.value > d.chartFloor && p.value < d.chartTop, "${p.value} outside ${d.chartFloor}..${d.chartTop}")
            assertTrue(p.valueMmol > d.chartFloorMmol && p.valueMmol < d.chartTopMmol,
                "${p.valueMmol} outside ${d.chartFloorMmol}..${d.chartTopMmol}")
        }
        assertTrue(d.chartTopTickMmol > 16.7 && d.chartTopTickMmol < d.chartTopMmol)
    }

    @Test
    fun anOrdinaryDayLeavesTheChartAsItWas() {
        val engine = DashboardEngine()
        val feed = readings(110, 115, 121, 130, 142, base = T0 - 20.minutes)
        val now = feed.last().timestamp + 1.minutes
        val snap = engine.build(CgmState(feed.last(), feed, ConnectionStatus.Connected), null, now, true, false)
        val d = DisplayModelBuilder.build(snap, engine.lastTrend, now, zone, 3, false)
        assertEquals(40.0, d.chartFloor)
        assertEquals(300.0, d.chartTop)
        assertEquals(0.0, d.chartTopTick)
        assertEquals(2.2, d.chartFloorMmol)
        assertEquals(16.7, d.chartTopMmol)
        assertEquals(0.0, d.chartTopTickMmol)
    }
}
