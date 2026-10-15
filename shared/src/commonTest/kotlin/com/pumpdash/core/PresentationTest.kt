package com.pumpdash.core

import com.pumpdash.core.dashboard.DisplayModelBuilder
import com.pumpdash.core.demo.DemoScenario
import com.pumpdash.core.presentation.BoardLayout
import com.pumpdash.core.presentation.CardLayout
import com.pumpdash.core.presentation.CheckStatusContent
import com.pumpdash.core.presentation.DashboardContent
import com.pumpdash.core.presentation.DashboardContent.CardID
import com.pumpdash.core.presentation.DashboardContent.Tone
import com.pumpdash.core.presentation.EventLaneLayout
import com.pumpdash.core.presentation.GlucoseZoneRows
import com.pumpdash.core.presentation.Words
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PresentationTest {

    private val utc = TimeZone.UTC

    @Test
    fun cardLayoutDefaultSavesAsEmptyAndRoundTrips() {
        assertEquals("", CardLayout.standard.stored)
        assertEquals(CardLayout.standard, CardLayout.parse(""))
        assertEquals(CardLayout.standard, CardLayout.parse("nonsense,,"))
        val custom = CardLayout.parse("sync,-average,glucose")
        assertEquals(CardID.Sync, custom.order.first())
        assertTrue(custom.isHidden(CardID.Average))
        assertEquals(custom, CardLayout.parse(custom.stored))
        assertEquals(CardID.entries.size, custom.order.size)
    }

    @Test
    fun cardLayoutPutsAMissingCardBesideTheOneItFollows() {
        // timeInRange is left out; it follows glucose by default.
        val l = CardLayout.parse("average,glucose")
        assertEquals(CardID.Average, l.order.first())
        assertEquals(l.order.indexOf(CardID.Glucose) + 1, l.order.indexOf(CardID.TimeInRange))
        assertEquals(1, l.order.indexOf(CardID.Iob))
    }

    @Test
    fun aPinnedCardIsShownEvenWhenHidden() {
        val l = CardLayout.standard.withHidden(CardID.Events, true)
        val all = CardID.entries.toList()
        assertFalse(CardID.Events in l.shown(all))
        assertTrue(CardID.Events in l.shown(all, pinned = setOf(CardID.Events)))
        assertEquals(listOf(CardID.Events), l.hiddenCards(all))
    }

    @Test
    fun movingOnHomeSkipsHiddenCards() {
        val all = CardID.entries.toList()
        val l = CardLayout.standard.withHidden(CardID.TimeInRange, true)
        val moved = l.movingShown(CardID.Glucose, 1, all)
        assertEquals(listOf(CardID.TimeInRange, CardID.Average, CardID.Glucose), moved.order.take(3))
        assertFalse(l.canMove(CardID.Glucose, -1, all))
    }

    @Test
    fun boardLayoutDefaultsAndParsing() {
        assertEquals("", BoardLayout.standard.stored)
        assertEquals(BoardLayout.standard, BoardLayout.parse(""))
        val l = BoardLayout.parse("top:iob,bolus;bottom:insulin")
        assertEquals(listOf(BoardLayout.Item.Iob, BoardLayout.Item.Bolus, BoardLayout.Item.PumpData), l.items(BoardLayout.Place.Top))
        // Items the text leaves out go to the end of their default place.
        assertEquals(listOf(BoardLayout.Item.Battery), l.items(BoardLayout.Place.Large))
        assertEquals(l, BoardLayout.parse(l.stored))
        val moved = l.moving(BoardLayout.Item.Iob, BoardLayout.Place.Hidden)
        assertEquals(BoardLayout.Place.Hidden, moved.place(BoardLayout.Item.Iob))
        assertEquals(BoardLayout.Item.Iob, moved.items(BoardLayout.Place.Hidden).last())
    }

    @Test
    fun pumpAgeColoursFollowTheUploadRhythm() {
        assertEquals(DashboardContent.AgeLimits(10, 20), DashboardContent.pumpAgeLimits(5))
        assertEquals(DashboardContent.AgeLimits(75, 90), DashboardContent.pumpAgeLimits(60))
        assertEquals(DashboardContent.AgeLimits(75, 90), DashboardContent.pumpAgeLimits(0))
        assertEquals(Tone.Positive, DashboardContent.pumpAgeTier(9).tone)
        assertEquals("Late", DashboardContent.pumpAgeTier(10).word)
        assertEquals("Stale", DashboardContent.pumpAgeTier(20).word)
        assertEquals("Time unknown", DashboardContent.pumpAgeTier(2, timeUnknown = true).word)
        assertEquals(Tone.Muted, DashboardContent.pumpAgeTier(-1).tone)
    }

    @Test
    fun demoBoardFollowsTheStandardLayout() {
        val now = T0
        val d = DemoScenario.display(now, utc, 3)
        val c = DashboardContent(
            DashboardContent.Input.from(
                d, showMmol = false, checkLine = "Demo Mode · not checked", problems = emptyList(), showsPump = true,
                siteShowsDue = false, sensorShowsDue = false, board = BoardLayout.standard,
            ) { "t" },
        )
        assertEquals(listOf("iob", "battery", "insulin"), c.largeTiles.map { it.id })
        assertEquals(listOf("bolus", "pumpdata"), c.topBar.map { it.id })
        assertEquals(listOf("site", "sensor", "carbs", "average"), c.bottomBar.map { it.id })
        assertEquals(CardID.entries.toList(), c.cards.map { it.id })
        // Fresh demo IOB is green and carries no age word.
        assertEquals(Tone.Positive, c.largeTiles.first().tone)
        assertEquals(null, c.largeTiles.first().detail)
        assertTrue(c.largeTiles.all { it.value != Words.NO_VALUE })
    }

    @Test
    fun withoutAPumpOnlyGlucoseFiguresShow() {
        val d = DisplayModelBuilder.build(null, null, T0, utc, 3, false)
        val c = DashboardContent(
            DashboardContent.Input.from(
                d, showMmol = false, checkLine = "Not checked yet", problems = emptyList(), showsPump = false,
                siteShowsDue = false, sensorShowsDue = false, board = BoardLayout.standard,
            ) { "t" },
        )
        assertTrue(c.largeTiles.isEmpty() && c.topBar.isEmpty())
        assertEquals(listOf("average", "timeInRange"), c.bottomBar.map { it.id })
        assertEquals(listOf(CardID.Glucose, CardID.TimeInRange, CardID.Average, CardID.Sync), c.cards.map { it.id })
        assertEquals(DashboardContent.reachable(false), c.reachable)
    }

    @Test
    fun checkLineFollowsTheAgeTier() {
        val fresh = CheckStatusContent(CheckStatusContent.Input("just now", "9:41 PM", "Fresh", false, "Tandem", false, "Fresh"))
        assertEquals("Checked just now", fresh.text)
        val old = CheckStatusContent(CheckStatusContent.Input("16 minutes ago", "9:25 PM", "Delayed", false, "Tandem", false, "Old"))
        assertTrue(old.text.contains("16 minutes ago"))
    }

    @Test
    fun zoneRowsDropAnEmptyZone() {
        assertEquals(listOf("UrgentLow", "Low", "InRange", "High", "UrgentHigh"), GlucoseZoneRows.rows(54, 70, 180, 250).map { it.id })
        assertEquals(listOf("UrgentLow", "InRange", "UrgentHigh"), GlucoseZoneRows.rows(70, 70, 250, 250).map { it.id })
    }

    @Test
    fun eventSymbolsFanOutWithoutLeavingThePlot() {
        val x = EventLaneLayout.spread(listOf(100.0, 100.0, 100.0), 300.0, 20.0, 4.0)
        assertEquals(listOf(76.0, 100.0, 124.0), x)
        val edge = EventLaneLayout.spread(listOf(0.0), 300.0, 20.0, 4.0)
        assertEquals(listOf(10.0), edge)
    }
}
