package com.pumpdash.core.dexcom

import com.pumpdash.core.model.ConnectionStatus
import com.pumpdash.core.model.DexcomCredentials
import com.pumpdash.core.model.DexcomRegion
import com.pumpdash.core.model.GlucoseReading
import com.pumpdash.core.model.TrendDirection
import com.pumpdash.core.net.FailureKind
import com.pumpdash.core.net.PollingConfig
import com.pumpdash.core.net.PollingPolicy
import com.pumpdash.core.provider.CgmProvider
import com.pumpdash.core.provider.CgmState
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Dexcom rejected the credentials, or the session and the credentials. */
class DexcomAuthException(message: String) : Exception(message)

/** Dexcom answered with something other than success. */
class DexcomApiException(val status: Int, val code: String?, message: String, val retryAfter: Duration? = null) :
    Exception("Dexcom $status ${code ?: ""}: $message")

/**
 * Dexcom Share. This is the same service the Dexcom Follow app reads, and
 * it is username/password only: Dexcom offers no OAuth for real-time
 * sharing. The password is stored in the platform secure store and sent
 * only to Dexcom.
 *
 * Cadence: a reading every five minutes, so [CGM_POLICY] polls once per
 * reading, ~20 s after it is due, with up to three one-minute retries when
 * one is late. That is one request per reading, which is what Follow does.
 */
