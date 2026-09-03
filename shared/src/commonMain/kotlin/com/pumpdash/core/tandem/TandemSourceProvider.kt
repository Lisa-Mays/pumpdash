package com.pumpdash.core.tandem

import com.pumpdash.core.model.PumpStatus
import com.pumpdash.core.net.FailureKind
import com.pumpdash.core.net.PollingPolicy
import com.pumpdash.core.provider.Poller
import com.pumpdash.core.provider.PumpProvider
import com.pumpdash.core.provider.SyncResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Turns decoded history-log events into display state. The provider owns
 * fetching and caching; this owns meaning. Kept separate so the event
 * decoders can grow without the network code changing.
 */
fun interface PumpEventInterpreter {
    fun interpret(events: List<RawEvent>, zone: TimeZone, base: PumpStatus): PumpStatus
}

/** Interpreter that adds nothing beyond what the provider derives itself. */
object HeaderOnlyInterpreter : PumpEventInterpreter {
    override fun interpret(events: List<RawEvent>, zone: TimeZone, base: PumpStatus): PumpStatus = base
}

/** Optional persistence for the raw state between launches. */
interface StateCache {
    suspend fun load(): JsonObject?
    suspend fun save(state: JsonObject)
}

/**
 * [PumpProvider] backed by Tandem Source.
 *
 * Network discipline, in order of how much traffic each rule saves:
 *  1. every poll starts with the small metadata call; the event log is only
 *     fetched when `lastUpload` moved, so an hour of polling between uploads
 *     costs a handful of tiny requests and no event data at all;
 *  2. event fetches start from the day of the newest event already held,
 *     never the whole window;
 *  3. when to poll at all is decided by [PollingPolicy], which learns the
 *     pump's upload cadence and backs off on any failure.
 */
