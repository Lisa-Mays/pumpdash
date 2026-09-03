package com.pumpdash.core

import com.pumpdash.core.auth.InMemoryTokenStore
import com.pumpdash.core.auth.TokenSet
import com.pumpdash.core.net.PollingConfig
import com.pumpdash.core.net.PollingPolicy
import com.pumpdash.core.net.PollingState
import com.pumpdash.core.tandem.RawEvent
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
import kotlinx.serialization.json.jsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class TandemSourceProviderTest {

    private val zone = TimeZone.of("America/New_York")
    private var now: Instant = T0 // 2026-08-17T12:00Z = 08:00 New York

    // --- fixtures -------------------------------------------------------------

    /** A 26-byte event with the given header; payload is the seq repeated. */
    private fun eventBytes(id: Int, seq: Long, at: Instant): ByteArray {
        val secs = (at - RawEvent.TANDEM_EPOCH).inWholeSeconds
        val b = ByteArray(RawEvent.EVENT_LEN) { (seq and 0xff).toByte() }
        b[0] = ((0x1 shl 4) or (id shr 8)).toByte(); b[1] = (id and 0xff).toByte()
        b[2] = (secs shr 24).toByte(); b[3] = (secs shr 16).toByte(); b[4] = (secs shr 8).toByte(); b[5] = secs.toByte()
        b[6] = (seq shr 24).toByte(); b[7] = (seq shr 16).toByte(); b[8] = (seq shr 8).toByte(); b[9] = seq.toByte()
        return b
    }

    /** Wall-clock [local] in the pump's zone, encoded as Tandem does (as if UTC). */
    private fun localAsPumpTime(local: LocalDateTime): Instant =
        local.toInstant(TimeZone.UTC)

    private fun stream(vararg events: ByteArray): String =
        "\"" + Base64.Default.encode(events.fold(ByteArray(0)) { acc, e -> acc + e }) + "\""

    private fun metadata(lastUpload: String, deviceId: String = "dev-1") = """
        [{"tconnectDeviceId":"$deviceId","serialNumber":"123","modelNumber":"Mobi","lastUpload":"$lastUpload",
          "minDateWithEvents":"2026-01-01","maxDateWithEvents":"2026-08-17"}]
    """.trimIndent()

    private val idToken = "h." + Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
        .encode("""{"pumperId":"P1","accountId":"A1"}""".encodeToByteArray()) + ".s"

    private class Server {
        var metadata: String = ""
        var events: String = "\"\""
        var eventStatus: HttpStatusCode = HttpStatusCode.OK
        var metadataStatus: HttpStatusCode = HttpStatusCode.OK
        var retryAfter: String? = null
        val requests = mutableListOf<HttpRequestData>()
        val eventRequests get() = requests.filter { it.url.encodedPath.contains("/pumpevents/") }
        val metadataRequests get() = requests.filter { it.url.encodedPath.endsWith("/pumpeventmetadata") }
        val tokenRequests get() = requests.filter { it.url.encodedPath.endsWith("/connect/token") }
        var rejectBearer: String? = null
    }

    private fun build(
        server: Server,
        tokenExpiresIn: kotlin.time.Duration = 2.hours,
    ): Pair<TandemSourceProvider, TandemAuth> {
        val http = HttpClient(MockEngine { req ->
            server.requests += req
            val path = req.url.encodedPath
            val bearer = req.headers[HttpHeaders.Authorization]?.removePrefix("Bearer ")
            when {
                path.endsWith("/connect/token") ->
                    respond("""{"access_token":"tok2","refresh_token":"ref2","expires_in":3600}""", HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "application/json"))
                bearer == server.rejectBearer -> respond("unauthorized", HttpStatusCode.Unauthorized)
                path.endsWith("/pumpeventmetadata") ->
                    respond(server.metadata, server.metadataStatus, headersOf(HttpHeaders.ContentType, "application/json"))
                path.contains("/pumpevents/") -> {
                    val h = if (server.retryAfter != null) headersOf(HttpHeaders.RetryAfter, server.retryAfter!!) else headersOf()
                    respond(server.events, server.eventStatus, h)
                }
                else -> respond("not found", HttpStatusCode.NotFound)
            }
        })
        val store = InMemoryTokenStore(TokenSet("tok1", "ref1", idToken = idToken, expiresAt = T0 + tokenExpiresIn, issuedAt = T0))
        val auth = TandemAuth(TandemRegion.US, store, http, clock = { now })
        val client = TandemSourceClient(auth, http)
        val provider = TandemSourceProvider(
            client,
            policy = PollingPolicy(PollingConfig(jitterFraction = 0.0), Random(1)),
            zone = zone,
            clock = { now },
            initialDays = 3,
        )
        return provider to auth
    }

    // --- RawEvent ------------------------------------------------------------

    @Test
    fun rawEventHeaderParsesAndRoundTrips() {
        val local = LocalDateTime(2026, 8, 17, 7, 30, 0)
        val bytes = eventBytes(id = 0x0ABC, seq = 0x01020304, at = localAsPumpTime(local))
        val e = RawEvent.parse(bytes)
        assertEquals(1, e.source)
        assertEquals(0x0ABC, e.id)
        assertEquals(0x01020304L, e.seqNum)
        assertEquals(local, e.localTime)
        assertEquals(local.toInstant(zone), e.timestamp(zone))
        assertEquals(e, RawEvent.fromHex(e.hex))
        assertEquals(16, e.payload.size)
    }

    @Test
    fun streamDecodesWholeEventsAndDropsTrailingPartial() {
        val a = eventBytes(1, 10, localAsPumpTime(LocalDateTime(2026, 8, 17, 7, 0)))
        val b = eventBytes(2, 11, localAsPumpTime(LocalDateTime(2026, 8, 17, 7, 5)))
        val text = "\"" + Base64.Default.encode(a + b + byteArrayOf(1, 2, 3)) + "\""
        val events = RawEvent.decodeBase64Stream(text)
        assertEquals(listOf(10L, 11L), events.map { it.seqNum })
        assertEquals(emptyList(), RawEvent.decodeBase64Stream("\"\""))
    }

    // --- provider ---------------------------------------------------------------

    @Test
    fun connectFetchesMetadataThenInitialWindowOfEvents() = runTest {
        val server = Server()
        server.metadata = metadata("2026-08-17T07:45:00")
        server.events = stream(
            eventBytes(16, 100, localAsPumpTime(LocalDateTime(2026, 8, 17, 7, 0))),
            eventBytes(16, 101, localAsPumpTime(LocalDateTime(2026, 8, 17, 7, 40))),
        )
        val (p, _) = build(server)
        val meta = p.connect()!!
        assertEquals("dev-1", meta["device"]!!.let { (it as kotlinx.serialization.json.JsonObject)["tconnectDeviceId"]!!.jsonPrimitive.content })
        // 07:45 New York = 11:45Z
        assertEquals("2026-08-17T11:45:00Z", meta["lastUploadTime"]!!.jsonPrimitive.content)

        val state = p.latestState()!!
        assertEquals(1, server.eventRequests.size)
        val q = server.eventRequests[0].url.parameters
        assertEquals("2026-08-14", q["minDate"])
        assertEquals("2026-08-17", q["maxDate"])
        assertTrue(q["eventIds"]!!.split(",").size > 40)
        assertEquals("PumpDash/1.0", server.eventRequests[0].headers[HttpHeaders.UserAgent])
        assertEquals("2", state["eventCount"]!!.jsonPrimitive.content)
        assertEquals("101", state["newestSeqNum"]!!.jsonPrimitive.content)
        assertEquals("2026-08-17T11:45:00Z", p.estimate(state).lastUploadTime.toString())
    }

    @Test
    fun pollWithoutNewUploadTouchesOnlyMetadata() = runTest {
        val server = Server()
        server.metadata = metadata("2026-08-17T07:45:00")
        server.events = stream(eventBytes(16, 100, localAsPumpTime(LocalDateTime(2026, 8, 17, 7, 0))))
        val (p, _) = build(server)
        p.connect(); p.latestState()
        assertEquals(1, server.eventRequests.size)
        assertEquals(1, server.metadataRequests.size)

        now += 15.minutes
        p.poll()
        now += 15.minutes
        p.poll()
        assertEquals(1, server.eventRequests.size)
        assertEquals(3, server.metadataRequests.size)
        assertEquals(PollingState.Active, p.policy.state)
    }

    @Test
    fun newUploadFetchesFromNewestKnownDayAndDedupesBySeq() = runTest {
        val server = Server()
        server.metadata = metadata("2026-08-17T07:45:00")
        server.events = stream(
            eventBytes(16, 100, localAsPumpTime(LocalDateTime(2026, 8, 16, 23, 0))),
            eventBytes(16, 101, localAsPumpTime(LocalDateTime(2026, 8, 17, 7, 40))),
        )
        val (p, _) = build(server)
        p.connect(); p.latestState()

        now += 1.hours
        server.metadata = metadata("2026-08-17T08:45:00")
        server.events = stream(
            eventBytes(16, 101, localAsPumpTime(LocalDateTime(2026, 8, 17, 7, 40))), // already held
            eventBytes(16, 102, localAsPumpTime(LocalDateTime(2026, 8, 17, 8, 30))),
        )
        val s = p.poll()
        assertEquals(2, server.eventRequests.size)
        assertEquals("2026-08-17", server.eventRequests[1].url.parameters["minDate"])
        assertEquals("3", s["eventCount"]!!.jsonPrimitive.content)
        assertEquals("102", s["newestSeqNum"]!!.jsonPrimitive.content)
        assertEquals("2026-08-17T12:45:00Z", s["lastUploadTime"]!!.jsonPrimitive.content)
    }

    @Test
    fun rateLimitIsReportedToPolicyAndSurfaced() = runTest {
        val server = Server()
        server.metadata = metadata("2026-08-17T07:45:00")
        server.eventStatus = HttpStatusCode.TooManyRequests
        server.retryAfter = "600"
        val (p, _) = build(server)
        val e = assertFailsWith<TandemApiException> { p.connect() }
        assertEquals(429, e.status)
        assertEquals(600.seconds, e.retryAfter)
        assertEquals(PollingState.BackingOff, p.policy.state)
        assertEquals(now + 10.minutes, p.policy.nextPollAt())
        assertEquals(30.minutes, p.policy.effectiveBaseInterval)
    }

    @Test
    fun expiredTokenRefreshesOnceBeforeTheDataCall() = runTest {
        val server = Server()
        server.metadata = metadata("2026-08-17T07:45:00")
        val (p, _) = build(server, tokenExpiresIn = 10.seconds)
        p.connect()
        assertEquals(1, server.tokenRequests.size)
        assertEquals("Bearer tok2", server.metadataRequests[0].headers[HttpHeaders.Authorization])
    }

    @Test
    fun unexpected401ForcesOneRefreshAndRetries() = runTest {
        val server = Server()
        server.metadata = metadata("2026-08-17T07:45:00")
        server.rejectBearer = "tok1"
        val (p, _) = build(server)
        p.connect()
        assertEquals(1, server.tokenRequests.size)
        assertEquals(2, server.metadataRequests.size)
        assertEquals("Bearer tok2", server.metadataRequests[1].headers[HttpHeaders.Authorization])
    }

    @Test
    fun syncRefetchesTheWholeWindow() = runTest {
        val server = Server()
        server.metadata = metadata("2026-08-17T07:45:00")
        server.events = stream(eventBytes(16, 100, localAsPumpTime(LocalDateTime(2026, 8, 17, 7, 0))))
        val (p, _) = build(server)
        p.connect(); p.latestState()
        server.events = stream(
            eventBytes(16, 90, localAsPumpTime(LocalDateTime(2026, 8, 12, 7, 0))),
            eventBytes(16, 100, localAsPumpTime(LocalDateTime(2026, 8, 17, 7, 0))),
        )
        val r = p.sync(days = 7)
        assertEquals("2026-08-11", server.eventRequests.last().url.parameters["minDate"])
        assertEquals(2, r.eventCount)
    }

    @Test
    fun patternSummaryExposesPolicyAndDevice() = runTest {
        val server = Server()
        server.metadata = metadata("2026-08-17T07:45:00")
        val (p, _) = build(server)
        p.connect()
        val s = p.patternSummary()
        assertEquals("tandem", s["provider"]!!.jsonPrimitive.content)
        assertEquals("dev-1", s["deviceId"]!!.jsonPrimitive.content)
        assertEquals("0", s["eventsHeld"]!!.jsonPrimitive.content)
    }
}