class DexcomShareProvider(
    private val credentials: DexcomCredentials,
    private val http: HttpClient,
    val policy: PollingPolicy = PollingPolicy(CGM_POLICY),
    private val userAgent: String = "PumpDash/1.0",
    private val clock: () -> Instant = { Clock.System.now() },
    private val scope: CoroutineScope? = null,
    /** History kept in [state]. */
    private val retention: Duration = 24.hours,
) : CgmProvider {

    override val id: String = "dexcom"

    private val _state = MutableStateFlow(CgmState())
    override val state: StateFlow<CgmState> = _state

    private val lock = Mutex()
    private var accountId: String? = null
    private var sessionId: String? = null
    private var pollJob: Job? = null

    val baseUrl: String = when (credentials.region) {
        DexcomRegion.US -> "https://share2.dexcom.com/ShareWebServices/Services"
        DexcomRegion.OUS -> "https://shareous1.dexcom.com/ShareWebServices/Services"
        DexcomRegion.JP -> "https://share.dexcom.jp/ShareWebServices/Services"
    }

    override suspend fun connect() {
        lock.withLock {
            _state.value = _state.value.copy(status = ConnectionStatus.Connecting)
            try {
                login()
                _state.value = _state.value.copy(status = ConnectionStatus.Connected)
            } catch (e: Exception) {
                _state.value = _state.value.copy(status = ConnectionStatus.Error)
                throw e
            }
        }
    }

    override fun start() {
        val s = scope ?: return
        if (pollJob?.isActive == true) return
        pollJob = s.launch {
            while (isActive) {
                val now = clock()
                if (policy.mayPoll(now)) runCatching { poll() }
                val next = policy.nextPollAt()
                val wait = if (next == null) IDLE_CHECK else (next - clock()).coerceIn(1.seconds, IDLE_CHECK)
                delay(wait)
            }
        }
    }

    override fun stop() {
        pollJob?.cancel()
        pollJob = null
    }

    override suspend fun historyState(hours: Int): CgmState {
        val h = hours.coerceIn(1, 24)
        return try {
            lock.withLock {
                val readings = fetchWithRelogin(minutes = h * 60, maxCount = h * 12 + 2)
                merge(readings)
            }
        } catch (_: Exception) {
            _state.value
        }
    }

    /**
     * The service refused the saved password. The policy retries it on
     * [CGM_POLICY]'s schedule (30 minutes, then 2 hours), then stops until
     * the user signs in again: Dexcom locks the account after repeated
     * failures, which also signs the user out of their own app.
     */
    val rejected: Boolean get() = policy.authRejected

    /** One polite poll. Throws on failure after telling [policy]; returns the new state. */
    suspend fun poll(): CgmState = lock.withLock {
        val now = clock()
        policy.markPolled(now)
        try {
            // Three hours covers any gap since the last poll and is still a small
            // response. With nothing recent held (first launch, a long gap), take
            // the full 24 hours the stats use, once.
            val newest = _state.value.history.lastOrNull()?.timestamp
            val readings = if (newest == null || now - newest > 3.hours) {
                fetchWithRelogin(minutes = 24 * 60, maxCount = 24 * 12 + 2)
            } else {
                fetchWithRelogin(minutes = 180, maxCount = 40)
            }
            val known = _state.value.history.map { it.timestamp }.toHashSet()
            val merged = merge(readings)
            policy.noteUploads(readings.map { it.timestamp }.filter { it !in known })
            policy.onSuccess(now, merged.current?.timestamp)
            merged
        } catch (e: Exception) {
            policy.onFailure(now, classify(e), (e as? DexcomApiException)?.retryAfter)
            _state.value = _state.value.copy(status = if (e is DexcomAuthException) ConnectionStatus.Error else _state.value.status)
            throw e
        }
    }

    fun resume() = policy.resume()

    fun patternSummary(): JsonObject = buildJsonObject {
        put("provider", id)
        put("region", credentials.region.name)
        put("policy", policy.summary())
        put("readingsHeld", _state.value.history.size)
    }

    // --- internals -------------------------------------------------------------------

    private fun merge(fresh: List<GlucoseReading>): CgmState {
        val cutoff = clock() - retention
        val byTime = LinkedHashMap<Instant, GlucoseReading>()
        _state.value.history.forEach { byTime[it.timestamp] = it }
        fresh.forEach { byTime[it.timestamp] = it }
        val history = byTime.values.filter { it.timestamp >= cutoff }.sortedBy { it.timestamp }
        val next = CgmState(current = history.lastOrNull(), history = history, status = ConnectionStatus.Connected)
        _state.value = next
        return next
    }

    private suspend fun fetchWithRelogin(minutes: Int, maxCount: Int): List<GlucoseReading> {
        if (sessionId == null) login()
        return try {
            readLatest(minutes, maxCount)
        } catch (e: DexcomApiException) {
            if (e.code == "SessionIdNotFound" || e.code == "SessionNotValid") {
                sessionId = null
                login()
                readLatest(minutes, maxCount)
            } else throw e
        }
    }

    private suspend fun login() {
        val acct = accountId ?: run {
            val id = post("General/AuthenticatePublisherAccount", buildJsonObject {
                put("accountName", credentials.username)
                put("password", credentials.password)
                put("applicationId", APPLICATION_ID)
            }).trim('"')
            if (id.isBlank() || id == NULL_GUID) throw DexcomAuthException(BAD_PASSWORD_MESSAGE)
            accountId = id
            id
        }
        val session = post("General/LoginPublisherAccountById", buildJsonObject {
            put("accountId", acct)
            put("password", credentials.password)
            put("applicationId", APPLICATION_ID)
        }).trim('"')
        if (session.isBlank() || session == NULL_GUID) throw DexcomAuthException(BAD_PASSWORD_MESSAGE)
        sessionId = session
    }

    private suspend fun readLatest(minutes: Int, maxCount: Int): List<GlucoseReading> {
        val session = sessionId ?: throw DexcomAuthException("No Dexcom session")
        val text = post("Publisher/ReadPublisherLatestGlucoseValues?sessionId=$session&minutes=$minutes&maxCount=$maxCount", null)
        val arr = runCatching { Json.parseToJsonElement(text) as? JsonArray }.getOrNull()
            ?: throw DexcomApiException(200, null, "Expected a reading list, got: ${text.take(120)}")
        return arr.mapNotNull { el -> parseReading(el.jsonObject) }.sortedBy { it.timestamp }
    }

    private suspend fun post(path: String, body: JsonObject?): String {
        val response = http.post("$baseUrl/$path") {
            // Every request has one, so a socket left hanging after the phone sleeps cannot stall polling.
            timeout {
                requestTimeoutMillis = REQUEST_TIMEOUT_MS
                socketTimeoutMillis = REQUEST_TIMEOUT_MS
            }
            header(HttpHeaders.UserAgent, userAgent)
            header(HttpHeaders.Accept, "application/json")
            contentType(ContentType.Application.Json)
            setBody(body?.toString() ?: "")
        }
        val text = response.bodyAsText()
        val status = response.status.value
        if (status !in 200..299) {
            val err = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
            val code = err?.get("Code")?.jsonPrimitive?.content
            val message = err?.get("Message")?.jsonPrimitive?.content ?: text.take(200)
            if (code == "AccountPasswordInvalid" || code == "SSO_AuthenticateAccountNotFound" || code == "SSO_AuthenticatePasswordInvalid") {
                throw DexcomAuthException(BAD_PASSWORD_MESSAGE)
            }
            // A locked account is a rejected sign-in, not a rate limit: it waits
            // on the rejected-password schedule, so nothing retries it sooner.
            if (code == "SSO_AuthenticateMaxAttemptsExceeed" || code == "SSO_AuthenticateMaxAttemptsExceeded") {
                throw DexcomAuthException(LOCKED_MESSAGE)
            }
            val retryAfter = response.headers[HttpHeaders.RetryAfter]?.trim()?.toLongOrNull()?.seconds
            throw DexcomApiException(status, code, message, retryAfter)
        }
        return text
    }

    private fun classify(e: Exception): FailureKind = when (e) {
        is DexcomAuthException -> FailureKind.Auth
        is DexcomApiException -> when {
            e.status == 429 -> FailureKind.RateLimited
            e.status >= 500 -> FailureKind.Server
            e.status == 401 || e.status == 403 -> FailureKind.Auth
            else -> FailureKind.Server
        }
        else -> FailureKind.Network
    }

    companion object {
        /** The id the Dexcom Share mobile client presents; Share accepts no other. */
        const val APPLICATION_ID = "d89443d2-327c-4a6f-89e5-496bbb0317db"
        const val REQUEST_TIMEOUT_MS = 30_000L
        const val BAD_PASSWORD_MESSAGE =
            "Incorrect Dexcom username or password. Make sure this is the account of the person wearing the sensor, not a Follow/caregiver account."
        const val LOCKED_MESSAGE =
            "Dexcom locked the account after too many sign-in attempts. Wait a while, then try again."
        private const val NULL_GUID = "00000000-0000-0000-0000-000000000000"
        val IDLE_CHECK: Duration = 5.minutes

        /** One request per reading: due at last reading + 5 min + 20 s, three quick retries if late. */
        val CGM_POLICY = PollingConfig(
            baseInterval = 5.minutes,
            minInterval = 45.seconds,
            maxInterval = 15.minutes,
            uploadGrace = 20.seconds,
            backoffInitial = 1.minutes,
            backoffMax = 30.minutes,
            jitterFraction = 0.05,
            circuitThreshold = 8,
            overdueRetryInterval = 1.minutes,
            overdueRetryLimit = 3,
            authRetryDelays = listOf(30.minutes, 2.hours),
        )

        /** `"Date(1690000000000)"` or `"Date(1690000000000-0400)"`; the millis are UTC either way. */
        fun parseShareDate(text: String?): Instant? {
            if (text == null) return null
            val start = text.indexOf('(')
            val end = text.indexOf(')')
            if (start < 0 || end <= start) return null
            val inner = text.substring(start + 1, end)
            val digits = inner.takeWhile { it.isDigit() }
            val millis = digits.toLongOrNull() ?: return null
            return Instant.fromEpochMilliseconds(millis)
        }

        fun parseTrend(value: String?): TrendDirection = when (value?.trim()) {
            "DoubleUp", "1" -> TrendDirection.DoubleUp
            "SingleUp", "2" -> TrendDirection.SingleUp
            "FortyFiveUp", "3" -> TrendDirection.FortyFiveUp
            "Flat", "4" -> TrendDirection.Flat
            "FortyFiveDown", "5" -> TrendDirection.FortyFiveDown
            "SingleDown", "6" -> TrendDirection.SingleDown
            "DoubleDown", "7" -> TrendDirection.DoubleDown
            "NotComputable", "8" -> TrendDirection.NotComputable
            "RateOutOfRange", "9" -> TrendDirection.RateOutOfRange
            else -> TrendDirection.None
        }

        fun parseReading(o: JsonObject): GlucoseReading? {
            val value = o["Value"]?.jsonPrimitive?.content?.toDoubleOrNull()?.toInt() ?: return null
            if (value !in 20..600) return null
            val time = parseShareDate(o["WT"]?.jsonPrimitive?.content)
                ?: parseShareDate(o["DT"]?.jsonPrimitive?.content)
                ?: parseShareDate(o["ST"]?.jsonPrimitive?.content)
                ?: return null
            return GlucoseReading(value, time, parseTrend(o["Trend"]?.jsonPrimitive?.content))
        }
    }
}
