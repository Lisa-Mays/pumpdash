package com.pumpdash.core

import com.pumpdash.core.auth.InMemoryTokenStore
import com.pumpdash.core.auth.TokenSet
import com.pumpdash.core.net.PollingConfig
import com.pumpdash.core.net.PollingPolicy
import com.pumpdash.core.net.PollingState
import com.pumpdash.core.tandem.StateCache
import com.pumpdash.core.tandem.TandemApiException
import com.pumpdash.core.tandem.TandemAuth
import com.pumpdash.core.tandem.TandemRegion
import com.pumpdash.core.tandem.TandemSourceClient
import com.pumpdash.core.tandem.TandemSourceProvider
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The bff client and the incremental event cache against a fake Source that
 * behaves the way the live service does: pump-logs rejects an eventIds
 * parameter and filters its date bounds on naive pump-local time. Ported from
 * test_tandem_client.py and test_poller.py.
 */
class TandemSourceProviderTest {

    private val zone = TimeZone.of("America/New_York")
    private var now: Instant = T0 // 2026-08-17T12:00Z = 08:00 New York

    private fun pumpNow(): LocalDateTime = now.toLocalDateTime(zone)

    private fun iso(t: LocalDateTime): String {
        fun p(n: Int, w: Int = 2) = n.toString().padStart(w, '0')
        return "${p(t.year, 4)}-${p(t.month.ordinal + 1)}-${p(t.day)}T${p(t.hour)}:${p(t.minute)}:${p(t.second)}"
    }

    private fun LocalDateTime.plus(d: Duration) = (toInstant(TimeZone.UTC) + d).toLocalDateTime(TimeZone.UTC)

    private class FakeSource {
        val events = ArrayList<JsonObject>()
        var seq = 1000L
        var device = "dev-1"
        var lastUpload: String? = null
        var maxDate: String? = null
        var logsStatus = HttpStatusCode.OK
        var retryAfter: String? = null
        var rejectBearer: String? = null
        /** Pump clock minus UTC; estimatedDateTime is the event's real UTC time. */
        var clockOffset: Duration = (-4).hours
        val requests = mutableListOf<HttpRequestData>()
        val logRequests get() = requests.filter { it.url.encodedPath.contains("/bff/pump-logs/") }
        val profileRequests get() = requests.filter { it.url.encodedPath.contains("/bff/pumper/") }
        val tokenRequests get() = requests.filter { it.url.encodedPath.endsWith("/connect/token") }
        val ranges get() = logRequests.map { it.url.parameters["startDate"]!! to it.url.parameters["endDate"]!! }
    }

    private fun FakeSource.add(code: Int, at: LocalDateTime, props: JsonObject = buildJsonObject {}) {
        seq += 1
        val utc = (at.toInstant(TimeZone.UTC) - clockOffset).toString()
        events += buildJsonObject {
            put("eventCode", code)
            put("pumpDateTime", iso(at))
            put("estimatedDateTime", utc)
            put("sequenceNumber", seq)
            put("deviceAssignmentId", device)
            put("eventProperties", props)
        }
        val t = iso(at)
        val m = maxDate
        if (m == null || t > m.take(19)) maxDate = t
        lastUpload = now.toString()
    }

    /** Every 5 minutes: the daily-basal snapshot, the commanded rate, a CGM reading and scanner noise. */
    private fun FakeSource.stream(from: LocalDateTime, to: LocalDateTime) {
        var t = from
        while (t < to) {
            add(81, t, buildJsonObject { put("iob", 1.0); put("dailyTotalBasal", 4.0); put("lastBasalRate", 0.7); put("liPoMV", 4000) })
            add(279, t, buildJsonObject { put("commandedRate", 700) })
            add(399, t, buildJsonObject { put("currentGlucoseDisplayValue", 140); put("glucoseValueStatus", 0) })
            add(219, t, buildJsonObject { put("currentScannerState", 1) })
            t = t.plus(5.minutes)
        }
    }

    private fun profile(f: FakeSource): String = buildJsonObject {
        put("highGlucoseThreshold", 180)
        put("lowGlucoseThreshold", 70)
        put("pumps", buildJsonArray {
            add(buildJsonObject {
                put("assignmentId", f.device)
                put("serialNumber", "123")
                put("modelNumber", "1013523")
                f.lastUpload?.let { put("lastUploadDate", it) }
                f.maxDate?.let { put("maxDateOfEvents", it) }
                put("settings", buildJsonObject {
                    put("details", buildJsonObject { put("reminders", buildJsonObject { put("siteChangeDays", 3) }) })
                })
            })
        })
    }.toString()

