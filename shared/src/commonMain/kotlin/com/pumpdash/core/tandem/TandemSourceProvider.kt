package com.pumpdash.core.tandem

import com.pumpdash.core.model.PumpStatus
import com.pumpdash.core.net.FailureKind
import com.pumpdash.core.net.PollingConfig
import com.pumpdash.core.net.PollingPolicy
import com.pumpdash.core.net.RhythmConfig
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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Optional persistence for the raw state between launches. */
interface StateCache {
    suspend fun load(): JsonObject?
    suspend fun save(state: JsonObject)

    /** Erase the saved state. Called on sign-out / delete-all. */
    suspend fun clear()
}

/**
 * The platform's on-device cache for the raw Tandem state, so a cold start
 * resumes with a small incremental pull instead of refetching the whole
 * 12-day window every launch. A protected file in the app's private area on
 * iOS and Android; null on the JVM (desktop tooling and tests need no cache).
 * [group] is an optional iOS App Group container; null keeps it private.
 */
expect fun platformTandemStateCache(group: String?): StateCache?

/**
 * [PumpProvider] backed by Tandem Source's bff API.
 *
 * Network discipline, in order of how much traffic each rule saves:
 *  1. every poll starts with the small pumper-profile call; the event log is
 *     only fetched when `maxDateOfEvents` moved (an upload that brought
 *     events), so polling between uploads costs a handful of tiny requests
 *     and no event data at all;
 *  2. after one full pull, event pulls are incremental: from two hours
 *     before the newest cached event, merged by sequence number, so each
 *     pull is a couple hundred events instead of ~19k. A full pull still
 *     runs every 24 hours, on a pump change and on a pump clock change;
 *  3. when to poll at all is decided by [PollingPolicy] ([PUMP_POLICY]),
 *     which learns the pump's upload rhythm (about every 5 minutes, give or
 *     take, with Sugarmate connected) and backs off on any failure. Only
 *     uploads that bring new events count toward the cadence: the pump also
 *     uploads at each profile time-segment boundary with nothing new. The
 *     learned gaps are kept in the saved state, so a relaunch keeps the cadence.
 *
 * Ported from tandem_client.TandemManager and tandem_poller.TandemPoller.
 */
