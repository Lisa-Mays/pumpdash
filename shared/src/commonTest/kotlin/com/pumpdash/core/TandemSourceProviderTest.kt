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
import com.pumpdash.core.model.UserMode
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.minus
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
        /** Answer 400 to any eventCodes filter, as pump-logs once did to eventIds. */
        var refuseCodes = false
        /** Answer 500 to a request for the mode switch alone. */
        var failModeLookback = false
        /** Other pumps on the account: id, lastUploadDate, maxDateOfEvents. */
        val otherPumps = mutableListOf<Triple<String, String?, String?>>()
        /** Pump clock minus UTC; estimatedDateTime is the event's real UTC time. */
        var clockOffset: Duration = (-4).hours
        val requests = mutableListOf<HttpRequestData>()
        val logRequests get() = requests.filter { it.url.encodedPath.contains("/bff/pump-logs/") }
        val profileRequests get() = requests.filter { it.url.encodedPath.contains("/bff/pumper/") }
        val tokenRequests get() = requests.filter { it.url.encodedPath.endsWith("/connect/token") }
        val ranges get() = logRequests.map { it.url.parameters["startDate"]!! to it.url.parameters["endDate"]!! }
        /** The eventCodes each pump-logs request sent, or null for none. */
        val codes get() = logRequests.map { r -> r.url.parameters["eventCodes"]?.split(',')?.map { it.toInt() }?.toSet() }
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
            f.otherPumps.forEach { (id, upload, max) ->
                add(buildJsonObject {
                    put("assignmentId", id)
                    put("modelNumber", "1004000")
                    upload?.let { put("lastUploadDate", it) }
                    max?.let { put("maxDateOfEvents", it) }
                })
            }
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
                        q["eventCodes"] != null && f.refuseCodes -> respond("""{"status":400,"detail":"eventCodes"}""", HttpStatusCode.BadRequest, json)
                        q["eventCodes"] == "229" && f.failModeLookback -> respond("{}", HttpStatusCode.InternalServerError)
                        f.logsStatus != HttpStatusCode.OK -> respond(
                            "{}", f.logsStatus,
                            f.retryAfter?.let { headersOf(HttpHeaders.RetryAfter, it) } ?: headersOf(),
                        )
                        else -> {
                            val start = q["startDate"]!!.trimEnd('Z')
                            val end = q["endDate"]!!.trimEnd('Z')
                            val wanted = q["eventCodes"]?.split(',')?.map { it.toInt() }?.toSet()
                            val served = f.events.filter { it["pumpDateTime"]!!.jsonPrimitive.content.let { t -> t >= start && t <= end } }
                                .filter { wanted == null || it["eventCode"]!!.jsonPrimitive.content.toInt() in wanted }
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
        // spread not learned yet (3 gaps): the first look is mid-window, 5:00 + 0:15
        assertEquals(Instant.parse(f.lastUpload!!) + 5.minutes + 15.seconds, p.policy.nextPollAt())
        // the two 7-day pulls and the sensor lookback, then one small pull per upload
        assertEquals(6, f.logRequests.size)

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
        assertTrue(text.startsWith("TANDEM TRAFFIC"), text)
        assertTrue(text.contains("TANDEM SOURCE UPLOADS"), text)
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

    /** A stocked account: 13 days of stream, a sensor session 9 days back, a fill and a switch to Sleep 2 days back. */
    private fun stocked(): FakeSource = FakeSource().apply {
        stream(pumpNow().plus(-(13.days)), pumpNow().plus(-(30.minutes)))
        add(394, pumpNow().plus(-(9.days)), buildJsonObject { put("cgmTimestamp", 1) })
        add(33, pumpNow().plus(-(2.days)), buildJsonObject { put("insulinVolume", 180) })
        add(229, pumpNow().plus(-(2.days)), modeProps(UserMode.Sleep))
        renumber()
    }

    private fun modeProps(mode: UserMode) = buildJsonObject { put("currentUserMode", mode.ordinal); put("previousUserMode", 0) }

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

    private fun windowDate() = (now - 7.days).toLocalDateTime(TimeZone.UTC).date.toString()

    /** Where the full pull's day of every type starts, pump-local. */
    private fun recentStart() = iso((now - 26.hours).toLocalDateTime(zone)) + "Z"

    private val kept = com.pumpdash.core.tandem.PumpLogEvent.KEPT_CODES
    private val longHistory = com.pumpdash.core.tandem.PumpLogEvent.LONG_HISTORY_CODES

    // --- profile and first pull -----------------------------------------------

    @Test
    fun connectPullsSevenDaysThenReachesBackOnlyForTheSensorStart() = runTest {
        val f = stocked()
        val p = build(f)
        val state = p.connect()!!
        assertEquals(1, f.profileRequests.size)
        // days 2 to 7 without the short-history types, the last 26 hours of every
        // type, then days 8 to 12 for sensor events alone (the start is 9 days old)
        assertEquals(3, f.logRequests.size)
        val q = f.logRequests[0].url.parameters
        assertEquals(null, q["eventIds"])
        assertEquals("P1", q["pumperId"])
        assertEquals("${windowDate()}T00:00:00Z" to recentStart(), f.ranges[0])
        assertEquals(recentStart() to "2026-08-18T23:59:59Z", f.ranges[1])
        assertEquals("${lookbackDate()}T00:00:00Z" to "${windowDate()}T00:00:00Z", f.ranges[2])
        assertEquals(listOf(longHistory, kept, setOf(394, 447)), f.codes)
        assertFalse(279 in longHistory || 399 in longHistory)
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
        assertEquals(3, f.logRequests.size)
        assertEquals(3, f.profileRequests.size)
    }

    @Test
    fun noSensorLookbackWhenTheWindowHoldsTheSensorStart() = runTest {
        val f = FakeSource().apply {
            stream(pumpNow().plus(-(9.days)), pumpNow().plus(-(30.minutes)))
            add(394, pumpNow().plus(-(3.days)), buildJsonObject { put("cgmTimestamp", 1) })
            add(229, pumpNow().plus(-(3.days)), modeProps(UserMode.Sleep))
            renumber()
        }
        val p = build(f)
        val i = p.interpretation(p.connect()!!)
        assertEquals(2, f.logRequests.size)
        assertNotNull(i.status.cgmSessionStart)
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

        assertEquals(4, f.logRequests.size)
        assertEquals(iso(newestCached.plus(-(30.minutes))) + "Z", f.ranges[3].first)
        assertEquals(kept, f.codes[3])
        val served = f.events.count { it["pumpDateTime"]!!.jsonPrimitive.content.let { t -> t >= f.ranges[3].first.trimEnd('Z') } }
        assertTrue(served < f.events.size / 20, "incremental served $served of ${f.events.size}")
        assertTrue(f.events.size > mark)

        val full = build(f).also { it.connect() }.cachedState()!!
        fun keys(s: JsonObject) = (s["events"] as JsonArray).map { (it as JsonObject)["sequenceNumber"]!!.jsonPrimitive.content }.sorted()
        assertEquals(keys(full), keys(incremental))
    }

    @Test
    fun noScheduledFullPullAcrossDays() = runTest {
        val f = stocked()
        val p = build(f)
        p.connect()
        val firstPulls = f.logRequests.size
        // three days of 5-minute uploads, checked every 5 minutes
        repeat(3 * 24 * 12) {
            now += 5.minutes
            f.stream(pumpNow().plus(-(5.minutes)), pumpNow())
            p.poll()
        }
        val later = f.ranges.drop(firstPulls)
        assertTrue(later.none { it.first.startsWith(windowDate()) || it.first.startsWith(lookbackDate()) }, "$later")
        assertEquals(3 * 24 * 12, later.size)  // one small pull per upload, nothing else
        // old events were trimmed on the phone: nothing but the sensor start is older than 7 days
        val state = p.cachedState()!!
        val old = (state["events"] as JsonArray).map { it as JsonObject }.filter { it["pumpDateTime"]!!.jsonPrimitive.content < windowDate() }
        assertTrue(old.all { it["eventCode"]!!.jsonPrimitive.content == "394" }, "${old.size} old events kept")
        assertNotNull(p.interpretation(state).status.cgmSessionStart)
        // the basal-rate and pump CGM streams are kept for 26 hours only
        val shortFrom = iso((now - 26.hours).toLocalDateTime(zone))
        val oldShort = (state["events"] as JsonArray).map { it as JsonObject }
            .filter { it["eventCode"]!!.jsonPrimitive.content in setOf("279", "399") && it["pumpDateTime"]!!.jsonPrimitive.content < shortFrom }
        assertEquals(0, oldShort.size)
        assertTrue(later.indices.all { f.codes[firstPulls + it] == kept })
    }

    @Test
    fun aWeekAwayStartsAgainWithAFullPull() = runTest {
        val f = stocked()
        val p = build(f)
        p.connect()
        now += 8.days
        f.stream(pumpNow().plus(-(1.hours)), pumpNow())
        p.poll()
        assertEquals("${windowDate()}T00:00:00Z", f.ranges[3].first)
    }

    @Test
    fun aFewDaysAwayCatchesUpWithOneSmallPull() = runTest {
        val f = stocked()
        val p = build(f)
        p.connect()
        val newestCached = LocalDateTime.parse(f.events.last()["pumpDateTime"]!!.jsonPrimitive.content)
        now += 3.days
        f.stream(pumpNow().plus(-(3.days)), pumpNow())
        p.poll()
        assertEquals(4, f.logRequests.size)
        assertEquals(iso(newestCached.plus(-(30.minutes))) + "Z", f.ranges[3].first)
    }

    @Test
    fun theProfileMovingWithNothingNewLooksWiderAtMostHourlyThenStops() = runTest {
        val f = stocked()
        val p = build(f)
        p.connect()
        val newestCached = LocalDateTime.parse(f.events.last()["pumpDateTime"]!!.jsonPrimitive.content)
        // the profile moved, the log did not, and its newest is no later than what is held
        fun bump() { f.maxDate = f.maxDate + "0" }
        now += 5.minutes; bump(); p.poll()
        assertEquals(5, f.logRequests.size) // small pull, then one wide check
        assertEquals(iso(newestCached.plus(-(26.hours))) + "Z", f.ranges[4].first)
        now += 5.minutes; bump(); p.poll()
        assertEquals(6, f.logRequests.size) // within the hour: small pull only
        now += 61.minutes; bump(); p.poll()
        assertEquals(8, f.logRequests.size) // a second wide check, which also finds nothing
        assertTrue(p.debugEventSummary().contains("wide checks off"))
        now += 61.minutes; bump(); p.poll()
        assertEquals(9, f.logRequests.size) // off for good: small pulls only
        assertTrue(f.ranges.drop(3).none { it.first.startsWith(windowDate()) })
    }

    @Test
    fun anUploadOfOnlyFilteredTypesDoesNotLookWider() = runTest {
        val f = stocked()
        val p = build(f)
        p.connect()
        // an alert (code 4, not read by the app) is the upload's only new event
        now += 5.minutes
        f.add(4, pumpNow().plus(-(1.minutes)), buildJsonObject { put("alertId", 2) })
        p.poll()
        assertEquals(4, f.logRequests.size) // the small pull only
        assertTrue(p.debugEventSummary().contains("Wide checks this run: 0"))
    }

    @Test
    fun pumpClockChangePullsOneDayAroundItNotTheWholeWindow() = runTest {
        val f = stocked()
        val p = build(f)
        p.connect()
        now += 1.hours
        f.stream(pumpNow().plus(-(60.minutes)), pumpNow().plus(-(30.minutes)))
        f.add(13, pumpNow().plus(-(35.minutes)), buildJsonObject { put("timePrior", 1); put("timeAfter", 2) })
        p.poll()
        assertEquals(5, f.logRequests.size)
        assertEquals(iso(pumpNow().plus(-(35.minutes)).plus(-(26.hours))) + "Z", f.ranges[4].first)
        assertEquals(kept, f.codes[4])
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
        assertEquals("${windowDate()}T00:00:00Z", f.ranges[3].first)
        assertTrue(f.logRequests[3].url.encodedPath.endsWith("/pump-logs/dev-2"))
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
        assertEquals(3, f.logRequests.size)

        now += 30.minutes
        f.stream(pumpNow().plus(-(20.minutes)), pumpNow())
        f.lastUpload = (now - 1.minutes).toString()
        p.poll()
        assertEquals(f.lastUpload, p.policy.summary()["lastUploadAt"]!!.jsonPrimitive.content)
        assertEquals(4, f.logRequests.size)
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
        assertEquals(4, f.logRequests.size) // the failed pull, then the two 7-day pulls and the sensor lookback
        assertTrue((s["events"] as JsonArray).isNotEmpty())
    }

    // --- eventCodes filter -------------------------------------------------------

    @Test
    fun aRefusedFilterFallsBackOnceAndStaysOff() = runTest {
        val f = stocked()
        f.refuseCodes = true
        val p = build(f)
        val state = p.connect()!!
        // the first pull is refused with its filter, then retried without it
        assertEquals(longHistory, f.codes[0])
        assertEquals(null, f.codes[1])
        assertTrue(f.codes.drop(1).all { it == null }, "${f.codes}")
        // narrowed here instead: nothing the app does not read, and no short-history types from days 2 to 7
        val events = (state["events"] as JsonArray).map { it as JsonObject }
        assertTrue(events.none { it["eventCode"]!!.jsonPrimitive.content == "219" })
        assertTrue(p.debugEventSummary().contains("refused by Tandem this run"))
        assertNotNull(p.interpretation(state).status.cgmSessionStart)
    }

    // --- only the pump in use ---------------------------------------------------

    @Test
    fun twoPumpsUploadingSideBySideDoNotFlipBackAndForth() = runTest {
        val f = stocked()
        val p = build(f)
        p.connect()
        val firstPulls = f.logRequests.size
        // a loaner uploads too, a minute after the pump in use, every check
        repeat(6) {
            now += 5.minutes
            f.stream(pumpNow().plus(-(5.minutes)), pumpNow())
            f.otherPumps.clear()
            f.otherPumps += Triple("dev-2", (now + 1.minutes).toString(), iso(pumpNow()))
            p.poll()
        }
        assertTrue(f.logRequests.drop(firstPulls).all { it.url.encodedPath.endsWith("/pump-logs/dev-1") })
        assertTrue(f.ranges.drop(firstPulls).none { it.first.startsWith(windowDate()) }, "no full pull")
        assertTrue(p.debugEventSummary().contains("Pump switches this run: 0"))
    }

    @Test
    fun aReplacementTakesOverAfterTwoChecksAndOnlyOnceAnHour() = runTest {
        val f = stocked()
        val p = build(f)
        p.connect()
        val oldUpload = f.lastUpload!!
        // the replacement starts uploading; the old pump stops
        fun replacementUploads() {
            f.otherPumps.clear()
            f.otherPumps += Triple("dev-2", now.toString(), iso(pumpNow()))
        }
        now += 15.minutes; replacementUploads(); p.poll()
        // first check with the replacement newest: held back, nothing pulled from it
        assertEquals(3, f.logRequests.size)
        assertTrue(p.debugEventSummary().contains("held back by the switch guard: 1"))
        val before = f.logRequests.size
        now += 3.minutes; replacementUploads(); p.poll()
        // second check in a row, well ahead: the replacement takes over with a full pull
        val switched = f.logRequests.drop(before)
        assertTrue(switched.isNotEmpty() && switched.all { it.url.encodedPath.endsWith("/pump-logs/dev-2") }, "${switched.map { it.url.encodedPath }}")
        assertEquals("${windowDate()}T00:00:00Z", f.ranges[before].first)
        assertTrue(p.debugEventSummary().contains("Pump switches this run: 1"))

        // the old pump uploads again within the hour: no second switch yet
        val afterSwitch = f.logRequests.size
        repeat(3) {
            now += 3.minutes
            f.lastUpload = (now + 20.minutes).toString()
            f.otherPumps.clear()
            f.otherPumps += Triple("dev-2", oldUpload, f.maxDate)
            p.poll()
        }
        assertTrue(f.logRequests.drop(afterSwitch).none { it.url.encodedPath.endsWith("/pump-logs/dev-1") })
        assertTrue(p.debugEventSummary().contains("Pump switches this run: 1"))
    }

    // --- Sleep and Exercise ------------------------------------------------------

    /** 13 days of stream and a sensor session 9 days back; the last mode switches are the [switches] given. */
    private fun withSwitches(vararg switches: Pair<Duration, UserMode>): FakeSource = FakeSource().apply {
        stream(pumpNow().plus(-(13.days)), pumpNow().plus(-(30.minutes)))
        add(394, pumpNow().plus(-(9.days)), buildJsonObject { put("cgmTimestamp", 1) })
        switches.forEach { (ago, mode) -> add(229, pumpNow().plus(-ago), modeProps(mode)) }
        renumber()
    }

    private fun modeOf(p: TandemSourceProvider): UserMode? = p.interpretation(p.cachedState()!!).status.userMode

    private fun daysBeforeWindow(days: Int) = LocalDate.parse(windowDate()).minus(days, DateTimeUnit.DAY).toString() + "T00:00:00Z"

    private fun FakeSource.upload() {
        now += 5.minutes
        stream(pumpNow().plus(-(5.minutes)), pumpNow())
    }

    @Test
    fun sleepLeftOnForWeeksIsFoundWithOneSmallRequest() = runTest {
        val f = withSwitches(20.days to UserMode.Sleep)
        val p = build(f)
        p.connect()
        // the two 7-day pulls, then one request for the 30 days before them that also does the sensor lookback
        assertEquals(3, f.logRequests.size)
        assertEquals(listOf(longHistory, kept, setOf(229, 394, 447)), f.codes)
        assertEquals(daysBeforeWindow(30) to "${windowDate()}T00:00:00Z", f.ranges[2])
        assertEquals(UserMode.Sleep, modeOf(p))
        assertNotNull(p.interpretation(p.cachedState()!!).status.cgmSessionStart)
        // held from now on, so the small pulls never look back again
        repeat(12) { f.upload(); p.poll() }
        assertEquals(3 + 12, f.logRequests.size)
        assertEquals(UserMode.Sleep, modeOf(p))
        assertTrue(p.debugEventSummary().contains("lookback requests this run: 1"))
    }

    @Test
    fun noSwitchInSixMonthsSearchesOnceThenWaitsForTheSmallPulls() = runTest {
        val f = withSwitches()
        val cache = MemoryCache()
        val p = build(f, cache = cache)
        p.connect()
        // six 30-day requests for the mode alone, the first with the sensor codes, back 180 days
        assertEquals(8, f.logRequests.size)
        assertEquals(setOf(229, 394, 447), f.codes[2])
        assertTrue(f.codes.drop(3).all { it == setOf(229) }, "${f.codes}")
        assertEquals(daysBeforeWindow(180), f.ranges[7].first)
        assertEquals(null, modeOf(p))
        assertTrue(p.debugEventSummary().contains("Mode switch (229): none in the last 180 days; lookback requests this run: 6"))
        f.upload(); p.poll()
        assertEquals(9, f.logRequests.size)

        // not searched again after a relaunch either
        val again = build(f, cache = cache)
        f.upload(); again.connect()
        assertEquals(10, f.logRequests.size)

        // a later switch arrives with the usual small pull
        now += 5.minutes
        f.add(229, pumpNow().plus(-(1.minutes)), modeProps(UserMode.Exercise))
        again.poll()
        assertEquals(11, f.logRequests.size)
        assertEquals(UserMode.Exercise, modeOf(again))
    }

    @Test
    fun theNewestSwitchOutlivesTheWindowAndOnlyTheNewestIsKept() = runTest {
        val f = withSwitches(6.days + 1.hours to UserMode.Exercise, 6.days to UserMode.Sleep)
        val p = build(f)
        p.connect()
        assertEquals(3, f.logRequests.size)
        now += 3.days
        f.stream(pumpNow().plus(-(3.days)), pumpNow())
        p.poll()
        // both switches are now older than the window: one small pull, no lookback, the newest kept
        assertEquals(4, f.logRequests.size)
        val held = (p.cachedState()!!["events"] as JsonArray).map { it as JsonObject }
            .filter { it["eventCode"]!!.jsonPrimitive.content == "229" }
        assertEquals(1, held.size)
        assertEquals(UserMode.Sleep, modeOf(p))
    }

    /** A cache saved before the newest switch was kept: Sleep switched on 40 days ago and not held. */
    private suspend fun oldInstall(): Pair<FakeSource, MemoryCache> {
        val f = withSwitches()
        val cache = MemoryCache()
        build(f, cache = cache).connect()
        cache.saved = JsonObject(cache.saved!!.filterKeys { it != "modeSearchedDevice" })
        f.add(229, pumpNow().plus(-(40.days)), modeProps(UserMode.Sleep))
        f.requests.clear()
        return f to cache
    }

    @Test
    fun anOldInstallFindsTheSwitchOnItsNextSmallPull() = runTest {
        val (f, cache) = oldInstall()
        val p = build(f, cache = cache)
        f.upload()
        p.connect()
        // the small pull, then days 8 to 37 (nothing) and days 38 to 67 for the mode alone
        assertEquals(3, f.logRequests.size)
        assertEquals(listOf(kept, setOf(229), setOf(229)), f.codes)
        assertEquals(UserMode.Sleep, modeOf(p))
    }

    @Test
    fun anOldInstallSearchesAtLaunchEvenWithNoNewUpload() = runTest {
        val (f, cache) = oldInstall()
        val p = build(f, cache = cache)
        now += 5.minutes
        p.connect()
        // nothing new to pull: just the two mode requests
        assertEquals(listOf(setOf(229), setOf(229)), f.codes)
        assertEquals(UserMode.Sleep, modeOf(p))
        now += 5.minutes
        p.poll()
        assertEquals(2, f.logRequests.size)
    }

    @Test
    fun aFailedLookbackKeepsTheDataAndTriesAgainAnHourLater() = runTest {
        val (f, cache) = oldInstall()
        f.failModeLookback = true
        val p = build(f, cache = cache)
        f.upload()
        p.connect()
        assertEquals(2, f.logRequests.size)
        assertEquals(null, modeOf(p))
        // within the hour: small pulls only
        repeat(6) { f.upload(); p.poll() }
        assertEquals(2 + 6, f.logRequests.size)
        f.failModeLookback = false
        now += 1.hours
        f.stream(pumpNow().plus(-(1.hours)), pumpNow())
        p.poll()
        assertEquals(2 + 6 + 3, f.logRequests.size)
        assertEquals(UserMode.Sleep, modeOf(p))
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
        // the sensor start is already held, so no lookback this time
        assertEquals(5, f.logRequests.size)
        assertEquals("${windowDate()}T00:00:00Z", f.ranges[3].first)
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