    private val idToken = "h." + Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
        .encode("""{"pumperId":"P1","accountId":"A1"}""".encodeToByteArray()) + ".s"

    private fun build(
        f: FakeSource,
        tokenExpiresIn: Duration = 2.hours,
        policy: PollingPolicy = PollingPolicy(PollingConfig(jitterFraction = 0.0), Random(1)),
        cache: StateCache? = null,
    ): TandemSourceProvider {
        val json = headersOf(HttpHeaders.ContentType, "application/json")
        val http = HttpClient(MockEngine { req ->
            f.requests += req
            val path = req.url.encodedPath
            val bearer = req.headers[HttpHeaders.Authorization]?.removePrefix("Bearer ")
            when {
                path.endsWith("/connect/token") ->
                    respond("""{"access_token":"tok2","refresh_token":"ref2","expires_in":3600}""", HttpStatusCode.OK, json)
                bearer == f.rejectBearer -> respond("""{"status":401}""", HttpStatusCode.Unauthorized, json)
                path.contains("/bff/pumper/") -> respond(profile(f), HttpStatusCode.OK, json)
                path.contains("/bff/pump-logs/") -> {
                    val q = req.url.parameters
                    when {
                        q["eventIds"] != null -> respond("""{"success":false,"error":{"name":"ZodError"}}""", HttpStatusCode.BadRequest, json)
                        f.logsStatus != HttpStatusCode.OK -> respond(
                            "{}", f.logsStatus,
                            f.retryAfter?.let { headersOf(HttpHeaders.RetryAfter, it) } ?: headersOf(),
                        )
                        else -> {
                            val start = q["startDate"]!!.trimEnd('Z')
                            val end = q["endDate"]!!.trimEnd('Z')
                            val served = f.events.filter { it["pumpDateTime"]!!.jsonPrimitive.content.let { t -> t >= start && t <= end } }
                            respond(buildJsonObject { put("events", JsonArray(served)); put("clockChanges", JsonArray(emptyList())) }.toString(), HttpStatusCode.OK, json)
                        }
                    }
                }
                else -> respond("not found", HttpStatusCode.NotFound)
            }
        })
        val store = InMemoryTokenStore(TokenSet("tok1", "ref1", idToken = idToken, expiresAt = T0 + tokenExpiresIn, issuedAt = T0))
        val auth = TandemAuth(TandemRegion.US, store, http, clock = { now })
        return TandemSourceProvider(
            TandemSourceClient(auth, http),
            policy = policy,
            zone = zone,
            cache = cache,
            clock = { now },
        )
    }

    private class MemoryCache : StateCache {
        var saved: JsonObject? = null
        override suspend fun load(): JsonObject? = saved
        override suspend fun save(state: JsonObject) { saved = state }
        override suspend fun clear() { saved = null }
    }

    private fun pumpPolicy() = PollingPolicy(TandemSourceProvider.PUMP_POLICY.copy(jitterFraction = 0.0), Random(1))

    // --- upload cadence ----------------------------------------------------------

    @Test
    fun fiveMinuteUploadsAreLearnedAndKeptAcrossARelaunch() = runTest {
        // Sugarmate connected with Tandem as its data source: an upload every 5 minutes.
        val f = stocked()
        val cache = MemoryCache()
        val p = build(f, policy = pumpPolicy(), cache = cache)
        p.connect()
        // the probe looks just after the next 5-minute upload, not 15 minutes out
        assertEquals(Instant.parse(f.lastUpload!!) + 5.minutes + 45.seconds, p.policy.nextPollAt())
        repeat(3) {
            now += 5.minutes
            f.stream(pumpNow().plus(-(5.minutes)), pumpNow())
            p.poll()
        }
        assertEquals(5.minutes, p.policy.learnedCadence)
        // spread not learned yet (3 gaps): the landing window opens at 5:00 - 1:30 + 0:15
        assertEquals(Instant.parse(f.lastUpload!!) + 3.minutes + 45.seconds, p.policy.nextPollAt())
        assertEquals(4, f.logRequests.size)  // one full pull, then one small pull per upload

        val relaunched = build(f, policy = pumpPolicy(), cache = cache)
        relaunched.connect()
        assertEquals(5.minutes, relaunched.policy.learnedCadence)
    }

