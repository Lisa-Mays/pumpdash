package com.pumpdash.core

import com.pumpdash.core.auth.InMemorySecretStore
import com.pumpdash.core.auth.InMemoryTokenStore
import com.pumpdash.core.auth.TokenSet
import com.pumpdash.core.dashboard.DashboardEngine
import com.pumpdash.core.dashboard.DisplayModelBuilder
import com.pumpdash.core.dashboard.Freshness
import com.pumpdash.core.dashboard.InMemorySnapshotStore
import com.pumpdash.core.dashboard.PumpDashStack
import com.pumpdash.core.model.BolusEvent
import com.pumpdash.core.model.BolusType
import com.pumpdash.core.model.ConnectionStatus
import com.pumpdash.core.model.DashboardSnapshot
import com.pumpdash.core.model.GlucoseSource
import com.pumpdash.core.model.PumpStatus
import com.pumpdash.core.provider.CgmState
import com.pumpdash.core.tandem.PumpInterpretation
import com.pumpdash.core.tandem.TandemRegion
import com.pumpdash.core.tandem.TandemSession
import com.pumpdash.core.tandem.TandemSessionStore
import com.pumpdash.core.tandem.TandemStack
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class DashboardTest {

    private val zone = TimeZone.of("UTC")

    // --- engine ---------------------------------------------------------------------

    @Test
    fun freshCgmFeedWins() {
        val engine = DashboardEngine()
        val feed = readings(100, 104, 108, 112, 116)
        val pumpTrace = readings(90, 95, base = T0 - 1.hours)
        val now = feed.last().timestamp + 2.minutes
        val s = engine.build(
            CgmState(feed.last(), feed, ConnectionStatus.Connected),
            PumpInterpretation(PumpStatus(), pumpCgm = pumpTrace),
            now, cgmConfigured = true, pumpConfigured = true,
        )
        assertEquals(116, s.current!!.value)
        assertEquals(GlucoseSource.Cgm, s.source)
        assertEquals(ConnectionStatus.Connected, s.status)
        assertNotNull(engine.lastTrend)
    }

    @Test
    fun pumpTraceStandsInWhenFeedIsAbsent() {
        val engine = DashboardEngine()
        val pumpTrace = readings(90, 95, 99)
        val s = engine.build(null, PumpInterpretation(PumpStatus(), pumpCgm = pumpTrace), pumpTrace.last().timestamp + 30.minutes, false, true)
        assertEquals(99, s.current!!.value)
        assertEquals(GlucoseSource.Pump, s.source)
        assertEquals(ConnectionStatus.Connected, s.status)
    }

    @Test
    fun newerPumpTraceBeatsStaleFeed() {
        val engine = DashboardEngine()
        val feed = readings(100, 104, base = T0 - 2.hours)
        val pumpTrace = readings(130, 135, base = T0 - 20.minutes)
        val s = engine.build(CgmState(feed.last(), feed, ConnectionStatus.Connected), PumpInterpretation(PumpStatus(), pumpCgm = pumpTrace), T0, true, true)
        assertEquals(135, s.current!!.value)
        assertEquals(GlucoseSource.Pump, s.source)
        assertEquals(4, s.history.size)
    }

    @Test
    fun nothingConfiguredIsDisconnected() {
        val s = DashboardEngine().build(null, null, T0, false, false)
        assertNull(s.current)
        assertEquals(ConnectionStatus.Disconnected, s.status)
    }

    @Test
    fun snapshotRoundTripsThroughJson() {
        val feed = readings(100, 104, 108)
        val snap = DashboardSnapshot(
            current = feed.last(), history = feed, source = GlucoseSource.Cgm,
            pump = PumpStatus(batteryPercent = 70, insulinRemaining = 120.5, lastUploadTime = T0, highThreshold = 200),
            lastBolus = BolusEvent(BolusType.Standard, 2.5, 30, T0), iob = 1.25, dailyCarbs = 60,
            status = ConnectionStatus.Connected, updatedAt = T0,
        )
        val back = DashboardEngine.decode(DashboardEngine.encode(snap))
        assertEquals(snap, back)
        assertEquals(200, back!!.ranges.high)
        assertNull(DashboardEngine.decode("nope"))
    }

    // --- display model -------------------------------------------------------------------

    @Test
    fun displayFormatsEverythingWithDataPresent() {
        val engine = DashboardEngine()
        val feed = ramp(100, 5, count = 8)
        val now = feed.last().timestamp + 3.minutes
        val pump = PumpStatus(
            batteryPercent = 15, insulinRemaining = 8.4, lastUploadTime = now - 6.minutes,
            currentBasalRate = 0.85, controlIq = com.pumpdash.core.model.ControlIqState.On,
            userMode = com.pumpdash.core.model.UserMode.Sleep, lastSiteChange = now - 50.hours,
        )
        val snap = engine.build(CgmState(feed.last(), feed, ConnectionStatus.Connected),
            PumpInterpretation(pump, lastBolus = BolusEvent(BolusType.Automatic, 0.6, null, now - 10.minutes), iob = 2.345, dailyCarbs = 72),
            now, true, true)
        val d = DisplayModelBuilder.build(snap, engine.lastTrend, now, zone, 3, pumpConfigured = true)
        assertEquals("135", d.glucoseText)
        assertEquals("7.5", d.glucoseMmolText)
        assertEquals("InRange", d.zone)
        assertEquals("→", d.trendArrow)
        assertEquals("3 minutes ago", d.readingAgeText)
        assertFalse(d.readingIsStale)
        assertEquals("15%", d.batteryText)
        assertEquals("Warn", d.batteryLevel)
        assertEquals("8 u", d.insulinText)
        assertEquals("Danger", d.insulinLevel)
        assertEquals("2.35 u", d.iobText)
        assertTrue(d.lastBolusText.startsWith("0.6 u · "))
        assertEquals("Automatic", d.lastBolusType)
        assertEquals("72 g", d.carbsText)
        assertEquals("0.85 u/h", d.basalText)
        assertEquals("On", d.controlIqText)
        assertEquals("Sleep", d.userModeText)
        assertEquals("6m ago", d.lastUploadText)
        assertEquals("Ok", d.lastUploadLevel)
        // No snapshot time from the pump: its data age falls back to the upload.
        assertEquals("6m ago", d.pumpDataText)
        assertFalse(d.pumpIsStale)
        assertEquals("", d.zoneLabel)
        assertEquals("+5 mg/dL", d.deltaText)
        assertEquals("2d 2h ago", d.siteAgeText)
        assertEquals(8, d.chartPoints.size)
        assertTrue(d.chartPoints.all { it.segment == 0 })
        // 24h stats need three hours of readings; eight is not enough to stand for a day.
        assertEquals("---", d.averageText)
        assertEquals("---", d.timeInRangeText)
        assertEquals("Connected", d.connection)
        assertEquals("Updated just now", d.updatedText)
        assertFalse(d.snapshotIsStale)
        assertTrue(d.disclaimer.contains("Not a medical device"))
    }

    @Test
    fun siteAndSensorCountDownToTheirIntervals() {
        val now = T0
        val pump = PumpStatus(
            lastUploadTime = now - 6.minutes,
            lastSiteChange = now - 50.hours,
            cgmSessionStart = now - 236.hours,
        )
        val snap = DashboardSnapshot(pump = pump)
        val d = DisplayModelBuilder.build(snap, null, now, zone, 3, pumpConfigured = true)
        assertEquals("2d 2h ago", d.siteAgeText)
        assertEquals("22h left", d.siteDueText)
        assertEquals("Ok", d.siteDueLevel)
        assertTrue(d.siteDueClockText.endsWith("10:00 AM"), d.siteDueClockText)
        assertEquals("4h left", d.sensorDueText)
        assertEquals("Ok", d.sensorDueLevel)
        assertEquals("4:00 PM", d.sensorDueClockText)
        assertEquals(3, d.siteChangeDays)
        assertEquals(10, d.sensorDays)

        val custom = DisplayModelBuilder.build(snap, null, now, zone, 3, pumpConfigured = true, siteChangeDays = 2, sensorDays = 15)
        assertEquals("2h overdue", custom.siteDueText)
        assertEquals("Warn", custom.siteDueLevel)
        assertEquals("5d left", custom.sensorDueText)
        assertEquals("Ok", custom.sensorDueLevel)
        assertEquals(2, custom.siteChangeDays)
        assertEquals(15, custom.sensorDays)
    }

    @Test
    fun noSiteOrSensorTimeMeansNoCountdown() {
        val d = DisplayModelBuilder.build(null, null, T0, zone, 3, false)
        assertEquals("---", d.siteDueText)
        assertEquals("---", d.sensorDueText)
        assertEquals("Ok", d.siteDueLevel)
        assertEquals("", d.siteDueClockText)
    }

    @Test
    fun statsCoverTheLast24HoursWhateverTheChartWindow() {
        val engine = DashboardEngine()
        val feed = readings(*IntArray(48) { if (it < 12) 250 else 120 }, base = T0 - 4.hours)
        val now = feed.last().timestamp + 1.minutes
        val snap = engine.build(CgmState(feed.last(), feed, ConnectionStatus.Connected), null, now, true, false)
        val d = DisplayModelBuilder.build(snap, engine.lastTrend, now, zone, 3, false)
        assertEquals("75", d.timeInRangeText)
        assertEquals("153", d.averageText)
    }

    @Test
    fun notConnectedKeepsTheLastReadingButMarksItNotLive() {
        val engine = DashboardEngine()
        val feed = readings(100, 104, 108, 112, 116, base = T0 - 20.minutes)
        val now = feed.last().timestamp + 2.minutes
        val snap = engine.build(CgmState(feed.last(), feed, ConnectionStatus.Error), null, now, true, false)
        val d = DisplayModelBuilder.build(snap, engine.lastTrend, now, zone, 3, false, alert = "Tandem sign-in needed")
        assertEquals("116", d.glucoseText)
        assertTrue(d.readingIsStale)
        assertEquals("2 minutes ago · not connected", d.readingAgeText)
        assertEquals("", d.summaryText)
        assertEquals("Tandem sign-in needed", d.alertText)
    }

    @Test
    fun outOfRangeIsSaidInWords() {
        val engine = DashboardEngine()
        val feed = readings(260, 262, 263)
        val now = feed.last().timestamp + 1.minutes
        val snap = engine.build(CgmState(feed.last(), feed, ConnectionStatus.Connected), null, now, true, false)
        assertEquals("URGENT HIGH", DisplayModelBuilder.build(snap, engine.lastTrend, now, zone, 3, false).zoneLabel)
    }

    @Test
    fun chartBreaksTheLineAcrossAGapAndBoundsBasalToThePumpsLastReport() {
        val engine = DashboardEngine()
        val feed = readings(120, 121, base = T0 - 2.hours) + readings(140, 141, base = T0 - 30.minutes)
        val now = T0
        val pump = PumpStatus(
            dataTime = T0 - 40.minutes,
            basalSeries = listOf(
                com.pumpdash.core.model.BasalPoint(T0 - 5.hours, 0.6),
                com.pumpdash.core.model.BasalPoint(T0 - 90.minutes, 0.8),
            ),
            chartEvents = listOf(
                com.pumpdash.core.model.ChartEventMarker(T0 - 60.minutes, com.pumpdash.core.model.ChartEventType.Food, 3.0, 30),
                com.pumpdash.core.model.ChartEventMarker(T0 - 59.minutes, com.pumpdash.core.model.ChartEventType.Correction, 1.0),
            ),
        )
        val snap = engine.build(CgmState(feed.last(), feed, ConnectionStatus.Connected), PumpInterpretation(pump), now, true, true)
        val d = DisplayModelBuilder.build(snap, engine.lastTrend, now, zone, 3, true)
        assertEquals(listOf(0, 0, 1, 1), d.chartPoints.map { it.segment })
        // From the window start at the rate then in effect, to the pump's last report, no further.
        assertEquals((T0 - 3.hours).epochSeconds, d.basalPoints.first().epochSeconds)
        assertEquals(0.6, d.basalPoints.first().value)
        assertEquals((T0 - 40.minutes).epochSeconds, d.basalPoints.last().epochSeconds)
        // Two events a minute apart share a slot and fan out around its mean time.
        assertEquals(listOf(-0.5, 0.5), d.chartMarkers.map { it.fan })
        assertEquals(1, d.chartMarkers.map { it.epochSeconds }.distinct().size)
        // Room past the newest point so it never sits on the edge.
        assertTrue(d.chartEndEpochSeconds > now.epochSeconds)
        assertEquals((T0 - 3.hours).epochSeconds, d.chartStartEpochSeconds)
    }

    @Test
    fun pumpReadingsJoinOnlyWhileTheFeedIsStaleAndSurviveItsRecovery() {
        val engine = DashboardEngine()
        val feed = readings(100, 102, base = T0 - 60.minutes)
        val pumpTrace = readings(110, 112, 114, base = T0 - 20.minutes)
        // Feed stale: the pump fills the gap.
        val s1 = engine.build(CgmState(feed.last(), feed, ConnectionStatus.Connected), PumpInterpretation(PumpStatus(), pumpCgm = pumpTrace), T0, true, true)
        assertEquals(GlucoseSource.Pump, s1.source)
        assertEquals(5, s1.history.size)
        // Feed recovers with the same last sample a minute earlier: the CGM copy wins, the gap-fill stays.
        val back = feed + com.pumpdash.core.model.GlucoseReading(115, T0 - 11.minutes) + com.pumpdash.core.model.GlucoseReading(116, T0 - 1.minutes)
        val s2 = engine.build(CgmState(back.last(), back, ConnectionStatus.Connected), PumpInterpretation(PumpStatus(), pumpCgm = pumpTrace), T0 + 1.minutes, true, true)
        assertEquals(GlucoseSource.Cgm, s2.source)
        assertEquals(116, s2.current!!.value)
        assertTrue(s2.history.any { it.source == GlucoseSource.Pump && it.value == 110 })
    }

    @Test
    fun aPumpReadingDatedAheadOfThePhoneIsDropped() {
        val engine = DashboardEngine()
        val pumpTrace = readings(110, 112) + com.pumpdash.core.model.GlucoseReading(300, T0 + 1.hours)
        val s = engine.build(null, PumpInterpretation(PumpStatus(), pumpCgm = pumpTrace), T0 + 6.minutes, false, true)
        assertEquals(112, s.current!!.value)
    }

    @Test
    fun displayWithNothingShowsDashesNotCrashes() {
        val d = DisplayModelBuilder.build(null, null, T0, zone, 3, false)
        assertEquals("---", d.glucoseText)
        assertEquals("?", d.trendArrow)
        assertEquals("", d.trendText)
        assertEquals("---", d.batteryText)
        assertEquals("---", d.lastBolusText)
        assertEquals("Disconnected", d.connection)
        assertTrue(d.snapshotIsStale)
        assertTrue(d.chartPoints.isEmpty())
    }

    @Test
    fun staleReadingHidesTrendAndSummary() {
        val engine = DashboardEngine()
        val feed = ramp(100, 5, count = 8)
        val now = feed.last().timestamp + 25.minutes
        val snap = engine.build(CgmState(feed.last(), feed, ConnectionStatus.Connected), null, now, true, false)
        val d = DisplayModelBuilder.build(snap, engine.lastTrend, now, zone, 3, false)
        assertTrue(d.readingIsStale)
        assertEquals("?", d.trendArrow)
        assertEquals("", d.summaryText)
        assertEquals("135", d.glucoseText)
    }

    @Test
    fun insulinEstimateFlagMirrorsThePumpStatusAndThePumpNote() {
        val feed = readings(100, 104, 108)
        val now = feed.last().timestamp + 2.minutes
        for (insulinEst in listOf(false, true)) {
            val pump = PumpStatus(insulinRemaining = 120.0, dataTime = now - 20.minutes, insulinEstimated = insulinEst)
            val snap = DashboardSnapshot(feed.last(), feed, pump = pump, iob = 1.5, status = ConnectionStatus.Connected, updatedAt = now)
            val d = DisplayModelBuilder.build(snap, null, now, zone, 3, pumpConfigured = true)
            assertEquals(insulinEst, d.insulinIsEstimated, "insulin flag for insulin=$insulinEst")
            // The flag and the sentence under the pump values never disagree; IOB is never called estimated.
            assertEquals(insulinEst, d.pumpNoteText.contains("nsulin estimated"), d.pumpNoteText)
            assertFalse(d.pumpNoteText.contains("IOB"), d.pumpNoteText)
            // Values themselves are untouched by the flag; IOB is the pump's number.
            assertEquals("1.5 u", d.iobText)
            assertEquals("120 u", d.insulinText)
        }
    }

    @Test
    fun trendLevelIsUnknownExactlyWhenTheArrowIs() {
        val engine = DashboardEngine()
        val feed = ramp(100, 11, count = 8)
        val fresh = feed.last().timestamp + 2.minutes
        val snap = engine.build(CgmState(feed.last(), feed, ConnectionStatus.Connected), null, fresh, true, false)
        val live = DisplayModelBuilder.build(snap, engine.lastTrend, fresh, zone, 3, false)
        assertEquals(engine.lastTrend!!.level.name, live.trendLevel)
        assertEquals(engine.lastTrend!!.arrow, live.trendArrow)
        assertTrue(live.trendArrow != "?")

        val stale = DisplayModelBuilder.build(snap, engine.lastTrend, feed.last().timestamp + 25.minutes, zone, 3, false)
        assertEquals("?", stale.trendArrow)
        assertEquals("Unknown", stale.trendLevel)

        val empty = DisplayModelBuilder.build(null, null, T0, zone, 3, false)
        assertEquals("?", empty.trendArrow)
        assertEquals("Unknown", empty.trendLevel)
        assertFalse(empty.insulinIsEstimated)
    }

    @Test
    fun eventLogListsPumpEventsAtTheirOwnTimesNewestFirst() {
        val ny = TimeZone.of("America/New_York")
        val now = Instant.parse("2026-08-17T13:00:00Z") // 9:00 AM in New York
        val events = listOf(
            com.pumpdash.core.model.ChartEventMarker(now - 60.minutes, com.pumpdash.core.model.ChartEventType.Food, 3.0, 30),
            com.pumpdash.core.model.ChartEventMarker(now - 59.minutes, com.pumpdash.core.model.ChartEventType.Correction, 1.25),
            com.pumpdash.core.model.ChartEventMarker(now - 14.hours, com.pumpdash.core.model.ChartEventType.SiteChange),
            com.pumpdash.core.model.ChartEventMarker(now - 2.hours, com.pumpdash.core.model.ChartEventType.AutoCorrection, 0.6),
            com.pumpdash.core.model.ChartEventMarker(now - 3.hours, com.pumpdash.core.model.ChartEventType.Suspend),
        )
        val snap = DashboardSnapshot(pump = PumpStatus(chartEvents = events, dataTime = now - 10.minutes), updatedAt = now)
        val d = DisplayModelBuilder.build(snap, null, now, ny, 3, pumpConfigured = true)
        assertEquals(listOf("Correction", "Food", "AutoCorrection", "Suspend", "SiteChange"), d.eventLog.map { it.type })
        // Exact times, unlike the chart's slots, which put the first two at one shared time.
        assertEquals(listOf("8:01 AM", "8:00 AM", "7:00 AM", "6:00 AM", "7:00 PM"), d.eventLog.map { it.timeText })
        assertEquals((now - 59.minutes).epochSeconds, d.eventLog.first().epochSeconds)
        assertEquals(listOf("Today", "Today", "Today", "Today", "Yesterday"), d.eventLog.map { it.dayText })
        assertEquals(listOf("1.25 u", "3 u", "0.6 u", "", ""), d.eventLog.map { it.unitsText })
        assertEquals(listOf("", "30 g", "", "", ""), d.eventLog.map { it.carbsText })
        // The chart groups the meal and the correction a minute apart into one slot at their mean time;
        // the event log keeps each at its real time.
        val slotted = d.chartMarkers.filter { it.type == "Food" || it.type == "Correction" }.map { it.epochSeconds }.distinct()
        assertEquals(1, slotted.size)
        assertTrue(slotted.single() != d.eventLog[0].epochSeconds && slotted.single() != d.eventLog[1].epochSeconds)
        // Nothing from the pump: nothing listed.
        assertTrue(DisplayModelBuilder.build(null, null, now, ny, 3, false).eventLog.isEmpty())
    }

    @Test
    fun eventLogLabelsOlderDaysByDate() {
        val utc = TimeZone.of("UTC")
        val now = Instant.parse("2026-08-17T01:00:00Z")
        val snap = DashboardSnapshot(pump = PumpStatus(chartEvents = listOf(
            com.pumpdash.core.model.ChartEventMarker(Instant.parse("2026-08-15T23:30:00Z"), com.pumpdash.core.model.ChartEventType.SiteChange),
        )))
        assertEquals("8/15", DisplayModelBuilder.build(snap, null, now, utc, 3, true).eventLog.single().dayText)
    }

    @Test
    fun fmt2TrimsSensibly() {
        assertEquals("4", DisplayModelBuilder.fmt2(4.0))
        assertEquals("2.5", DisplayModelBuilder.fmt2(2.5))
        assertEquals("0.35", DisplayModelBuilder.fmt2(0.349))
        assertEquals("1.1", DisplayModelBuilder.fmt2(1.10))
    }

    // --- facade ------------------------------------------------------------------------------

    private val idToken = "h." + Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
        .encode("""{"pumperId":"P1","accountId":"A1","email":"me@x.y"}""".encodeToByteArray()) + ".s"

    private class Fake {
        var tandemProfile = """{"highGlucoseThreshold":180,"lowGlucoseThreshold":70,"pumps":[{"assignmentId":"dev-1","serialNumber":"123","modelNumber":"Mobi","lastUploadDate":"2026-08-17T11:30:00Z","maxDateOfEvents":"2026-08-17T07:25:00"}]}"""
        /** The bff profile answers 401 even after a token renewal (session really gone). */
        var tandemAuthFails = false
        /** The bff profile answers 503: Tandem is down, the session is fine. */
        var tandemDown = false
        val paths = mutableListOf<String>()
        var renewals = 0
        var sessionCookie: String? = null
        var sessions: TandemSessionStore? = null
        var dexcomAuthFails = false
        var dexcomDown = false
        var dexcomReadings = "[]"
    }

    private fun shareDate(t: Instant) = "Date(${t.toEpochMilliseconds()})"

    private fun stack(fake: Fake, now: () -> Instant, signedIn: Boolean = true): Pair<PumpDashStack, InMemorySnapshotStore> {
        val http = HttpClient(MockEngine { req ->
            val path = req.url.encodedPath
            fake.paths += path
            when {
                path.endsWith("AuthenticatePublisherAccount") ->
                    if (fake.dexcomAuthFails) respond("""{"Code":"AccountPasswordInvalid","Message":"bad"}""", HttpStatusCode.InternalServerError)
                    else respond("\"acct\"", HttpStatusCode.OK)
                path.endsWith("LoginPublisherAccountById") -> respond("\"sess\"", HttpStatusCode.OK)
                path.contains("ReadPublisherLatestGlucoseValues") ->
                    if (fake.dexcomDown) respond("down", HttpStatusCode.ServiceUnavailable)
                    else respond(fake.dexcomReadings, HttpStatusCode.OK)
                path.endsWith("/connect/authorize") ->
                    if (req.headers[HttpHeaders.Cookie].orEmpty().contains("idsrv.session=live")) respond("", HttpStatusCode.Found,
                        headersOf(HttpHeaders.Location, "${TandemRegion.US.redirectUri}?code=C9&state=${req.url.parameters["state"]}"))
                    else respond("<html>sign in</html>", HttpStatusCode.OK)
                path.endsWith("/connect/token") -> {
                    fake.renewals += 1
                    respond("""{"access_token":"tok-renewed","expires_in":1800,"id_token":"$idToken"}""", HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "application/json"))
                }
                path.contains("/bff/pumper/") -> when {
                    fake.tandemAuthFails -> respond("""{"detail":"blocked"}""", HttpStatusCode.Unauthorized)
                    fake.tandemDown -> respond("down", HttpStatusCode.ServiceUnavailable)
                    else -> respond(fake.tandemProfile, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
                path.contains("/bff/pump-logs/") -> respond("""{"events":[],"clockChanges":[]}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                else -> respond("nope", HttpStatusCode.NotFound)
            }
        })
        val tokens = InMemoryTokenStore(
            if (signedIn) TokenSet("tok", if (fake.sessionCookie != null) null else "ref", idToken = idToken, expiresAt = T0 + 2.hours, issuedAt = T0) else null,
        )
        val sessions = TandemSessionStore(InMemorySecretStore())
        val tandem = TandemStack(TandemRegion.US, tokens, http, "PumpDash/test", zone, now, sessions)
        fake.sessions = sessions
        val snapshots = InMemorySnapshotStore()
        val stack = PumpDashStack(tandem, snapshots, InMemorySecretStore(), http, "PumpDash/test", now)
        return stack to snapshots
    }

    // --- Dexcom Share ------------------------------------------------------------------------

    @Test
    fun dexcomReadingsBecomeTheGlucoseWithinAMinuteOfTheSensor() = runTest {
        val now = T0
        val fake = Fake()
        fake.dexcomReadings = """[{"WT":"${shareDate(T0 - 1.minutes)}","Value":142,"Trend":"Flat"},{"WT":"${shareDate(T0 - 6.minutes)}","Value":138,"Trend":"Flat"}]"""
        val (stack, snapshots) = stack(fake, { now })
        assertFalse(stack.hasDexcom())
        stack.setDexcomCredentials("me@x.y", "pw", "US")
        assertTrue(stack.hasDexcom())
        assertEquals("me@x.y", stack.dexcomUsername())

        val d = stack.refresh(force = true)
        assertEquals("142", d.glucoseText)
        assertEquals("Cgm", d.glucoseSource)
        assertTrue(d.cgmConfigured)
        assertEquals("just now", d.cgmCheckedText)
        assertEquals(142, snapshots.current!!.current!!.value)
        // The pump side is unchanged: Tandem was checked too.
        assertEquals("just now", d.pumpCheckedText)
        assertTrue(stack.problems.isEmpty(), stack.problems.toString())
    }

    @Test
    fun aRefusedDexcomSignInKeepsNothing() = runTest {
        val fake = Fake().apply { dexcomAuthFails = true }
        val (stack, _) = stack(fake, { T0 })
        var refused = false
        try { stack.setDexcomCredentials("me", "wrong", "US") } catch (_: com.pumpdash.core.dexcom.DexcomAuthException) { refused = true }
        assertTrue(refused)
        assertFalse(stack.hasDexcom())
        assertNull(stack.dexcomUsername())
    }

    @Test
    fun openingTheAppPollsBothSourcesUnlessJustPolled() = runTest {
        var now = T0
        val fake = Fake()
        fake.dexcomReadings = """[{"WT":"${shareDate(T0 - 1.minutes)}","Value":120,"Trend":"Flat"}]"""
        val (stack, _) = stack(fake, { now })
        stack.setDexcomCredentials("me@x.y", "pw", "US")
        stack.refresh(force = true)
        val after = fake.paths.size
        now += 10.seconds
        stack.refreshOnOpen()
        assertEquals(after, fake.paths.size)
        now += 2.minutes
        stack.refreshOnOpen()
        assertEquals(2, fake.paths.count { it.contains("ReadPublisherLatestGlucoseValues") })
        assertEquals(2, fake.paths.count { it.contains("/bff/pumper/") })
    }

    @Test
    fun dexcomDownLeavesThePumpDataLive() = runTest {
        val now = T0
        val fake = Fake()
        val (stack, _) = stack(fake, { now })
        fake.dexcomReadings = """[{"WT":"${shareDate(T0 - 1.minutes)}","Value":120,"Trend":"Flat"}]"""
        stack.setDexcomCredentials("me@x.y", "pw", "US")
        fake.dexcomDown = true
        val d = stack.refresh(force = true)
        assertTrue(stack.problems.any { it.startsWith("Dexcom") }, stack.problems.toString())
        // Tandem answered: its values are not marked "not connected" because Dexcom failed.
        assertEquals("Connected", d.connection)
        assertFalse(stack.dexcomNeedsSignIn)
    }

    @Test
    fun signingOutOfDexcomAndDeletingAllDataForgetIt() = runTest {
        val fake = Fake()
        fake.dexcomReadings = """[{"WT":"${shareDate(T0 - 1.minutes)}","Value":142,"Trend":"Flat"}]"""
        val (stack, snapshots) = stack(fake, { T0 })
        stack.setDexcomCredentials("me@x.y", "pw", "US")
        stack.refresh(force = true)
        stack.clearDexcom()
        assertFalse(stack.hasDexcom())
        assertFalse(stack.display().cgmConfigured)

        stack.setDexcomCredentials("me@x.y", "pw", "US")
        stack.clearAllData()
        assertFalse(stack.hasDexcom())
        assertNull(snapshots.current)
    }

    @Test
    fun facadeRefreshesTandemAndPersistsSnapshot() = runTest {
        var now = T0
        val fake = Fake()
        val (stack, snapshots) = stack(fake, { now })

        val d = stack.refresh(force = true)
        assertEquals("30m ago", d.lastUploadText)
        assertTrue(d.pumpConfigured)
        // Sugarmate is taken as linked from the start: 5-minute limits before any gap is learned,
        // so an upload 30 minutes old already counts as missed uploads.
        assertTrue(stack.fiveMinuteUploadsConfirmed)
        assertEquals("FiveMinute", d.pumpUploadMode)
        assertFalse(d.pumpUploadsHourly)
        assertTrue(d.tandemUpdatesMissed)
        assertEquals("just now", d.checkedText)
        assertTrue(stack.problems.isEmpty(), stack.problems.toString())
        assertNotNull(snapshots.current)
        assertTrue(stack.nextPollEpochSeconds() > T0.epochSeconds)

        // A second refresh right away is refused by the policy and hits no network.
        val before = fake.paths.size
        now += 1.minutes
        stack.refresh(force = false)
        assertEquals(before, fake.paths.size)
    }

    @Test
    fun displayKeepsTheChosenWindowWithoutTouchingTheNetwork() = runTest {
        val now = T0
        val fake = Fake()
        val (stack, _) = stack(fake, { now })
        stack.refresh(force = true)
        val before = fake.paths.size

        val three = stack.display()
        val day = stack.display(windowHours = 24)
        assertEquals(3, three.windowHours)
        assertEquals(24, day.windowHours)
        assertEquals((now - 3.hours).epochSeconds, three.chartStartEpochSeconds)
        assertEquals((now - 24.hours).epochSeconds, day.chartStartEpochSeconds)
        // Only the window differs: every reading and pump value is the same text.
        assertEquals(three.glucoseText, day.glucoseText)
        assertEquals(three.readingAgeText, day.readingAgeText)
        assertEquals(three.averageText, day.averageText)
        assertEquals(three.pumpDataText, day.pumpDataText)
        assertEquals(three.pumpConfigured, day.pumpConfigured)
        assertEquals(three.chartPoints, stack.display(windowHours = 3).chartPoints)
        assertEquals(24, stack.displayWindow(24).windowHours)
        // No request of any kind.
        assertEquals(before, fake.paths.size)
    }

    @Test
    fun openingTheAppForcesTandemUnlessJustPolled() = runTest {
        var now = T0
        val fake = Fake()
        val (stack, _) = stack(fake, { now })
        stack.refresh(force = true)
        val after = fake.paths.size

        // 20 s later: nothing new can exist; opening the app is free.
        now += 20.seconds
        stack.refreshOnOpen()
        assertEquals(after, fake.paths.size)

        // 2 minutes later: the schedule says wait, but the user is looking, so Tandem is polled.
        now += 2.minutes
        stack.refreshOnOpen()
        assertEquals(2, fake.paths.count { it.contains("/bff/pumper/") })
    }

    @Test
    fun theBackgroundLoopAndAnAppOpenAtOnceReachTandemOnce() = runTest {
        var now = T0
        val fake = Fake()
        val (stack, _) = stack(fake, { now })
        stack.refresh(force = true)
        // Opening within 2 minutes shows what is held.
        now += 100.seconds
        stack.refreshOnOpen()
        assertEquals(1, fake.paths.count { it.contains("/bff/pumper/") })
        // Back after a while: the loop restarts and the open fires together.
        now += 10.minutes
        kotlinx.coroutines.coroutineScope {
            launch { stack.refresh(force = false) }
            launch { stack.refreshOnOpen() }
        }
        assertEquals(2, fake.paths.count { it.contains("/bff/pumper/") })
    }

    @Test
    fun tandemStaysSignedInPastTheThirtyMinuteToken() = runTest {
        var now = T0
        val fake = Fake().apply { sessionCookie = "idsrv.session=live" }
        val (stack, _) = stack(fake, { now })
        fake.sessions!!.save(TandemSession.fromCookieHeaders(mapOf(TandemRegion.US.authorizeEndpoint to fake.sessionCookie!!), T0))
        stack.refresh(force = true)
        // Hours later the access token has long lapsed; the saved session renews it with nobody signing in.
        now += 3.hours
        stack.refresh(force = true)
        assertEquals(1, fake.renewals)
        assertFalse(stack.tandemNeedsSignIn)
        assertTrue(stack.problems.isEmpty(), stack.problems.toString())
        assertTrue(stack.tandem.keepsSession())
    }

    @Test
    fun aLapsedSessionWithAStoredSignInStaysLapsedAcrossBackToBackRefreshes() = runTest {
        var now = T0
        val fake = Fake().apply { sessionCookie = "idsrv.session=ended" }
        val (stack, _) = stack(fake, { now })
        fake.sessions!!.save(TandemSession.fromCookieHeaders(mapOf(TandemRegion.US.authorizeEndpoint to fake.sessionCookie!!), T0))
        stack.tandem.saveCredentials("me@x.y", "pw")
        assertTrue(stack.refresh(force = true).pumpConfigured)

        // Hours later the token has expired and Tandem has ended the session,
        // so renewal fails.
        now += 3.hours
        stack.refresh(force = true)
        assertTrue(stack.tandemNeedsSignIn)
        // Opening the app runs a second refresh straight after. It must not
        // read the missing token as a sign-out.
        stack.refreshOnOpen()
        assertTrue(stack.tandemNeedsSignIn)
        assertTrue(stack.problems.isEmpty(), stack.problems.toString())
        assertFalse(stack.tandem.isSignedIn())
        assertTrue(stack.tandem.hasAccount())
        // The last pump data stays on screen while the app signs back in.
        assertTrue(stack.display().pumpConfigured)

        // A real sign-out forgets the stored sign-in and the pump data.
        stack.tandem.signOut()
        assertFalse(stack.refresh(force = true).pumpConfigured)
        assertFalse(stack.tandemNeedsSignIn)
        assertFalse(stack.tandem.hasAccount())
    }

    @Test
    fun checkTimeMovesOnlyWhenTandemAnswers() = runTest {
        var now = T0
        val fake = Fake()
        val (stack, _) = stack(fake, { now })
        // Sugarmate linked: 5-minute limits, so 20 minutes without an answer is late.
        stack.fiveMinuteUploadsConfirmed = true
        val first = stack.refresh(force = true)
        assertEquals("FiveMinute", first.pumpUploadMode)
        assertEquals("just now", first.pumpCheckedText)
        assertEquals("just now", first.checkedText)
        assertEquals(Freshness.FRESH, first.checkFreshness)

        // Twenty minutes on, Tandem is down: the refresh runs and the snapshot
        // says "just now", but the check time does not move.
        now += 20.minutes
        fake.tandemDown = true
        val second = stack.refresh(force = true)
        assertEquals("Updated just now", second.updatedText)
        assertEquals("20m ago", second.pumpCheckedText)
        assertEquals("20 minutes ago", second.checkedText)
        assertEquals(Freshness.DELAYED, second.checkFreshness)
        assertTrue(stack.problems.any { it.startsWith("Tandem") }, stack.problems.toString())

        // Without any refresh the age keeps counting.
        now += 16.minutes
        val idle = stack.display()
        assertEquals("36 minutes ago", idle.checkedText)
    }

    @Test
    fun facadeWorksWithSignedOutTandem() = runTest {
        val (stack, _) = stack(Fake(), { T0 }, signedIn = false)
        val d = stack.refresh(force = true)
        assertEquals("---", d.glucoseText)
        assertEquals("Disconnected", d.connection)
        assertFalse(stack.tandemNeedsSignIn)
        assertTrue(stack.problems.isEmpty())
    }

    @Test
    fun facadeLoadsCachedSnapshotBeforeNetwork() = runTest {
        val (stack, snapshots) = stack(Fake(), { T0 })
        val feed = readings(100, 105, 110)
        snapshots.current = DashboardSnapshot(feed.last(), feed, status = ConnectionStatus.Connected, updatedAt = T0 - 2.minutes)
        val d = stack.loadCached()
        assertEquals("110", d.glucoseText)
        assertEquals("Updated 2 minutes ago", d.updatedText)
    }

    // --- regression: data lifecycle and auth (audit fixes C1, H1) ---------------

    @Test
    fun signingOutOfTandemDropsPumpDataOnTheNextRefresh() = runTest {
        var now = T0
        val fake = Fake()
        val (stack, snapshots) = stack(fake, { now })
        val before = stack.refresh(force = true)
        assertTrue(before.pumpConfigured)
        assertNotNull(snapshots.current)

        stack.tandem.signOut()
        now += 1.minutes
        val after = stack.refresh(force = true)
        // No pump data survives a sign-out, on screen or in the saved snapshot.
        assertFalse(after.pumpConfigured)
        assertEquals("---", after.iobText)
        assertNull(snapshots.current!!.pump.lastUploadTime)
    }

    @Test
    fun clearAllDataWipesEveryTraceOfTheUser() = runTest {
        val fake = Fake()
        val (stack, snapshots) = stack(fake, { T0 })
        stack.refresh(force = true)
        assertNotNull(snapshots.current)

        stack.clearAllData()
        assertNull(snapshots.current)
        assertFalse(stack.tandem.isSignedIn())
        val d = stack.display()
        assertEquals("---", d.glucoseText)
        assertFalse(d.pumpConfigured)
        assertEquals("", d.checkedText)
        assertTrue(stack.problems.isEmpty())
    }

    @Test
    fun aPersistent401AfterRenewalAsksForTandemSignIn() = runTest {
        val fake = Fake().apply { tandemAuthFails = true }
        val (stack, _) = stack(fake, { T0 })
        stack.refresh(force = true)
        // The 401 survived the client's one forced renewal, so the session is
        // gone: prompt for sign-in rather than polling on silently.
        assertTrue(stack.tandemNeedsSignIn)
        // Home's sign-in banner covers it, so no problem line too.
        assertTrue(stack.problems.isEmpty(), stack.problems.toString())
        assertEquals("Tandem sign-in needed", stack.display().alertText)
        // The renewal was attempted (one /connect/token call), then it gave up.
        assertTrue(fake.renewals >= 1)
    }

    // --- Demo Mode ---------------------------------------------------------------------------

    @Test
    fun demoModeNeverTouchesTheNetworkOrTheSnapshotFile() = runTest {
        var now = T0
        val fake = Fake()
        val (stack, snapshots) = stack(fake, { now })
        stack.refresh(force = true)
        val saved = snapshots.current
        assertNotNull(saved)
        val requests = fake.paths.size

        stack.demoMode = true
        now += 20.minutes
        val models = listOf(
            stack.refresh(force = true),
            stack.refreshOnOpen(),
            stack.refresh(force = false),
            stack.display(),
            stack.display(windowHours = 12),
            stack.displayWindow(24),
        )

        assertEquals(requests, fake.paths.size, "Demo Mode made a request: ${fake.paths.drop(requests)}")
        assertEquals(saved, snapshots.current, "Demo Mode wrote the snapshot file")
        assertTrue(models.all { it.isDemo })
        assertEquals(24, models.last().windowHours)
        assertEquals(0L, stack.nextPollEpochSeconds())
        assertTrue(models.first().disclaimer.startsWith("Demo Mode"))
    }

    @Test
    fun demoModeHidesAccountProblemsAndTurningItOffRestoresTheRealDashboard() = runTest {
        val now = T0
        val fake = Fake().apply { tandemAuthFails = true }
        val (stack, snapshots) = stack(fake, { now })
        val feed = readings(100, 105, 110)
        snapshots.current = DashboardSnapshot(feed.last(), feed, status = ConnectionStatus.Connected, updatedAt = T0 - 2.minutes)
        stack.loadCached()
        stack.refresh(force = true)
        assertTrue(stack.tandemNeedsSignIn)
        val realBefore = stack.display()

        stack.demoMode = true
        assertFalse(stack.tandemNeedsSignIn)
        assertTrue(stack.problems.isEmpty())
        val demo = stack.display()
        assertTrue(demo.isDemo)
        assertEquals("", demo.alertText)
        assertTrue(demo.pumpConfigured)

        // Off again: the real account state and readings are exactly as they were.
        stack.demoMode = false
        assertTrue(stack.tandemNeedsSignIn)
        val real = stack.display()
        assertFalse(real.isDemo)
        assertEquals(realBefore.glucoseText, real.glucoseText)
        assertEquals("Tandem sign-in needed", real.alertText)
        assertEquals(DisplayModelBuilder.DISCLAIMER, real.disclaimer)
    }

    @Test
    fun demoModeWorksWithNothingConnected() = runTest {
        val fake = Fake()
        val (stack, snapshots) = stack(fake, { T0 }, signedIn = false)
        stack.demoMode = true
        stack.loadCached()
        val d = stack.refresh(force = true)
        assertTrue(d.isDemo)
        assertTrue(d.glucoseText.toIntOrNull() != null, d.glucoseText)
        assertTrue(fake.paths.isEmpty(), fake.paths.toString())
        assertNull(snapshots.current)
    }

    @Test
    fun deletingAllDataInDemoModeKeepsDemoOnAndErasesTheRealData() = runTest {
        val fake = Fake()
        val (stack, snapshots) = stack(fake, { T0 })
        stack.refresh(force = true)
        stack.demoMode = true
        stack.clearAllData()
        assertTrue(stack.display().isDemo)
        assertNull(snapshots.current)
        assertFalse(stack.tandem.isSignedIn())
        stack.demoMode = false
        assertEquals("---", stack.display().glucoseText)
    }
}