class TandemSourceProvider(
    private val client: TandemSourceClient,
    val policy: PollingPolicy = PollingPolicy(),
    /** Zone the pump's clock is set to. Event timestamps carry none. */
    var zone: TimeZone = TimeZone.currentSystemDefault(),
    private val cache: StateCache? = null,
    private val interpreter: PumpEventInterpreter = HeaderOnlyInterpreter,
    private val clock: () -> Instant = { Clock.System.now() },
    /** Days fetched on first connect. */
    private val initialDays: Int = 3,
    /** Events older than this are dropped from the cached state. */
    private val retention: Duration = 7.days,
    /** Scope the background poller runs in. Null means [createPoller] returns an inert poller. */
    private val scope: CoroutineScope? = null,
) : PumpProvider {

    override val id: String = "tandem"

    private val lock = Mutex()
    private var state: JsonObject? = null
    private var pumperId: String? = null
    private var deviceId: String? = null
    private var polledOnce: Boolean = false

    /** Newest events first is what the UI wants; internally we keep ascending by seqNum. */
    private var events: List<RawEvent> = emptyList()

    override suspend fun connect(): JsonObject? {
        val identity = client.auth.identity() ?: throw AuthRequiredException("No Tandem identity; sign in first")
        pumperId = identity.pumperId
        if (state == null) cache?.load()?.let { restore(it) }
        // One poll does metadata and, on first run, the initial event window;
        // a separate metadata call here would just be a second request.
        return poll()
    }

    override suspend fun fetchMetadata(): JsonObject? = lock.withLock { fetchMetadataLocked() }

    private suspend fun fetchMetadataLocked(): JsonObject? {
        val pid = pumperId ?: client.auth.identity()?.pumperId?.also { pumperId = it }
            ?: throw AuthRequiredException("No Tandem identity; sign in first")
        val devices = client.pumpEventMetadata(pid)
        val device = pickDevice(devices) ?: return buildJsonObject { put("devices", devices) }
        deviceId = device.str("tconnectDeviceId")
        val lastUpload = parseTandemTime(device.str("lastUpload"), zone)
        val meta = buildJsonObject {
            put("pumperId", pid)
            put("device", device)
            put("devices", devices)
            put("lastUploadTime", lastUpload?.toString()?.let { JsonPrimitive(it) } ?: JsonNull)
        }
        state = merge(state, meta)
        return meta
    }

    override suspend fun latestState(): JsonObject? {
        if (polledOnce) state?.let { return it }
        return poll()
    }

    override fun cachedState(): JsonObject? = state

    /**
     * One polite poll: metadata first, events only if a new upload landed.
     * Reports the outcome to [policy]. Returns the state, or rethrows.
     */
    suspend fun poll(): JsonObject = lock.withLock {
        val now = clock()
        policy.markPolled(now)
        try {
            val before = state?.str("lastUploadTime")
            val meta = fetchMetadataLocked() ?: error("no metadata")
            val after = meta.str("lastUploadTime")
            val uploadMoved = after != null && after != before
            if (uploadMoved || events.isEmpty()) {
                val from = newestEventDate() ?: today().minus(initialDays, DateTimeUnit.DAY)
                fetchEventsSince(from)
            }
            val s = rebuildState(now)
            polledOnce = true
            policy.onSuccess(now, after?.let { Instant.parse(it) })
            cache?.save(s)
            s
        } catch (e: Exception) {
            policy.onFailure(now, classify(e), (e as? TandemApiException)?.retryAfter)
            throw e
        }
    }

    override fun estimate(state: JsonObject): PumpStatus {
        val lastUpload = state.str("lastUploadTime")?.let { runCatching { Instant.parse(it) }.getOrNull() }
        val base = PumpStatus(lastUploadTime = lastUpload)
        val evs = state["events"]?.jsonArray?.mapNotNull { e ->
            runCatching { RawEvent.fromHex(e.jsonObject["hex"]!!.jsonPrimitive.content) }.getOrNull()
        } ?: events
        return interpreter.interpret(evs, zone, base)
    }

    override suspend fun sync(days: Int): SyncResult = lock.withLock {
        val now = clock()
        policy.markPolled(now)
        try {
            fetchMetadataLocked()
            events = emptyList()
            fetchEventsSince(today().minus(days.coerceAtLeast(1) - 1, DateTimeUnit.DAY))
            val s = rebuildState(now)
            polledOnce = true
            policy.onSuccess(now, s.str("lastUploadTime")?.let { Instant.parse(it) })
            cache?.save(s)
            SyncResult(eventCount = events.size, state = s)
        } catch (e: Exception) {
            policy.onFailure(now, classify(e), (e as? TandemApiException)?.retryAfter)
            throw e
        }
    }

    override fun createPoller(onUpdate: (JsonObject) -> Unit): Poller = PolicyPoller(onUpdate)

    override fun patternSummary(): JsonObject = buildJsonObject {
        put("provider", id)
        put("policy", policy.summary())
        put("eventsHeld", events.size)
        deviceId?.let { put("deviceId", it) }
        state?.str("lastUploadTime")?.let { put("lastUploadTime", it) }
    }

    override fun close() {}

    /** Foreground hook: closes an open circuit so the next poll may run. */
    fun resume() = policy.resume()

    // --- internals ---------------------------------------------------------

    private suspend fun fetchEventsSince(from: LocalDate) {
        val pid = pumperId ?: return
        val dev = deviceId ?: return
        val fetched = client.pumpEvents(pid, dev, from, today())
        mergeEvents(fetched)
    }

    private fun mergeEvents(fresh: List<RawEvent>) {
        if (fresh.isEmpty()) return
        val bySeq = LinkedHashMap<Long, RawEvent>(events.size + fresh.size)
        events.forEach { bySeq[it.seqNum] = it }
        fresh.forEach { bySeq[it.seqNum] = it }
        val cutoff = clock() - retention
        events = bySeq.values
            .filter { it.timestamp(zone) >= cutoff }
            .sortedBy { it.seqNum }
    }

    private fun newestEventDate(): LocalDate? =
        events.lastOrNull()?.localTime?.date

    private fun today(): LocalDate = clock().toLocalDateTime(zone).date

    private fun rebuildState(now: Instant): JsonObject {
        val s = buildJsonObject {
            state?.forEach { (k, v) -> if (k != "events" && k != "fetchedAt") put(k, v) }
            put("fetchedAt", now.toString())
            put("zone", zone.id)
            put("eventCount", events.size)
            put("newestSeqNum", events.lastOrNull()?.seqNum ?: 0L)
            put("events", buildJsonArray {
                events.forEach { e ->
                    add(buildJsonObject {
                        put("id", e.id)
                        put("seq", e.seqNum)
                        put("t", e.localTime.toString())
                        put("hex", e.hex)
                    })
                }
            })
        }
        state = s
        return s
    }

    private fun restore(saved: JsonObject) {
        state = saved
        polledOnce = saved["events"] != null
        pumperId = pumperId ?: saved.str("pumperId")
        deviceId = saved["device"]?.let { runCatching { it.jsonObject.str("tconnectDeviceId") }.getOrNull() }
        saved.str("zone")?.let { z -> runCatching { TimeZone.of(z) }.getOrNull()?.let { zone = it } }
        events = saved["events"]?.jsonArray?.mapNotNull { e ->
            runCatching { RawEvent.fromHex(e.jsonObject["hex"]!!.jsonPrimitive.content) }.getOrNull()
        }?.sortedBy { it.seqNum } ?: emptyList()
    }

    private fun pickDevice(devices: JsonArray): JsonObject? =
        devices.mapNotNull { it as? JsonObject }
            .maxByOrNull { parseTandemTime(it.str("lastUpload"), zone) ?: Instant.DISTANT_PAST }

    private fun classify(e: Exception): FailureKind = when (e) {
        is AuthRequiredException -> FailureKind.Auth
        is TandemApiException -> when {
            e.status == 401 || e.status == 403 -> FailureKind.Auth
            e.status == 429 -> FailureKind.RateLimited
            e.status == 503 && e.retryAfter != null -> FailureKind.RateLimited
            e.status >= 500 -> FailureKind.Server
            else -> FailureKind.Server
        }
        else -> FailureKind.Network
    }

    /**
     * Background loop that polls exactly when [policy] allows and not
     * otherwise. Sleeps until the scheduled time; if the policy has nothing
     * scheduled (circuit open, signed out) it checks back every few minutes
     * without touching the network.
     */
    inner class PolicyPoller(private val onUpdate: (JsonObject) -> Unit) : Poller {
        private var job: Job? = null

        override fun start() {
            val s = scope ?: return
            if (job?.isActive == true) return
            job = s.launch {
                while (isActive) {
                    val now = clock()
                    if (policy.mayPoll(now)) {
                        runCatching { poll() }.onSuccess(onUpdate)
                    }
                    val next = policy.nextPollAt()
                    val wait = if (next == null) IDLE_CHECK else (next - clock()).coerceIn(1.seconds, IDLE_CHECK)
                    delay(wait)
                }
            }
        }

        override fun stop() {
            job?.cancel()
            job = null
        }
    }

    companion object {
        val IDLE_CHECK: Duration = 5.minutes

        private fun JsonObject.str(key: String): String? =
            this[key]?.let { v -> if (v is JsonPrimitive && v !is JsonNull) v.content else null }

        private fun merge(base: JsonObject?, over: JsonObject): JsonObject = buildJsonObject {
            base?.forEach { (k, v) -> put(k, v) }
            over.forEach { (k, v) -> put(k, v) }
        }

        /**
         * Tandem timestamps arrive either as ISO with an offset or as a bare
         * local wall-clock time; the latter is interpreted in [zone].
         */
        fun parseTandemTime(text: String?, zone: TimeZone): Instant? {
            if (text.isNullOrBlank()) return null
            runCatching { Instant.parse(text) }.getOrNull()?.let { return it }
            val local = runCatching { LocalDateTime.parse(text.take(19)) }.getOrNull() ?: return null
            return local.toInstant(zone)
        }
    }
}