    @Test
    fun debugSummaryListsTheRhythmOfEachEventType() = runTest {
        val p = build(stocked(), policy = pumpPolicy())
        p.connect()
        val text = p.debugEventSummary()
        // The stream logs 81, 279 and 399 every 5 minutes: 12 in the last hour, 5-minute gaps.
        assertTrue(text.contains("81 DAILY_BASAL: newest"), text)
        assertTrue(text.contains("12 in the last hour, gaps 5:00 5:00 5:00 5:00 5:00"), text)
        assertTrue(text.contains("IOB reports (event 81), newest first:"), text)
        assertTrue(text.contains("iob 1  basal 0.7 u/h  day basal 4 u"), text)
        assertTrue(text.contains("399 CGM_READING: newest"), text)
        // The scanner noise (219) is not kept, so it is not listed.
        assertFalse(text.contains("219 "), text)
    }

    @Test
    fun uploadsAreLoggedAsReceivedKeptAcrossARelaunchAndClearedOnSignOut() = runTest {
        val f = stocked()
        val cache = MemoryCache()
        val p = build(f, policy = pumpPolicy(), cache = cache)
        f.lastUpload = (now - 1.minutes).toString()
        f.maxDate = "a"
        p.connect()
        // Two more uploads 5 minutes apart, each found by a check 40 s after it, checks a minute apart between.
        for (n in 1..2) {
            repeat(4) { now += 1.minutes; p.poll() }
            f.lastUpload = (now + 20.seconds).toString()
            f.maxDate = "b$n"
            now += 1.minutes
            p.poll()
        }
        val text = p.debugEventSummary()
        assertTrue(text.startsWith("TANDEM SOURCE UPLOADS"), text)
        assertTrue(text.contains("Logged: 3 uploads"), text)
        assertTrue(text.contains("Gaps measured: 2"), text)
        assertTrue(text.contains("median 5:10, average 5:10"), text)
        assertTrue(text.contains("+0:40  gap 5:20"), text)
        assertTrue(text.contains("+0:40  gap 5:00"), text)
        assertTrue(text.contains("PUMP EVENTS"), text)

        // Saved with the state: a relaunch reads the same log.
        val again = build(f, policy = pumpPolicy(), cache = cache)
        again.connect()
        assertTrue(again.debugEventSummary().contains("Logged: 3 uploads"))

        again.reset()
        assertTrue(again.debugEventSummary().contains("No uploads logged yet"))
    }

    @Test
    fun iobAnalysisSplitsTheReportRhythmAndFindsRisesFromZero() = runTest {
        val f = FakeSource()
        val start = pumpNow().plus(-(6.hours))
        fun report(at: Duration, iob: Double) = f.add(81, start.plus(at), buildJsonObject { put("iob", iob); put("lastBasalRate", 0.4) })
        // Above 0 every 10 minutes, then 0 on the hour only.
        report(0.minutes, 0.4); report(10.minutes, 0.3); report(20.minutes, 0.1); report(30.minutes, 0.0)
        report(60.minutes, 0.0); report(120.minutes, 0.0)
        // A rise with no bolus between: Control-IQ basal only.
        f.add(279, start.plus(150.minutes), buildJsonObject { put("commandedRate", 1200) })
        report(180.minutes, 0.2)
        report(190.minutes, 0.0); report(240.minutes, 0.0)
        // A rise that a bolus explains.
        f.add(20, start.plus(250.minutes), buildJsonObject { put("iob", 1.5); put("insulinDelivered", 1.5) })
        report(260.minutes, 1.4)
        f.renumber()
        val p = build(f, policy = pumpPolicy())
        p.connect()
        val text = p.debugEventSummary()
        assertTrue(text.contains("IOB ANALYSIS (every event held)"), text)
        assertTrue(text.contains("IOB reports (event 81): 10"), text)
        assertTrue(text.contains("gap to the next report when IOB was above 0: 10 min x4"), text)
        assertTrue(text.contains("gap to the next report when IOB was 0: 60 min x2, 30 min x1, 50 min x1, 20 min x1"), text)
        assertTrue(text.contains("IOB rising from 0: 2 times. With a bolus before the next report: 1. With no bolus: 1"), text)
        assertTrue(text.contains("iob 0 then") && text.contains("iob 0.2, Control-IQ basal 1.2 to 1.2 u/h"), text)
    }

