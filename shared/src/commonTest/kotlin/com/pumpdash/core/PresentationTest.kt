package com.pumpdash.core

import com.pumpdash.core.dashboard.AgeTier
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
import com.pumpdash.core.presentation.PumpStatusContent
import com.pumpdash.core.presentation.Words
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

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
        // A layout saved while the average was a board item: it is dropped like any unknown name.
        val old = BoardLayout.parse("large:iob,average;bottom:site,average,carbs")
        assertEquals(listOf(BoardLayout.Item.Iob, BoardLayout.Item.Battery, BoardLayout.Item.Insulin), old.items(BoardLayout.Place.Large))
        assertEquals(listOf(BoardLayout.Item.Site, BoardLayout.Item.Carbs, BoardLayout.Item.Sensor, BoardLayout.Item.ControlIq), old.items(BoardLayout.Place.Bottom))
        assertFalse(old.stored.contains("average"))
        assertEquals(listOf(BoardLayout.Item.Site, BoardLayout.Item.Sensor, BoardLayout.Item.ControlIq), BoardLayout.standard.items(BoardLayout.Place.Bottom))
        assertEquals(BoardLayout.Place.Hidden, BoardLayout.standard.place(BoardLayout.Item.Carbs))
        assertEquals("Pump mode", BoardLayout.Item.ControlIq.title)
    }

    @Test
    fun modePillSaysSleepOrExerciseElseWhetherControlIqIsOn() {
        val base = DemoScenario.display(T0, utc, 3)
        fun mode(ciq: String, user: String): String {
            val c = DashboardContent(
                DashboardContent.Input.from(
                    base.copy(controlIqText = ciq, userModeText = user), showMmol = false, checkLine = "", problems = emptyList(),
                    showsPump = true, siteShowsDue = false, sensorShowsDue = false, board = BoardLayout.standard,
                ) { "t" },
            )
            return c.bottomBar.first { it.id == "controliq" }.value
        }
        assertEquals("Sleep", mode("On", "Sleep"))
        assertEquals("Exercise", mode("On", "Exercise"))
        assertEquals("Control-IQ on", mode("On", "Standard"))
        assertEquals("Control-IQ on", mode("On", "---"))
        assertEquals("Control-IQ off", mode("Off", "Standard"))
        // Sleep and Exercise only run with Control-IQ on; suspended comes before everything.
        assertEquals("Control-IQ off", mode("Off", "Sleep"))
        assertEquals("Suspended", mode("Suspended", "Sleep"))
        assertEquals("Sleep", mode("---", "Sleep"))
        assertEquals(Words.NO_VALUE, mode("---", "---"))
    }

    @Test
    fun pumpTimesAreTheUploadTimestampAndWhenTheDataWasReceived() {
        val base = DemoScenario.display(T0, utc, 3).copy(
            pumpDataText = "4m ago", pumpDataClockText = "11:56 AM", lastUploadClockText = "11:56 AM",
            checkedClockText = "11:57 AM", pumpDataAgeTier = AgeTier.Fresh.name, iobClockText = "11:48 AM",
        )
        val p = PumpStatusContent(PumpStatusContent.Input.from(base))
        assertEquals(listOf("Pump Data Timestamp: 11:56 AM", "Pump Data Received: 11:57 AM"), p.timeLines)
        // No other time on the Pump screen: no age tag while current, no IOB clock.
        assertFalse(p.showsFreshness)
        assertTrue(p.item("iob").detail == null, "${p.item("iob").detail}")
        assertTrue(PumpStatusContent(PumpStatusContent.Input.from(base.copy(pumpDataAgeTier = AgeTier.Old.name))).showsFreshness)
        // No event in the log: the pump's time is unknown, never the upload's clock in its place.
        val unknown = PumpStatusContent(PumpStatusContent.Input.from(base.copy(pumpDataTimeIsUpload = true)))
        assertEquals(listOf("Pump Data Timestamp: unknown", "Pump Data Received: 11:57 AM"), unknown.timeLines)

        val c = DashboardContent(
            DashboardContent.Input.from(
                base, showMmol = false, checkLine = "", problems = emptyList(),
                showsPump = true, siteShowsDue = false, sensorShowsDue = false, board = BoardLayout.standard,
            ) { "t" },
        )
        for (id in listOf(CardID.Iob, CardID.Reservoir, CardID.Battery, CardID.Sync)) {
            assertEquals("Pump Data Timestamp: 11:56 AM", c.card(id)?.timestamp, id.name)
        }
        val sync = c.card(CardID.Sync)!!.rows.associate { it.label to it.value }
        assertEquals("11:56 AM", sync["Pump Data Timestamp"])
        assertEquals("11:57 AM", sync["Pump Data Received"])
        assertFalse("Newest pump data" in sync)
        assertFalse("Dashboard" in sync)
    }

    @Test
    fun zeroBasalIsRedOnTheTileAndPumpScreenEvenWhenOldButNotOnTheIobCard() {
        val board = BoardLayout.standard.moving(BoardLayout.Item.Basal, BoardLayout.Place.Top)
        fun content(d: com.pumpdash.core.dashboard.DisplayModel) = DashboardContent(
            DashboardContent.Input.from(
                d, showMmol = false, checkLine = "", problems = emptyList(),
                showsPump = true, siteShowsDue = false, sensorShowsDue = false, board = board,
            ) { "t" },
        )
        val base = DemoScenario.display(T0, utc, 3).copy(pumpFreshness = "Fresh")
        val zero = base.copy(basalText = "0 u/h", basalIsZero = true)

        // Running basal: plain, as before.
        val running = PumpStatusContent(PumpStatusContent.Input.from(base)).item("basal")
        assertEquals(PumpStatusContent.Level.Ok, running.level)
        assertEquals(null, running.levelWord)
        assertEquals(Tone.Normal, content(base).topBar.first { it.id == "basal" }.tone)

        // At 0: red with words on the Pump screen and the tile.
        val item = PumpStatusContent(PumpStatusContent.Input.from(zero)).item("basal")
        assertEquals(PumpStatusContent.Level.Danger, item.level)
        assertEquals("No basal", item.levelWord)
        assertTrue(item.keepsLevelWhenStale)
        assertTrue(item.spoken.contains("no basal"), item.spoken)
        val tile = content(zero).topBar.first { it.id == "basal" }
        assertEquals(Tone.Critical, tile.tone)
        assertEquals("No basal", tile.levelWord)
        // The IOB card's row stays plain.
        assertEquals(Tone.Normal, content(zero).card(CardID.Iob)!!.rows.first { it.id == "basal" }.tone)

        // Old pump data: everything else goes grey, a 0 basal stays red.
        val old = zero.copy(pumpFreshness = "Delayed")
        assertTrue(PumpStatusContent(PumpStatusContent.Input.from(old)).isStale)
        assertEquals(Tone.Critical, content(old).topBar.first { it.id == "basal" }.tone)
        assertEquals(Tone.Muted, content(old).topBar.first { it.id == "bolus" }.tone)
        assertEquals(Tone.Muted, content(old).card(CardID.Iob)!!.rows.first { it.id == "basal" }.tone)
        assertEquals(Tone.Muted, content(base.copy(pumpFreshness = "Delayed")).topBar.first { it.id == "basal" }.tone)
    }

    @Test
    fun displayModelFlagsAZeroBasalRate() {
        fun model(rate: Double?) = DisplayModelBuilder.build(
            com.pumpdash.core.model.DashboardSnapshot(pump = com.pumpdash.core.model.PumpStatus(currentBasalRate = rate)),
            null, T0, utc, 3, true,
        )
        assertTrue(model(0.0).basalIsZero)
        assertEquals("0 u/h", model(0.0).basalText)
        assertFalse(model(0.45).basalIsZero)
        assertFalse(model(null).basalIsZero)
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
        // The 24-hour average is a detail card only, never a board item; the pump's mode took the carbs' place.
        assertEquals(listOf("site", "sensor", "controliq"), c.bottomBar.map { it.id })
        assertEquals("Mode", c.bottomBar.last().label)
        // The mode opens the insulin-on-board card, which shows the Control-IQ row.
        assertEquals(CardID.Iob, c.bottomBar.last().destination)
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
        assertEquals(listOf("timeInRange"), c.bottomBar.map { it.id })
        assertEquals(listOf(CardID.Glucose, CardID.TimeInRange, CardID.Average, CardID.Sync), c.cards.map { it.id })
        assertEquals(DashboardContent.reachable(false), c.reachable)
    }

    @Test
    fun topLineShowsThePumpDataAgeNotTheCheck() {
        fun line(pumpWords: String, tier: String, checked: String = "just now", refreshing: Boolean = false) =
            CheckStatusContent(
                CheckStatusContent.Input(
                    checkedText = checked, checkedClockText = "9:41 PM", checkFreshness = "Fresh", refreshing = refreshing,
                    sourceName = "Tandem", checkAgeTier = "Fresh",
                    pumpDataWords = pumpWords, pumpDataClockText = "9:38 PM", pumpDataAgeTier = tier,
                ),
            )
        // Checked just now, but the data is 3 minutes old: the line says the data's age.
        val fresh = line("3 minutes ago", "Fresh")
        assertEquals("Pump data 3 minutes ago", fresh.text)
        assertEquals(AgeTier.Fresh, fresh.ageTier)
        assertEquals("Pump data just now", line("just now", "Fresh").text)
        val old = line("16 minutes ago", "Old")
        assertEquals("Pump data 16 minutes ago", old.text)
        assertEquals(AgeTier.Old, old.ageTier)
        assertEquals("No pump data yet", line("", "Old").text)
        assertEquals("Not checked yet", line("", "Old", checked = "").text)
        assertEquals("Refreshing", line("", "Old", checked = "", refreshing = true).text)
        // Home shows the line only once it is red; it never says "Disconnected".
        assertFalse(fresh.showsOnHome)
        assertFalse(line("12 minutes ago", "Aging").showsOnHome)
        assertTrue(old.showsOnHome)
        assertEquals("Pump data 40 minutes ago", line("40 minutes ago", "Old").text)
        assertFalse(line("", "Old").showsOnHome)
        assertFalse(line("", "Old", checked = "", refreshing = true).showsOnHome)
    }

    @Test
    fun pumpDataWordsMatchThePumpDataPillMinuteForMinute() {
        val s = DemoScenario.snapshot(T0, utc)
        for (m in 0..40) {
            val now = T0 + m.minutes
            val d = DisplayModelBuilder.build(s, null, now, utc, 3, pumpConfigured = true, pumpCheckedAt = now)
            assertEquals("just now", d.checkedText)
            val minutes = if (d.pumpDataText == "just now") 0 else d.pumpDataText.removeSuffix("m ago").toInt()
            val words = when (minutes) {
                0 -> "just now"
                1 -> "1 minute ago"
                else -> "$minutes minutes ago"
            }
            assertEquals(words, d.pumpDataWords, "at +$m min")
            val tier = if (minutes <= 10) AgeTier.Fresh else if (minutes <= 15) AgeTier.Aging else AgeTier.Old
            assertEquals(tier.name, d.pumpDataAgeTier, "at +$m min")
            assertTrue(d.pumpDataEpochMillis > 0)
        }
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

    @Test
    fun aDraggedCardLandsAtTheShownPositionAndHiddenCardsStayPut() {
        val present = CardID.entries.toList()
        val l = CardLayout.parse("glucose,-timeInRange,average,iob,-carbs,reservoir")
        // Shown: glucose, average, iob, reservoir, then the rest. Drag glucose to third place.
        val moved = l.movingShownTo(CardID.Glucose, 2, present)
        assertEquals(listOf(CardID.Average, CardID.Iob, CardID.Glucose, CardID.Reservoir), moved.shown(present).take(4))
        // The hidden cards keep their places: the moved card goes in just before the card it displaces.
        assertEquals(listOf(CardID.TimeInRange, CardID.Average, CardID.Iob, CardID.Carbs, CardID.Glucose, CardID.Reservoir), moved.order.take(6))
        // To the very end, and to the front.
        val last = l.movingShownTo(CardID.Glucose, 99, present)
        assertEquals(CardID.Glucose, last.shown(present).last())
        val first = l.movingShownTo(CardID.Reservoir, 0, present)
        assertEquals(CardID.Reservoir, first.shown(present).first())
        assertEquals(CardID.Glucose, first.shown(present)[1])
        // The same place is no change; a hidden card cannot be dragged.
        assertEquals(l, l.movingShownTo(CardID.Average, 1, present))
        assertEquals(l, l.movingShownTo(CardID.Carbs, 0, present))
        // Round trip through the saved text.
        assertEquals(moved, CardLayout.parse(moved.stored))
    }

    @Test
    fun aDraggedBoardItemLandsAtThePositionInItsOwnPlace() {
        val l = BoardLayout.standard
        val moved = l.movingWithinTo(BoardLayout.Item.Insulin, 0)
        assertEquals(listOf(BoardLayout.Item.Insulin, BoardLayout.Item.Iob, BoardLayout.Item.Battery), moved.items(BoardLayout.Place.Large))
        val end = l.movingWithinTo(BoardLayout.Item.Iob, 99)
        assertEquals(listOf(BoardLayout.Item.Battery, BoardLayout.Item.Insulin, BoardLayout.Item.Iob), end.items(BoardLayout.Place.Large))
        assertEquals(l.items(BoardLayout.Place.Top), end.items(BoardLayout.Place.Top))
        assertEquals(l, l.movingWithinTo(BoardLayout.Item.Battery, 1))
        assertEquals(listOf(BoardLayout.Item.Carbs, BoardLayout.Item.TimeInRange, BoardLayout.Item.Basal, BoardLayout.Item.LastUpload), l.addable())
        assertEquals(moved, BoardLayout.parse(moved.stored))
    }
}