class TandemSourceProvider(
    private val client: TandemSourceClient,
    val policy: PollingPolicy = PollingPolicy(PUMP_POLICY),
    /** Zone the pump's clock is set to. Pump times carry none. */
    var zone: TimeZone = TimeZone.currentSystemDefault(),
    private val cache: StateCache? = null,
    private val interpreter: PumpEventInterpreter = TandemInterpreter(),
    private val clock: () -> Instant = { Clock.System.now() },
    /** Days of events the pump state is built from. */
    private val stateDays: Int = 7,
    /** Scope the background poller runs in. Null means [createPoller] returns an inert poller. */
    private val scope: CoroutineScope? = null,
) : PumpProvider {

    override val id: String = "tandem"

    private val lock = Mutex()
    private var state: JsonObject? = null
    private var pumperId: String? = null
    private var deviceId: String? = null
    private var polledOnce: Boolean = false

    // Incremental events cache: raw pump-logs events (EVENT_MAP codes only)
    // keyed by sequence number. Complete from cacheFloor forward, plus CGM
    // session events from further back.
    private var rawCache: LinkedHashMap<String, JsonObject> = LinkedHashMap()
    private var cacheFloor: LocalDate? = null
    private var cacheDevice: String? = null
    private var cacheMaxSeq: Long = -1
    private var lastFullFetch: Instant? = null

    /** Newest maxDateOfEvents seen: drives the upload cadence. */
    private var lastSeenMax: String? = null

    /** Newest maxDateOfEvents whose events were fetched. Lags [lastSeenMax] only after a failed pull. */
    private var lastMaxEvent: String? = null

    override suspend fun connect(): JsonObject? {
        val identity = client.auth.identity() ?: throw AuthRequiredException("No Tandem identity; sign in first")
        pumperId = identity.pumperId
        if (state == null) cache?.load()?.let { restore(it) }
        // One poll does the profile and, on first run, the full event pull;
        // a separate profile call here would just be a second request.
        return poll()
    }

    override suspend fun fetchMetadata(): JsonObject? = lock.withLock { fetchMetadataLocked()?.let { metaJson(it) } }

    override suspend fun latestState(): JsonObject? {
        if (polledOnce) state?.let { return it }
        return poll()
    }

    override fun cachedState(): JsonObject? = state

    /**
     * One polite poll: the profile first, events only if an upload brought
     * new ones (or nothing is cached yet). Reports the outcome to [policy].
     * Returns the state, or rethrows.
     */
    suspend fun poll(): JsonObject = lock.withLock {
        val now = clock()
        policy.markPolled(now)
        try {
            val meta = fetchMetadataLocked() ?: throw TandemApiException(200, "Tandem profile lists no pump with an upload")
            val maxEvent = meta.maxDateWithEvents
            val isNew = maxEvent != null && maxEvent != lastSeenMax
            // Also fetch while nothing is cached: if the pull at connect failed,
            // waiting for the next upload would leave the screen empty until it lands.
            val needsFetch = maxEvent != null && (maxEvent != lastMaxEvent || rawCache.isEmpty())
            if (needsFetch) {
                fetchEvents(now, forceFull = false)
                // Marked fetched only once applied, so a failed pull retries on the next poll.
                lastMaxEvent = maxEvent
            }
            if (isNew) lastSeenMax = maxEvent
            // An upload with no new events leaves the schedule alone. Before the
            // state is built, so the saved cadence includes this upload's gap.
            policy.onSuccess(now, if (isNew) meta.lastUploadedAt else null, newestUpload = meta.lastUploadedAt)
            val s = rebuildState(now, meta)
            polledOnce = true
            cache?.save(s)
            s
        } catch (e: Exception) {
            policy.onFailure(now, classify(e), (e as? TandemApiException)?.retryAfter)
            throw e
        }
    }

    override fun estimate(state: JsonObject): PumpStatus = interpretation(state).status

    /** Full reading of [state]: status plus IOB, last bolus, carbs and the pump's own CGM trace. */
    fun interpretation(state: JsonObject): PumpInterpretation {
        val now = clock()
        val minDate = windowStart(now)
        val events = (state["events"] as? JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.let(PumpLogEvent::normalize) }
            ?.filter { e -> (e.pumpTime?.date?.let { it >= minDate } ?: false) || e.code in PumpLogEvent.CGM_SESSION_CODES }
            ?: emptyList()
        return interpreter.interpret(events, metaOf(state["meta"] as? JsonObject), zone, now)
    }

    /** Full refetch of the event window. [days] is kept for the interface; the window is fixed. */
    override suspend fun sync(days: Int): SyncResult = lock.withLock {
        val now = clock()
        policy.markPolled(now)
        try {
            val meta = fetchMetadataLocked() ?: throw TandemApiException(200, "Tandem profile lists no pump with an upload")
            fetchEvents(now, forceFull = true)
            lastMaxEvent = meta.maxDateWithEvents
            lastSeenMax = meta.maxDateWithEvents
            policy.onSuccess(now, meta.lastUploadedAt)
            val s = rebuildState(now, meta)
            polledOnce = true
            cache?.save(s)
            SyncResult(eventCount = rawCache.size, state = s)
        } catch (e: Exception) {
            policy.onFailure(now, classify(e), (e as? TandemApiException)?.retryAfter)
            throw e
        }
    }

    override fun createPoller(onUpdate: (JsonObject) -> Unit): Poller = PolicyPoller(onUpdate)

    override fun patternSummary(): JsonObject = buildJsonObject {
        put("provider", id)
        put("policy", policy.summary())
        put("eventsHeld", rawCache.size)
        deviceId?.let { put("deviceId", it) }
        lastFullFetch?.let { put("lastFullFetch", it.toString()) }
        (state?.get("meta") as? JsonObject)?.let { put("meta", it) }
    }

    override fun close() {}

    /**
     * Drop every trace of the signed-in account: identity, device, cached
     * state, the raw event cache and the persisted cache, and reset the
     * policy. The next [connect] starts clean, so a second user's poll can
     * never reuse the first user's pumperId or inherit their events.
     */
    suspend fun reset() = lock.withLock {
        state = null
        pumperId = null
        deviceId = null
        device = null
        polledOnce = false
        rawCache = LinkedHashMap()
        cacheFloor = null
        cacheDevice = null
        cacheMaxSeq = -1
        lastFullFetch = null
        lastSeenMax = null
        lastMaxEvent = null
        policy.reset()
        policy.forgetUploads()
        cache?.clear()
    }

    /** Foreground hook: closes an open circuit so the next poll may run. */
    fun resume() = policy.resume()

    // --- profile -------------------------------------------------------------

    private var device: JsonObject? = null

    /**
     * Device discovery via the bff pumper profile. Picks the pump with the
     * newest upload, re-evaluated on every call so a replacement pump takes
     * over automatically. Returns null when no pump has uploaded.
     */
    private suspend fun fetchMetadataLocked(): PumpMeta? {
        val pid = pumperId ?: client.auth.identity()?.pumperId?.also { pumperId = it }
            ?: throw AuthRequiredException("No Tandem identity; sign in first")
        val profile = client.pumperProfile(pid)
        val pumps = (profile["pumps"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val best = pumps
            .filter { it.str("lastUploadDate") != null }
            .maxByOrNull { parseTandemTime(it.str("lastUploadDate"), zone) ?: Instant.DISTANT_PAST }
            ?: return null
        deviceId = best.str("assignmentId")
        device = JsonObject(best.filterKeys { it != "settings" })
        // Reminders live under each pump's settings; the profile root has none, so the pump comes first.
        val reminders = best.obj("settings")?.obj("details")?.obj("reminders")
            ?: profile.obj("settings")?.obj("details")?.obj("reminders")
        return PumpMeta(
            lastUploadedAt = parseTandemTime(best.str("lastUploadDate"), zone),
            maxDateWithEvents = best.str("maxDateOfEvents"),
            highThreshold = profile.int("highGlucoseThreshold"),
            lowThreshold = profile.int("lowGlucoseThreshold"),
            siteChangeDays = reminders?.int("siteChangeDays"),
        )
    }

    // --- events --------------------------------------------------------------

    private enum class PullResult { New, None, Clock }

    /**
     * Brings the cache up to date. The first call, and any after 24 hours, a
     * pump change or a pump clock change, pulls the full window (the state
     * window or the CGM-session lookback, whichever is older). Other calls
     * pull from [INCREMENTAL_OVERLAP] before the newest cached event.
     */
    private suspend fun fetchEvents(now: Instant, forceFull: Boolean) {
        val pid = pumperId ?: throw AuthRequiredException("No Tandem identity; sign in first")
        val dev = deviceId ?: throw TandemApiException(200, "No Tandem pump to read events from")
        val minDate = windowStart(now)
        val maxDate = (now + 1.days).toLocalDateTime(TimeZone.UTC).date
        val floor = cacheFloor
        val lastFull = lastFullFetch
        var needsFull = forceFull ||
            rawCache.isEmpty() ||
            cacheDevice != dev ||
            floor == null || minDate < floor ||
            lastFull == null || now - lastFull > FULL_REFRESH
        if (!needsFull) {
            when (pullIncremental(pid, dev, maxDate)) {
                // Events logged on the new clock can fall before the incremental window's start.
                PullResult.Clock -> needsFull = true
                // Nothing past the cached sequence and the cache is not fresh
                // (an upload rewritten): resync rather than miss it.
                PullResult.None -> if (lastFull == null || now - lastFull > MIN_FULL_PULL_GAP) needsFull = true
                PullResult.New -> Unit
            }
        }
        if (needsFull) pullFull(pid, dev, minDate, maxDate, now)
    }

    private suspend fun pullFull(pid: String, dev: String, minDate: LocalDate, maxDate: LocalDate, now: Instant) {
        val cgmMin = (now - CGM_SESSION_LOOKBACK).toLocalDateTime(TimeZone.UTC).date
        val fetchMin = minOf(minDate, cgmMin)
        val all = client.pumpLogs(dev, pid, "${fetchMin}T00:00:00Z", "${maxDate}T23:59:59Z")
        val fresh = LinkedHashMap<String, JsonObject>()
        var maxSeq = -1L
        for (e in all) {
            PumpLogEvent.seqOf(e)?.let { if (it > maxSeq) maxSeq = it }
            val code = PumpLogEvent.codeOf(e)
            if (!PumpLogEvent.isKept(code)) continue
            // Keep the state window; older days only for CGM sessions.
            val day = PumpLogEvent.pumpTimeOf(e)?.date
            if ((day != null && day >= minDate) || code in PumpLogEvent.CGM_SESSION_CODES) fresh[keyOf(e)] = e
        }
        rawCache = fresh
        cacheFloor = minDate
        cacheDevice = dev
        cacheMaxSeq = maxSeq
        lastFullFetch = now
    }

    private suspend fun pullIncremental(pid: String, dev: String, maxDate: LocalDate): PullResult {
        // Newest by sequence, not by time: after a backward pump clock change the newest event carries the new clock.
        val newest = rawCache.values.maxByOrNull { PumpLogEvent.seqOf(it) ?: -1L } ?: return PullResult.None
        val newestAt = PumpLogEvent.pumpTimeOf(newest) ?: return PullResult.None
        // The endpoint compares bounds against naive pump-local times, so the
        // pump-local value goes in as-is (Z kept for the validator).
        val start = isoSeconds(newestAt.shift(-INCREMENTAL_OVERLAP)) + "Z"
        val all = client.pumpLogs(dev, pid, start, "${maxDate}T23:59:59Z")
        val prevMax = cacheMaxSeq
        val refOffset = PumpLogEvent.clockOffsetOf(newest)
        var clockMoved = false
        for (e in all) {
            val seq = PumpLogEvent.seqOf(e)
            val code = PumpLogEvent.codeOf(e)
            if (seq != null && seq > prevMax) {
                cacheMaxSeq = maxOf(cacheMaxSeq, seq)
                val offset = PumpLogEvent.clockOffsetOf(e)
                val jumped = refOffset != null && offset != null && (offset - refOffset).absoluteValue > CLOCK_JUMP
                if (code in PumpLogEvent.CLOCK_CHANGE_CODES || jumped) clockMoved = true
            }
            if (!PumpLogEvent.isKept(code)) continue
            rawCache[keyOf(e)] = e
        }
        return when {
            clockMoved -> PullResult.Clock
            cacheMaxSeq > prevMax -> PullResult.New
            else -> PullResult.None
        }
    }

    private fun windowStart(now: Instant): LocalDate = (now - stateDays.days).toLocalDateTime(TimeZone.UTC).date

    // --- state ---------------------------------------------------------------

    private fun rebuildState(now: Instant, meta: PumpMeta): JsonObject {
        val sorted = rawCache.values.sortedBy { PumpLogEvent.seqOf(it) ?: 0L }
        val s = buildJsonObject {
            pumperId?.let { put("pumperId", it) }
            deviceId?.let { put("deviceId", it) }
            device?.let { put("device", it) }
            put("meta", metaJson(meta))
            put("lastUploadTime", meta.lastUploadedAt?.toString()?.let { JsonPrimitive(it) } ?: JsonNull)
            put("fetchedAt", now.toString())
            put("zone", zone.id)
            put("eventCount", sorted.size)
            put("cacheMaxSeq", cacheMaxSeq)
            cacheFloor?.let { put("cacheFloor", it.toString()) }
            cacheDevice?.let { put("cacheDevice", it) }
            lastFullFetch?.let { put("lastFullFetch", it.toString()) }
            lastSeenMax?.let { put("lastSeenMax", it) }
            lastMaxEvent?.let { put("lastMaxEvent", it) }
            put("cadenceGapsSeconds", JsonArray(policy.cadenceGaps.map { JsonPrimitive(it.inWholeSeconds) }))
            put("openUploadAgesSeconds", JsonArray(policy.openUploadAges.map { JsonPrimitive(it.inWholeSeconds) }))
            put("events", JsonArray(sorted))
        }
        state = s
        return s
    }

    private fun restore(saved: JsonObject) {
        state = saved
        polledOnce = saved["events"] != null
        pumperId = pumperId ?: saved.str("pumperId")
        deviceId = saved.str("deviceId")
        device = saved.obj("device")
        saved.str("zone")?.let { z -> runCatching { TimeZone.of(z) }.getOrNull()?.let { zone = it } }
        cacheMaxSeq = (saved["cacheMaxSeq"] as? JsonPrimitive)?.longOrNull ?: -1L
        cacheFloor = saved.str("cacheFloor")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        cacheDevice = saved.str("cacheDevice")
        lastFullFetch = saved.str("lastFullFetch")?.let { runCatching { Instant.parse(it) }.getOrNull() }
        lastSeenMax = saved.str("lastSeenMax")
        lastMaxEvent = saved.str("lastMaxEvent")
        (saved["cadenceGapsSeconds"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.longOrNull?.seconds }
            ?.let { policy.restoreCadence(it) }
        (saved["openUploadAgesSeconds"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.longOrNull?.seconds }
            ?.let { policy.restoreOpenUploadAges(it) }
        rawCache = LinkedHashMap<String, JsonObject>().also { m ->
            (saved["events"] as? JsonArray)?.forEach { el -> (el as? JsonObject)?.let { m[keyOf(it)] = it } }
        }
    }

    private fun classify(e: Exception): FailureKind = when (e) {
        is AuthRequiredException -> FailureKind.Auth
        is TandemApiException -> when {
            e.status == 401 || e.status == 403 -> FailureKind.Auth
            e.status == 429 -> FailureKind.RateLimited
            e.status == 503 && e.retryAfter != null -> FailureKind.RateLimited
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

        /**
         * The pump uploads about once an hour, or about every 5 minutes, give
         * or take, once Sugarmate is linked to the user's Tandem Source account.
         * The policy learns the period and how early or late uploads land
         * against it from the last 24 gaps (2 hours at 5-minute uploads).
         * Until the rhythm is learned, or while it is hourly, it looks 5:45 and
         * 7:15 after each upload, where the next 5-minute upload would land, so
         * a switch to 5-minute uploads is found at its first upload; otherwise
         * every 15 minutes while learning, and just past the expected upload
         * once hourly is learned. Once the 5-minute rhythm is learned, polls
         * spread 45-90 s apart across its landing window, then every minute
         * for one period past it, then every 3 minutes, then every 15. With
         * [PollingPolicy.fastOverride] on (the user says Sugarmate is linked),
         * the base is 5 minutes and an hourly rhythm never makes it wait.
         */
        val PUMP_POLICY = PollingConfig(
            baseInterval = 15.minutes,
            fastBaseInterval = 5.minutes,
            minInterval = 45.seconds,
            maxInterval = 2.hours,
            uploadGrace = 2.minutes,
            jitterFraction = 0.05,
            cadenceWindow = 24,
            rhythm = RhythmConfig(probes = listOf(5.minutes + 45.seconds, 7.minutes + 15.seconds)),
        )

        /** CGM sessions run about 10 days plus grace, longer than the state window. */
        val CGM_SESSION_LOOKBACK: Duration = 12.days

        /** Incremental pulls start this far before the newest cached event (late and boundary events). */
        val INCREMENTAL_OVERLAP: Duration = 2.hours

        /** A full pull still runs this often as a safety net. */
        val FULL_REFRESH: Duration = 24.hours

        /** An incremental pull that finds nothing new escalates to a full pull only when the cache is older than this. */
        val MIN_FULL_PULL_GAP: Duration = 10.minutes

        /** A pump-clock offset from UTC that moves more than this means the clock was changed; drift is minutes. */
        val CLOCK_JUMP: Duration = 30.minutes

        private fun JsonObject.str(key: String): String? =
            this[key]?.let { v -> if (v is JsonPrimitive && v !is JsonNull) v.content else null }

        private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

        private fun JsonObject.int(key: String): Int? =
            (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.doubleOrNull?.roundToInt()

        private fun keyOf(e: JsonObject): String =
            PumpLogEvent.seqOf(e)?.let { "s$it" } ?: "c${PumpLogEvent.codeOf(e)}@${PumpLogEvent.pumpTimeTextOf(e)}"

        private fun isoSeconds(t: LocalDateTime): String {
            fun p(n: Int, w: Int = 2) = n.toString().padStart(w, '0')
            return "${p(t.year, 4)}-${p(t.month.ordinal + 1)}-${p(t.day)}T${p(t.hour)}:${p(t.minute)}:${p(t.second)}"
        }

        internal fun metaJson(m: PumpMeta): JsonObject = buildJsonObject {
            put("lastUploadedAt", m.lastUploadedAt?.toString()?.let { JsonPrimitive(it) } ?: JsonNull)
            put("maxDateWithEvents", m.maxDateWithEvents?.let { JsonPrimitive(it) } ?: JsonNull)
            m.highThreshold?.let { put("highThreshold", it) }
            m.lowThreshold?.let { put("lowThreshold", it) }
            m.siteChangeDays?.let { put("siteChangeDays", it) }
        }

        internal fun metaOf(o: JsonObject?): PumpMeta? = o?.let {
            PumpMeta(
                lastUploadedAt = it.str("lastUploadedAt")?.let { t -> runCatching { Instant.parse(t) }.getOrNull() },
                maxDateWithEvents = it.str("maxDateWithEvents"),
                highThreshold = it.int("highThreshold"),
                lowThreshold = it.int("lowThreshold"),
                siteChangeDays = it.int("siteChangeDays"),
            )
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