    /** A stocked account: 13 days of stream, a sensor session 9 days back, a fill 2 days back. */
    private fun stocked(): FakeSource = FakeSource().apply {
        stream(pumpNow().plus(-(13.days)), pumpNow().plus(-(30.minutes)))
        add(394, pumpNow().plus(-(9.days)), buildJsonObject { put("cgmTimestamp", 1) })
        add(33, pumpNow().plus(-(2.days)), buildJsonObject { put("insulinVolume", 180) })
        renumber()
    }

    /** Pump sequence numbers follow pump time; renumber in time order. */
    private fun FakeSource.renumber() {
        val sorted = events.sortedWith(compareBy<JsonObject>({ it["pumpDateTime"]!!.jsonPrimitive.content }, { it["sequenceNumber"]!!.jsonPrimitive.content.toLong() }))
        events.clear()
        sorted.forEachIndexed { i, e ->
            events += JsonObject(e + ("sequenceNumber" to kotlinx.serialization.json.JsonPrimitive(1001L + i)))
        }
        seq = 1000L + sorted.size
    }

    private fun lookbackDate() = (now - 12.days).toLocalDateTime(TimeZone.UTC).date.toString()

    // --- profile and first pull -----------------------------------------------

    @Test
    fun connectReadsTheProfileThenOneFullPullReachingBackForSensorSessions() = runTest {
        val f = stocked()
        val p = build(f)
        val state = p.connect()!!
        assertEquals(1, f.profileRequests.size)
        assertEquals(1, f.logRequests.size)
        val q = f.logRequests[0].url.parameters
        assertEquals(null, q["eventIds"])
        assertEquals("P1", q["pumperId"])
        assertEquals("${lookbackDate()}T00:00:00Z", q["startDate"])
        assertEquals("2026-08-18T23:59:59Z", q["endDate"])
        assertTrue(f.logRequests[0].url.encodedPath.endsWith("/pump-logs/dev-1"))
        assertEquals("PumpDash/1.0", f.logRequests[0].headers[HttpHeaders.UserAgent])

        // Scanner noise (219) is filtered out; the 9-day-old session start survives the 7-day window.
        val i = p.interpretation(state)
        assertNotNull(i.status.cgmSessionStart)
        assertTrue((state["events"] as JsonArray).none { (it as JsonObject)["eventCode"]!!.jsonPrimitive.content == "219" })
        assertEquals(3, i.status.siteChangeDays)
        assertEquals(180, i.status.highThreshold)
        assertEquals(now, p.estimate(state).lastUploadTime)
        assertEquals(PollingState.Active, p.policy.state)
    }

    @Test
    fun pollWithoutNewEventsTouchesOnlyTheProfile() = runTest {
        val f = stocked()
        val p = build(f)
        p.connect()
        now += 15.minutes
        p.poll()
        now += 15.minutes
        p.poll()
        assertEquals(1, f.logRequests.size)
        assertEquals(3, f.profileRequests.size)
    }

    // --- incremental cache -----------------------------------------------------

    @Test
    fun incrementalPullMatchesAFullPull() = runTest {
        val f = stocked()
        val p = build(f)
        p.connect()
        val newestCached = LocalDateTime.parse(f.events.last()["pumpDateTime"]!!.jsonPrimitive.content)

        now += 1.hours
        val mark = f.events.size
        f.stream(pumpNow().plus(-(90.minutes)), pumpNow().plus(-(30.minutes)))
        f.add(20, pumpNow().plus(-(40.minutes)), buildJsonObject { put("bolusId", 7); put("insulinDelivered", 1.5); put("completionStatus", 3) })
        val incremental = p.poll()

        assertEquals(2, f.logRequests.size)
        assertEquals(iso(newestCached.plus(-(2.hours))) + "Z", f.ranges[1].first)
        val served = f.events.count { it["pumpDateTime"]!!.jsonPrimitive.content.let { t -> t >= f.ranges[1].first.trimEnd('Z') } }
        assertTrue(served < f.events.size / 20, "incremental served $served of ${f.events.size}")
        assertTrue(f.events.size > mark)

        val full = build(f).also { it.connect() }.cachedState()!!
        fun keys(s: JsonObject) = (s["events"] as JsonArray).map { (it as JsonObject)["sequenceNumber"]!!.jsonPrimitive.content }.sorted()
        assertEquals(keys(full), keys(incremental))
    }

