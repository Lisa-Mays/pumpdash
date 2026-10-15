package com.pumpdash.core

import com.pumpdash.core.dashboard.Freshness
import com.pumpdash.core.demo.DemoScenario
import com.pumpdash.core.model.ChartEventType
import com.pumpdash.core.model.ConnectionStatus
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

class DemoScenarioTest {

    private val utc = TimeZone.of("UTC")
    private val newYork = TimeZone.of("America/New_York")

    @Test
    fun aDemoDashboardIsCompleteAndLive() {
        val d = DemoScenario.display(T0, newYork, 3)
        assertTrue(d.isDemo)
        assertTrue(d.disclaimer.startsWith("Demo Mode"), d.disclaimer)
        assertNotNull(d.glucoseText.toIntOrNull(), d.glucoseText)
        assertNotEquals("?", d.trendArrow)
        assertEquals(Freshness.FRESH, d.cgmFreshness)
        assertEquals(Freshness.FRESH, d.pumpFreshness)
        assertEquals(Freshness.FRESH, d.checkFreshness)
        assertTrue(d.pumpConfigured)
        assertEquals("", d.alertText)
        assertEquals(ConnectionStatus.Connected.name, d.connection)
        for (text in listOf(d.batteryText, d.insulinText, d.iobText, d.lastBolusText, d.basalText,
            d.controlIqText, d.userModeText, d.siteAgeText, d.cgmSessionAgeText, d.siteDueText, d.sensorDueText,
            d.averageText, d.timeInRangeText)) {
            assertNotEquals("---", text)
        }
        assertEquals(24, d.statsCoverageHours)
        assertTrue(d.chartPoints.size in 30..37, "${d.chartPoints.size} points in 3 hours")
        assertTrue(d.basalPoints.isNotEmpty())
        assertTrue(d.eventLog.isNotEmpty())
    }

    @Test
    fun theDemoCountsDownToTheAppsIntervals() {
        val usual = DemoScenario.display(T0, utc, 3)
        val daily = DemoScenario.display(T0, utc, 3, siteChangeDays = 1, sensorDays = 15)
        assertEquals(3, usual.siteChangeDays)
        assertEquals(1, daily.siteChangeDays)
        assertEquals(15, daily.sensorDays)
        assertEquals(usual.siteAgeText, daily.siteAgeText)
        assertNotEquals(usual.siteDueText, daily.siteDueText)
        assertNotEquals(usual.sensorDueText, daily.sensorDueText)
    }

    @Test
    fun theSameMomentAlwaysGivesTheSameDemo() {
        assertEquals(DemoScenario.snapshot(T0, utc), DemoScenario.snapshot(T0, utc))
    }

    @Test
    fun thePastDoesNotChangeAsTimeMovesOn() {
        val before = DemoScenario.snapshot(T0, newYork).history.associateBy { it.timestamp }
        val after = DemoScenario.snapshot(T0 + 37.minutes, newYork).history
        val shared = after.filter { it.timestamp in before }
        assertTrue(shared.size > 250)
        shared.forEach { assertEquals(before.getValue(it.timestamp).value, it.value, "reading at ${it.timestamp}") }
        // And the newer snapshot has moved on by the readings taken since.
        assertTrue(after.last().timestamp > before.keys.max())
    }

    @Test
    fun readingsArriveEveryFiveMinutesAndTheNewestIsCurrent() {
        val s = DemoScenario.snapshot(T0 + 3.minutes, utc)
        val times = s.history.map { it.timestamp }
        times.zipWithNext().forEach { (a, b) -> assertEquals(5.minutes, b - a) }
        val newest = times.last()
        assertTrue(newest <= T0 + 3.minutes && T0 + 3.minutes - newest < 5.minutes)
        assertEquals(s.current, s.history.last())
        assertTrue(T0 + 3.minutes - times.first() <= 25.hours)
    }

    @Test
    fun aDemoDayShowsHighsALowDipMealsAndCorrections() {
        val s = DemoScenario.snapshot(T0, newYork)
        val values = s.history.map { it.value }
        assertTrue(values.max() > 180, "max ${values.max()}")
        assertTrue(values.min() < 85, "min ${values.min()}")
        val types = s.pump.chartEvents.map { it.type }.toSet()
        assertTrue(ChartEventType.Food in types)
        assertTrue(ChartEventType.AutoCorrection in types)
        assertTrue(s.pump.chartEvents.filter { it.type == ChartEventType.Food }.all { it.carbs != null && it.units != null })
        // Nothing the pump logs is newer than its last report.
        val dataTime = s.pump.dataTime!!
        assertTrue(s.pump.chartEvents.all { it.t <= dataTime })
        assertTrue(s.lastBolus!!.timestamp <= dataTime)
        assertTrue(s.pump.basalSeries.zipWithNext().all { (a, b) -> a.t < b.t && a.rate != b.rate })
    }

    @Test
    fun aWeekOfDemoNeverShowsAnImpossibleValue() {
        // Across a week that includes the US fall-back hour (2026-11-01).
        val start = kotlin.time.Instant.parse("2026-10-29T00:00:00Z")
        var t = start
        while (t < start + 7.days) {
            val s = DemoScenario.snapshot(t, newYork)
            assertTrue(s.history.all { it.value in 40..400 })
            assertTrue(s.pump.batteryPercent!! in 10..100)
            assertTrue(s.pump.insulinRemaining!! >= 0.0)
            assertTrue(s.iob!! >= 0.0)
            assertTrue(s.dailyCarbs!! >= 0)
            val dataTime = assertNotNull(s.pump.dataTime)
            val site = assertNotNull(s.pump.lastSiteChange)
            val sensor = assertNotNull(s.pump.cgmSessionStart)
            assertTrue(site <= dataTime && t - site < 3.days + 2.hours)
            assertTrue(sensor <= dataTime && t - sensor < 10.days + 2.hours)
            val d = DemoScenario.display(t, newYork, 24)
            assertNotNull(d.glucoseText.toIntOrNull())
            assertEquals(Freshness.FRESH, d.pumpFreshness)
            t += 37.minutes
        }
    }
}
