package com.pumpdash.core

import com.pumpdash.core.dexcom.DexcomApiException
import com.pumpdash.core.dexcom.DexcomAuthException
import com.pumpdash.core.dexcom.DexcomShareProvider
import com.pumpdash.core.model.ConnectionStatus
import com.pumpdash.core.model.DexcomCredentials
import com.pumpdash.core.model.DexcomRegion
import com.pumpdash.core.model.TrendDirection
import com.pumpdash.core.net.PollingConfig
import com.pumpdash.core.net.PollingPolicy
import com.pumpdash.core.net.PollingState
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.http.content.TextContent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class DexcomShareProviderTest {

    private var now: Instant = T0
    private val creds = DexcomCredentials("user@example.com", "hunter2", DexcomRegion.US)

    private class Server {
        var readings: String = "[]"
        var readStatus: HttpStatusCode = HttpStatusCode.OK
        var readError: String? = null
        var authFails = false
        var sessionCounter = 0
        var expireFirstSession = false
        val requests = mutableListOf<HttpRequestData>()
        fun path(r: HttpRequestData) = r.url.encodedPath.substringAfter("/Services/")
        val logins get() = requests.count { path(it).startsWith("General/LoginPublisherAccountById") }
        val auths get() = requests.count { path(it).startsWith("General/AuthenticatePublisherAccount") }
        val reads get() = requests.filter { path(it).startsWith("Publisher/ReadPublisherLatestGlucoseValues") }
    }

    private fun shareDate(t: Instant) = "Date(${t.toEpochMilliseconds()})"

    private fun readingsJson(vararg pairs: Pair<Instant, Int>, trend: String = "Flat"): String =
        pairs.joinToString(",", "[", "]") { (t, v) ->
            """{"WT":"${shareDate(t)}","ST":"${shareDate(t)}","DT":"Date(${t.toEpochMilliseconds()}-0400)","Value":$v,"Trend":"$trend"}"""
        }

    private fun build(server: Server): DexcomShareProvider {
        val http = HttpClient(MockEngine { req ->
            server.requests += req
            val path = server.path(req)
            when {
                path.startsWith("General/AuthenticatePublisherAccount") ->
                    if (server.authFails) respond("""{"Code":"AccountPasswordInvalid","Message":"bad"}""", HttpStatusCode.InternalServerError)
                    else respond("\"acct-1\"", HttpStatusCode.OK)
                path.startsWith("General/LoginPublisherAccountById") -> {
                    server.sessionCounter += 1
                    respond("\"sess-${server.sessionCounter}\"", HttpStatusCode.OK)
                }
                path.startsWith("Publisher/ReadPublisherLatestGlucoseValues") -> {
                    val session = req.url.parameters["sessionId"]
                    if (server.expireFirstSession && session == "sess-1") {
                        respond("""{"Code":"SessionIdNotFound","Message":"expired"}""", HttpStatusCode.InternalServerError)
                    } else if (server.readError != null) {
                        respond(server.readError!!, server.readStatus, headersOf(HttpHeaders.RetryAfter, "90"))
                    } else respond(server.readings, HttpStatusCode.OK)
                }
                else -> respond("nope", HttpStatusCode.NotFound)
            }
        })
        return DexcomShareProvider(
            creds, http,
            policy = PollingPolicy(DexcomShareProvider.CGM_POLICY.copy(jitterFraction = 0.0), Random(3)),
            clock = { now },
        )
    }

    // --- parsing ------------------------------------------------------------------

    @Test
    fun parsesShareDatesWithAndWithoutOffset() {
        assertEquals(Instant.fromEpochMilliseconds(1690000000000), DexcomShareProvider.parseShareDate("Date(1690000000000)"))
        assertEquals(Instant.fromEpochMilliseconds(1690000000000), DexcomShareProvider.parseShareDate("Date(1690000000000-0400)"))
        assertEquals(Instant.fromEpochMilliseconds(1690000000000), DexcomShareProvider.parseShareDate("/Date(1690000000000+0100)/"))
        assertNull(DexcomShareProvider.parseShareDate("garbage"))
        assertNull(DexcomShareProvider.parseShareDate(null))
    }

    @Test
    fun parsesTrendNamesAndNumbers() {
        assertEquals(TrendDirection.FortyFiveUp, DexcomShareProvider.parseTrend("FortyFiveUp"))
        assertEquals(TrendDirection.SingleDown, DexcomShareProvider.parseTrend("6"))
        assertEquals(TrendDirection.None, DexcomShareProvider.parseTrend("whatever"))
    }

    // --- provider -----------------------------------------------------------------

    @Test
    fun connectAuthenticatesThenLogsIn() = runTest {
        val server = Server()
        val p = build(server)
        p.connect()
        assertEquals(1, server.auths)
        assertEquals(1, server.logins)
        assertEquals(ConnectionStatus.Connected, p.state.value.status)
        val body = server.requests[0].body as TextContent
        assertTrue(body.text.contains("\"accountName\":\"user@example.com\""))
        assertTrue(body.text.contains(DexcomShareProvider.APPLICATION_ID))
        assertEquals("PumpDash/1.0", server.requests[0].headers[HttpHeaders.UserAgent])
    }

    @Test
    fun badPasswordIsAuthFailure() = runTest {
        val server = Server().apply { authFails = true }
        val p = build(server)
        assertFailsWith<DexcomAuthException> { p.connect() }
        assertEquals(ConnectionStatus.Error, p.state.value.status)
    }

    @Test
    fun pollReadsMergesAndSchedulesJustAfterNextReading() = runTest {
        val server = Server()
        val t1 = T0 - 10.minutes
        val t2 = T0 - 5.minutes
        server.readings = readingsJson(t2 to 126, t1 to 120, trend = "FortyFiveUp")
        val p = build(server)
        p.connect()
        val s = p.poll()
        assertEquals(126, s.current!!.value)
        assertEquals(listOf(120, 126), s.history.map { it.value })
        assertEquals(TrendDirection.FortyFiveUp, s.current!!.sourceTrend)
        val q = server.reads[0].url.parameters
        // Nothing held yet: the first read takes the 24 hours the stats use, once.
        assertEquals("1440", q["minutes"])
        assertEquals("290", q["maxCount"])
        assertEquals("sess-1", q["sessionId"])
        // Cadence is not yet learned; base interval applies.
        assertEquals(T0 + 5.minutes, p.policy.nextPollAt())

        // Next reading arrives on time; two gaps seen -> cadence 5 min -> aligned schedule.
        now = T0 + 5.minutes + 20.seconds
        server.readings = readingsJson(T0 to 130, t2 to 126, t1 to 120)
        p.poll()
        now = T0 + 10.minutes + 20.seconds
        server.readings = readingsJson(T0 + 10.minutes to 138, T0 + 5.minutes to 134, T0 to 130)
        p.poll()
        assertEquals(5.minutes, p.policy.learnedCadence)
        assertEquals(T0 + 15.minutes + 20.seconds, p.policy.nextPollAt())
    }

    @Test
    fun lateReadingGetsThreeQuickRetriesThenBacksToBase() = runTest {
        val server = Server()
        val p = build(server)
        p.connect()
        var t = T0
        for (i in 0 until 3) {
            server.readings = readingsJson(t to 100 + i)
            now = t + 20.seconds
            p.poll()
            t += 5.minutes
        }
        assertEquals(5.minutes, p.policy.learnedCadence)
        // Reading due at t is missing.
        server.readings = readingsJson(t - 5.minutes to 102)
        now = t + 20.seconds
        p.poll()
        assertEquals(now + 1.minutes, p.policy.nextPollAt())
        now += 1.minutes; p.poll()
        assertEquals(now + 1.minutes, p.policy.nextPollAt())
        now += 1.minutes; p.poll()
        assertEquals(now + 1.minutes, p.policy.nextPollAt())
        now += 1.minutes; p.poll()
        assertEquals(now + 5.minutes, p.policy.nextPollAt())
        assertEquals(7, server.reads.size)
    }

    @Test
    fun expiredSessionTriggersOneReloginAndRetry() = runTest {
        val server = Server().apply { expireFirstSession = true }
        server.readings = readingsJson(T0 to 111)
        val p = build(server)
        p.connect()
        val s = p.poll()
        assertEquals(111, s.current!!.value)
        assertEquals(2, server.logins)
        assertEquals(1, server.auths) // account id is reused
        assertEquals(2, server.reads.size)
    }

    @Test
    fun serverErrorIsReportedToPolicyWithRetryAfter() = runTest {
        val server = Server().apply { readError = "down"; readStatus = HttpStatusCode.ServiceUnavailable }
        val p = build(server)
        p.connect()
        val e = assertFailsWith<DexcomApiException> { p.poll() }
        assertEquals(503, e.status)
        assertEquals(90.seconds, e.retryAfter)
        assertEquals(PollingState.BackingOff, p.policy.state)
        assertEquals(now + 90.seconds, p.policy.nextPollAt())
        assertEquals(ConnectionStatus.Connected, p.state.value.status)
    }

    @Test
    fun aLockedAccountIsARejectedSignInOnTheSlowRetrySchedule() = runTest {
        val server = Server().apply {
            readError = """{"Code":"SSO_AuthenticateMaxAttemptsExceeed","Message":"slow down"}"""
            readStatus = HttpStatusCode.InternalServerError
        }
        val p = build(server)
        p.connect()
        val e = assertFailsWith<DexcomAuthException> { p.poll() }
        assertTrue(e.message!!.contains("locked"))
        assertTrue(p.rejected)
        assertEquals(now + 30.minutes, p.policy.nextPollAt())
    }

    @Test
    fun aRejectedPasswordIsRetriedTwiceThenPollingStops() = runTest {
        val server = Server().apply { authFails = true }
        val p = build(server)
        val waits = mutableListOf<kotlin.time.Duration>()
        repeat(3) {
            assertFailsWith<DexcomAuthException> { p.poll() }
            p.policy.nextPollAt()?.let { waits += it - now; now = it }
        }
        // 30 minutes, then 2 hours, then nothing until the user signs in again.
        assertEquals(listOf(30.minutes, 2.hours), waits)
        assertEquals(PollingState.NeedsSignIn, p.policy.state)
        assertEquals(3, server.auths)
        assertFalse(p.policy.mayForcePoll(now + 1.days))
    }

    @Test
    fun aForcedPollWaitsOutARejectedPassword() = runTest {
        val server = Server().apply { authFails = true }
        val p = build(server)
        assertFailsWith<DexcomAuthException> { p.poll() }
        assertFalse(p.policy.mayForcePoll(now + 10.minutes))
        assertTrue(p.policy.mayForcePoll(now + 31.minutes))
    }

    @Test
    fun aSuccessfulSignInClearsTheRejection() = runTest {
        val server = Server().apply { authFails = true }
        val p = build(server)
        assertFailsWith<DexcomAuthException> { p.poll() }
        assertTrue(p.rejected)
        server.authFails = false
        now += 31.minutes
        p.poll()
        assertFalse(p.rejected)
        assertEquals(PollingState.Active, p.policy.state)
    }

    @Test
    fun historyStateFallsBackToCacheOnFailure() = runTest {
        val server = Server()
        server.readings = readingsJson(T0 to 99)
        val p = build(server)
        p.connect(); p.poll()
        server.readError = "down"; server.readStatus = HttpStatusCode.BadGateway
        val h = p.historyState(6)
        assertEquals(99, h.current!!.value)
        assertEquals("360", server.reads.last().url.parameters["minutes"])
    }

    @Test
    fun outOfRangeAndMalformedReadingsAreDropped() = runTest {
        val server = Server()
        server.readings = """[{"WT":"Date(${T0.toEpochMilliseconds()})","Value":5,"Trend":"Flat"},{"Value":120},{"WT":"Date(${(T0 + 5.minutes).toEpochMilliseconds()})","Value":120,"Trend":"Flat"}]"""
        val p = build(server)
        p.connect()
        val s = p.poll()
        assertEquals(listOf(120), s.history.map { it.value })
    }

    @Test
    fun credentialsNeverAppearInToString() {
        assertFalse(creds.toString().contains("hunter2"))
        assertEquals(creds, DexcomCredentials.decode(DexcomCredentials.encode(creds)))
    }
}