    @Test
    fun nothingNewRightAfterAFullPullDoesNotRepeatIt() = runTest {
        val f = stocked()
        val p = build(f)
        p.connect()
        now += 5.minutes
        f.maxDate = f.maxDate + ".000" // the profile moved, the log did not
        p.poll()
        assertEquals(2, f.logRequests.size) // incremental only
        assertTrue(f.ranges[1].first > lookbackDate())
    }

    @Test
    fun nothingNewWithAStaleCacheResyncs() = runTest {
        val f = stocked()
        val p = build(f)
        p.connect()
        now += TandemSourceProvider.MIN_FULL_PULL_GAP + 1.minutes
        f.maxDate = f.maxDate + ".000"
        p.poll()
        assertEquals(3, f.logRequests.size)
        assertEquals("${lookbackDate()}T00:00:00Z", f.ranges[2].first)
    }

    @Test
    fun pumpClockChangeEventResyncsAtOnce() = runTest {
        val f = stocked()
        val p = build(f)
        p.connect()
        now += 1.hours
        f.stream(pumpNow().plus(-(60.minutes)), pumpNow().plus(-(30.minutes)))
        f.add(13, pumpNow().plus(-(35.minutes)), buildJsonObject { put("timePrior", 1); put("timeAfter", 2) })
        p.poll()
        assertEquals(3, f.logRequests.size)
        assertEquals("${lookbackDate()}T00:00:00Z", f.ranges[2].first)
    }

    @Test
    fun pumpClockSetBackKeepsEventsLoggedBeforeTheWindow() = runTest {
        // Travel west: the pump is set back 3 h. The first events on the new
        // clock fall before the incremental window, which is anchored on the old clock.
        val f = FakeSource()
        val t = pumpNow().plus(-(1.hours))
        f.stream(t.plus(-(3.days)), t)
        f.add(33, t.plus(-(1.days)), buildJsonObject { put("insulinVolume", 200) })
        f.renumber()
        val p = build(f)
        p.connect()

        f.clockOffset = (-7).hours
        val newClock = t.plus(-(3.hours)).plus(10.minutes)
        f.add(13, newClock, buildJsonObject { put("timePrior", 1); put("timeAfter", 2) })
        f.add(64, newClock.plus(19.minutes), buildJsonObject { put("bolusId", 77); put("carbAmount", 60) })
        f.add(20, newClock.plus(20.minutes), buildJsonObject { put("bolusId", 77); put("insulinDelivered", 5.0); put("completionStatus", 3) })
        f.stream(newClock.plus(25.minutes), newClock.plus(80.minutes))
        // The new clock is still behind the old maximum; the profile shows the upload anyway.
        f.maxDate = f.maxDate + ".000"
        now += 5.minutes
        val s = p.poll()
        val i = p.interpretation(s)
        assertEquals(5.0, i.lastBolus?.units)
        val fresh = build(f).also { it.connect() }
        assertEquals(fresh.interpretation(fresh.cachedState()!!).status.insulinRemaining, i.status.insulinRemaining)
    }

    @Test
    fun pumpChangeForcesAFullPull() = runTest {
        val f = stocked()
        val p = build(f)
        p.connect()
        now += 1.hours
        f.device = "dev-2"
        f.stream(pumpNow().plus(-(30.minutes)), pumpNow())
        p.poll()
        assertEquals("${lookbackDate()}T00:00:00Z", f.ranges[1].first)
        assertTrue(f.logRequests[1].url.encodedPath.endsWith("/pump-logs/dev-2"))
    }

    // --- upload cadence ----------------------------------------------------------

