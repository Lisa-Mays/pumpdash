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
        assertEquals("2d 2h ago", d.siteAgeText)
        assertEquals(8, d.chartPoints.size)
        assertEquals("118", d.averageText)
        assertEquals("100", d.timeInRangeText)
        assertEquals("Connected", d.connection)
        assertEquals("Updated just now", d.updatedText)
        assertFalse(d.snapshotIsStale)
        assertTrue(d.disclaimer.contains("Not a medical device"))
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
        var tandemMetadata = """[{"tconnectDeviceId":"dev-1","serialNumber":"123","modelNumber":"Mobi","lastUpload":"2026-08-17T11:30:00Z"}]"""
        val paths = mutableListOf<String>()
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
                path.endsWith("/pumpeventmetadata") -> respond(fake.tandemMetadata, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                path.contains("/pumpevents/") -> respond("\"\"", HttpStatusCode.OK)
                else -> respond("nope", HttpStatusCode.NotFound)
            }
        })
        val tokens = InMemoryTokenStore(if (signedIn) TokenSet("tok", "ref", idToken = idToken, expiresAt = T0 + 2.hours, issuedAt = T0) else null)
        val tandem = TandemStack(TandemRegion.US, tokens, http, "PumpDash/test", zone, now)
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
        val tandemMeta = fake.paths.count { it.endsWith("/pumpeventmetadata") }
        assertEquals(2, dexReads)
        assertEquals(2, tandemMeta)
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
