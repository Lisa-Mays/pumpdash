package com.pumpdash.core

import com.pumpdash.core.auth.InMemorySecretStore
import com.pumpdash.core.auth.InMemoryTokenStore
import com.pumpdash.core.auth.TokenSet
import com.pumpdash.core.dashboard.DashboardEngine
import com.pumpdash.core.dashboard.DisplayModelBuilder
import com.pumpdash.core.dashboard.InMemorySnapshotStore
import com.pumpdash.core.dashboard.PumpDashStack
import com.pumpdash.core.dexcom.DexcomAuthException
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
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
            batteryPercent = 15, insulinRemaining = 8.4, lastUploadTime = now - 26.minutes,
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
        assertEquals("26m ago", d.lastUploadText)
        assertEquals("Ok", d.lastUploadLevel)
        // No snapshot time from the pump: its data age falls back to the upload.
        assertEquals("26m ago", d.pumpDataText)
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
        val d = DisplayModelBuilder.build(snap, engine.lastTrend, now, zone, 3, false, alert = "Dexcom sign-in rejected")
        assertEquals("116", d.glucoseText)
        assertTrue(d.readingIsStale)
        assertEquals("2 minutes ago · not connected", d.readingAgeText)
        assertEquals("", d.summaryText)
        assertEquals("Dexcom sign-in rejected", d.alertText)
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
    fun fmt2TrimsSensibly() {
        assertEquals("4", DisplayModelBuilder.fmt2(4.0))
        assertEquals("2.5", DisplayModelBuilder.fmt2(2.5))
        assertEquals("0.35", DisplayModelBuilder.fmt2(0.349))
        assertEquals("1.1", DisplayModelBuilder.fmt2(1.10))
    }

    // --- facade ------------------------------------------------------------------------------

    private val idToken = "h." + Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
        .encode("""{"pumperId":"P1","accountId":"A1","email":"me@x.y"}""".encodeToByteArray()) + ".s"

    private fun shareDate(t: Instant) = "Date(${t.toEpochMilliseconds()})"

    private class Fake {
        var dexcomAuthFails = false
        var dexcomReadings = "[]"
        var tandemProfile = """{"highGlucoseThreshold":180,"lowGlucoseThreshold":70,"pumps":[{"assignmentId":"dev-1","serialNumber":"123","modelNumber":"Mobi","lastUploadDate":"2026-08-17T11:30:00Z","maxDateOfEvents":"2026-08-17T07:25:00"}]}"""
        val paths = mutableListOf<String>()
        var renewals = 0
        var sessionCookie: String? = null
        var sessions: TandemSessionStore? = null
    }

    private fun stack(fake: Fake, now: () -> Instant, signedIn: Boolean = true): Pair<PumpDashStack, InMemorySnapshotStore> {
        val http = HttpClient(MockEngine { req ->
            val path = req.url.encodedPath
            fake.paths += path
            when {
                path.endsWith("AuthenticatePublisherAccount") ->
                    if (fake.dexcomAuthFails) respond("""{"Code":"AccountPasswordInvalid","Message":"bad"}""", HttpStatusCode.InternalServerError)
                    else respond("\"acct\"", HttpStatusCode.OK)
                path.endsWith("LoginPublisherAccountById") -> respond("\"sess\"", HttpStatusCode.OK)
                path.contains("ReadPublisherLatestGlucoseValues") -> respond(fake.dexcomReadings, HttpStatusCode.OK)
                path.endsWith("/connect/authorize") ->
                    if (req.headers[HttpHeaders.Cookie].orEmpty().contains("idsrv.session=live")) respond("", HttpStatusCode.Found,
                        headersOf(HttpHeaders.Location, "${TandemRegion.US.redirectUri}?code=C9&state=${req.url.parameters["state"]}"))
                    else respond("<html>sign in</html>", HttpStatusCode.OK)
                path.endsWith("/connect/token") -> {
                    fake.renewals += 1
                    respond("""{"access_token":"tok-renewed","expires_in":1800,"id_token":"$idToken"}""", HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "application/json"))
                }
                path.contains("/bff/pumper/") -> respond(fake.tandemProfile, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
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

    @Test
    fun facadeRefreshesBothSourcesAndPersistsSnapshot() = runTest {
        var now = T0
        val fake = Fake()
        fake.dexcomReadings = """[{"WT":"${shareDate(T0 - 2.minutes)}","Value":142,"Trend":"Flat"},{"WT":"${shareDate(T0 - 7.minutes)}","Value":138,"Trend":"Flat"}]"""
        val (stack, snapshots) = stack(fake, { now })
        assertFalse(stack.hasDexcom())
        stack.setDexcomCredentials("me@x.y", "pw", "US")
        assertTrue(stack.hasDexcom())
        assertEquals("me@x.y", stack.dexcomUsername())

        val d = stack.refresh(force = true)
        assertEquals("142", d.glucoseText)
        assertEquals("Cgm", d.glucoseSource)
        assertEquals("30m ago", d.lastUploadText)
        assertTrue(d.pumpConfigured)
        assertTrue(stack.problems.isEmpty(), stack.problems.toString())
        assertNotNull(snapshots.current)
        assertEquals(142, snapshots.current!!.current!!.value)
        assertTrue(stack.nextPollEpochSeconds() > T0.epochSeconds)

        // A second refresh right away is refused by both policies and hits no network.
        val before = fake.paths.size
        now += 1.minutes
        stack.refresh(force = false)
        assertEquals(before, fake.paths.size)
    }

    @Test
    fun openingTheAppForcesBothSourcesUnlessJustPolled() = runTest {
        var now = T0
        val fake = Fake()
        fake.dexcomReadings = """[{"WT":"${shareDate(T0 - 1.minutes)}","Value":120,"Trend":"Flat"}]"""
        val (stack, _) = stack(fake, { now })
        stack.setDexcomCredentials("me@x.y", "pw", "US")
        stack.refresh(force = true)
        val after = fake.paths.size

        // 20 s later: nothing new can exist; opening the app is free.
        now += 20.seconds
        stack.refreshOnOpen()
        assertEquals(after, fake.paths.size)

        // 2 minutes later: the schedule says wait, but the user is looking, so both poll.
        now += 2.minutes
        stack.refreshOnOpen()
        val dexReads = fake.paths.count { it.contains("ReadPublisherLatestGlucoseValues") }
        val tandemMeta = fake.paths.count { it.contains("/bff/pumper/") }
        assertEquals(2, dexReads)
        assertEquals(2, tandemMeta)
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
    fun facadeRejectsBadDexcomCredentialsAndStoresNothing() = runTest {
        val fake = Fake().apply { dexcomAuthFails = true }
        val (stack, _) = stack(fake, { T0 })
        assertFailsWith<DexcomAuthException> { stack.setDexcomCredentials("me", "wrong", "US") }
        assertFalse(stack.hasDexcom())
    }

    @Test
    fun facadeWorksWithPumpOnlyAndSignedOutTandem() = runTest {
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
}