    @Test
    fun uploadWithoutNewEventsLeavesTheScheduleAlone() = runTest {
        // The pump bumps lastUploadDate at each profile segment boundary with no
        // new events. That must not restart the clock, or polling sleeps through
        // the real upload that follows.
        val f = stocked()
        val p = build(f)
        f.lastUpload = (now - 50.minutes).toString()
        p.connect()
        val first = f.lastUpload!!

        now += 30.minutes
        f.lastUpload = (now - 1.minutes).toString()
        p.poll()
        assertEquals(Instant.parse(first).toString(), p.policy.summary()["lastUploadAt"]!!.jsonPrimitive.content)
        assertEquals(1, f.logRequests.size)

        now += 30.minutes
        f.stream(pumpNow().plus(-(20.minutes)), pumpNow())
        f.lastUpload = (now - 1.minutes).toString()
        p.poll()
        assertEquals(f.lastUpload, p.policy.summary()["lastUploadAt"]!!.jsonPrimitive.content)
        assertEquals(2, f.logRequests.size)
    }

    @Test
    fun emptyCacheIsFetchedEvenWithoutANewUpload() = runTest {
        val f = stocked()
        f.logsStatus = HttpStatusCode.InternalServerError
        val p = build(f)
        assertFailsWith<TandemApiException> { p.connect() }
        f.logsStatus = HttpStatusCode.OK
        now += 10.minutes
        val s = p.poll()
        assertEquals(2, f.logRequests.size)
        assertTrue((s["events"] as JsonArray).isNotEmpty())
    }

    // --- failures and auth -------------------------------------------------------

    @Test
    fun rateLimitIsReportedToPolicyAndSurfaced() = runTest {
        val f = stocked()
        f.logsStatus = HttpStatusCode.TooManyRequests
        f.retryAfter = "600"
        val p = build(f)
        val e = assertFailsWith<TandemApiException> { p.connect() }
        assertEquals(429, e.status)
        assertEquals(600.seconds, e.retryAfter)
        assertEquals(PollingState.BackingOff, p.policy.state)
        assertEquals(now + 10.minutes, p.policy.nextPollAt())
        assertEquals(30.minutes, p.policy.effectiveBaseInterval)
    }

    @Test
    fun expiredTokenRefreshesOnceBeforeTheDataCall() = runTest {
        val f = stocked()
        val p = build(f, tokenExpiresIn = 10.seconds)
        p.connect()
        assertEquals(1, f.tokenRequests.size)
        assertEquals("Bearer tok2", f.profileRequests[0].headers[HttpHeaders.Authorization])
    }

    @Test
    fun unexpected401ForcesOneRefreshAndRetries() = runTest {
        val f = stocked()
        f.rejectBearer = "tok1"
        val p = build(f)
        p.connect()
        assertEquals(1, f.tokenRequests.size)
        assertEquals(2, f.profileRequests.size)
        assertEquals("Bearer tok2", f.profileRequests[1].headers[HttpHeaders.Authorization])
    }

    @Test
    fun syncRefetchesTheWholeWindow() = runTest {
        val f = stocked()
        val p = build(f)
        p.connect()
        now += 5.minutes
        val r = p.sync(days = 7)
        assertEquals(2, f.logRequests.size)
        assertEquals("${lookbackDate()}T00:00:00Z", f.ranges[1].first)
        assertTrue(r.eventCount > 0)
    }

    @Test
    fun patternSummaryExposesPolicyAndDevice() = runTest {
        val f = stocked()
        val p = build(f)
        p.connect()
        val s = p.patternSummary()
        assertEquals("tandem", s["provider"]!!.jsonPrimitive.content)
        assertEquals("dev-1", s["deviceId"]!!.jsonPrimitive.content)
        assertTrue(s["eventsHeld"]!!.jsonPrimitive.content.toInt() > 0)
    }

    @Test
    fun estimateFromARealFetchWithAnOffsetPumpClock() = runTest {
        // Pump on Eastern daylight time, its clock 2.4 minutes slow.
        val f = FakeSource()
        f.clockOffset = (-4).hours - 2.minutes - 24.seconds
        val pumpClock = (now.toLocalDateTime(TimeZone.UTC)).plus(f.clockOffset)
        f.stream(pumpClock.plus(-(1.days)), pumpClock.plus(-(25.minutes)))
        f.renumber()
        val p = build(f)
        val i = p.interpretation(p.connect()!!)
        // The newest snapshot is 25-30 minutes old in real time, whatever the clocks say.
        val age = now - i.status.dataTime!!
        assertTrue(age in 25.minutes..30.minutes, "age $age")
    }
}
