package com.pumpdash.core.tandem

import com.pumpdash.core.model.PumpStatus
import com.pumpdash.core.net.FailureKind
import com.pumpdash.core.net.PollingConfig
import com.pumpdash.core.net.PollingPolicy
import com.pumpdash.core.net.RhythmConfig
import com.pumpdash.core.provider.Poller
import com.pumpdash.core.provider.PumpProvider
import com.pumpdash.core.provider.SyncResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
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
 * 7-day window every launch. A protected file in the app's private area on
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
 *  2. every pull sends the eventCodes filter, so Tandem only sends the
 *     types the app reads, about half the unfiltered volume;
 *  3. after the first full pull, event pulls are incremental: from 30
 *     minutes before the newest cached event, merged by sequence number.
 *     The full pull itself is split: a day of every type, then days 2 to 7
 *     without the basal-rate and pump-CGM streams, then days 8 to 12 for
 *     sensor events only if needed. There is no scheduled full pull: old
 *     events are trimmed on the phone, and a pump clock change pulls one
 *     26-hour window (see [fetchEvents]). A full pull runs only after
 *     sign-in, on a pump change, or when the cache is more than 7 days
 *     behind. Only the pump in use is read, and a pump change is guarded
 *     so two pumps uploading side by side cannot cause repeated full pulls.
 *     The newest Sleep or Exercise switch is kept at any age, since the pump
 *     logs one only when the mode changes (see [lookBackForMode]);
 *  4. when to poll at all is decided by [PollingPolicy] ([PUMP_POLICY]),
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
    // session events and the newest mode switch from further back.
    private var rawCache: LinkedHashMap<String, JsonObject> = LinkedHashMap()
    private var cacheFloor: LocalDate? = null
    private var cacheDevice: String? = null
    private var cacheMaxSeq: Long = -1
    private var lastFullFetch: Instant? = null

    /** Newest maxDateOfEvents seen: drives the upload cadence. */
    private var lastSeenMax: String? = null

    /** Newest maxDateOfEvents whose events were fetched. Lags [lastSeenMax] only after a failed pull. */
    private var lastMaxEvent: String? = null

    /** Every upload seen, for measuring the upload rhythm in a debug build. Saved with the state. */
    private val uploadLog = UploadLog()

    // Wide checks (see lookWider). Saved with the state so a relaunch keeps the limits.
    private var lastWideAt: Instant? = null
    private var widesUnhelpful: Int = 0
    private var widesOff: Boolean = false

    // Pump switches (see choosePump). Saved with the state.
    private var lastPumpSwitchAt: Instant? = null
    /** A different pump that uploaded last, and how many checks in a row it has. */
    private var pendingPump: String? = null
    private var pendingChecks: Int = 0

    /** The pump searched back [MODE_STEPS] steps with no mode switch found. Saved; cleared by a full pull. */
    private var modeSearchedDevice: String? = null
    /** When a mode lookback on a small pull last failed. This run only. */
    private var modeFailedAt: Instant? = null

    // This run only, for the debug report.
    private var modeLookbacks: Int = 0
    private var lateArrivals: Int = 0
    private var widesRun: Int = 0
    private var pumpSwitches: Int = 0
    private var switchesHeld: Int = 0

    override suspend fun connect(): JsonObject? {
        val identity = client.auth.identity() ?: throw AuthRequiredException("No Tandem identity; sign in first")
        pumperId = identity.pumperId
        if (state == null) cache?.load()?.let { restore(it) }
        // One poll does the profile and, on first run, the full event pull;
        // a separate profile call here would just be a second request.
        return poll()
    }

    override suspend fun fetchMetadata(): JsonObject? = lock.withLock { fetchMetadataLocked()?.let { metaJson(it) } }

    /**
     * For checking the pump's upload and event rhythm in a debug build only.
     * First the Tandem Source uploads logged ([UploadLog.report]). Then per event type
     * held: the newest pump time, how many arrived in the hour up to the newest
     * event, and the gaps between the last few. Then the last IOB reports
     * (event 81) with their values, and the last completed boluses (event 20)
     * with the IOB they carried. Built from the events already held, so it makes
     * no request. The apps never show it in a store build.
     */
    suspend fun debugEventSummary(): String = lock.withLock {
        val sequence = listOf(
            "EVENT CHECKS",
            "Filter: " + if (client.filterRefused) "refused by Tandem this run, pulls unfiltered" else "eventCodes, ${PumpLogEvent.KEPT_CODES.size} types",
            "Events that arrived late, inside the small pull's overlap: $lateArrivals",
            "Wide checks this run: $widesRun; wide checks " + if (widesOff) "off (two in a row found nothing)" else "on",
            "Pump switches this run: $pumpSwitches; held back by the switch guard: $switchesHeld",
            "Mode switch (229): " + (newestMode(rawCache.values)?.let { PumpLogEvent.pumpTimeTextOf(it) ?: "held" }
                ?: if (deviceId != null && modeSearchedDevice == deviceId) "none in the last ${MODE_STEP_DAYS * MODE_STEPS} days" else "none held") +
                "; lookback requests this run: $modeLookbacks",
        ).joinToString("\n")
        val uploads = client.traffic.report(clock()) + "\n\n" + sequence + "\n\n" +
            uploadLog.report(clock(), TimeZone.currentSystemDefault())
        val events = rawCache.values.mapNotNull { PumpLogEvent.normalize(it) }
            .filter { it.pumpTime != null }
            .sortedBy { it.pumpTime }
        if (events.isEmpty()) return@withLock "$uploads\n\nNo pump events held yet."
        fun secs(t: LocalDateTime): Long = t.toInstant(TimeZone.UTC).epochSeconds
        fun two(n: Long): String = n.toString().padStart(2, '0')
        val newest = events.last().pumpTime!!
        fun clock(t: LocalDateTime): String {
            val time = "${two(t.hour.toLong())}:${two(t.minute.toLong())}:${two(t.second.toLong())}"
            return if (t.date == newest.date) time else "${t.date.toString().substring(5)} $time"
        }
        fun gap(seconds: Long): String = "${seconds / 60}:${two(seconds % 60)}"
        fun number(e: PumpLogEvent, key: String): String =
            e.num(key)?.let { com.pumpdash.core.presentation.Words.trimmed(it) } ?: "none"
        val phone = TimeZone.currentSystemDefault()
        val upload = (state?.get("lastUploadTime") as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.let { runCatching { Instant.parse(it) }.getOrNull() }

        val lines = mutableListOf(uploads, "", "PUMP EVENTS")
        lines += "Events held: ${events.size}, ${clock(events.first().pumpTime!!)} to ${clock(newest)} (pump clock)"
        lines += "Tandem's newest event: ${lastSeenMax ?: "unknown"}"
        lines += "Pump uploaded to Tandem Source: ${upload?.toLocalDateTime(phone)?.let { clock(it) } ?: "unknown"} (phone clock)"
        lines += "Last check of Tandem: ${policy.lastPolledAt?.toLocalDateTime(phone)?.let { clock(it) } ?: "not yet"} (phone clock)"
        lines += ""
        for ((code, list) in events.groupBy { it.code }.entries.sortedBy { it.key }) {
            val times = list.mapNotNull { it.pumpTime }
            val inHour = times.count { secs(newest) - secs(it) < 3600 }
            val gaps = times.takeLast(6).zipWithNext { a, b -> gap(secs(b) - secs(a)) }
            var line = "$code ${list.first().name.removePrefix("LID_")}: newest ${clock(times.last())}, $inHour in the last hour"
            if (gaps.isNotEmpty()) line += ", gaps ${gaps.joinToString(" ")}"
            lines += line
        }
        val iob = events.filter { it.code == 81 }.takeLast(8).reversed()
        if (iob.isNotEmpty()) {
            lines += ""
            lines += "IOB reports (event 81), newest first:"
            iob.forEach { e ->
                lines += "  ${clock(e.pumpTime!!)}  iob ${number(e, "iob")}  basal ${number(e, "lastBasalRate")} u/h  day basal ${number(e, "dailyTotalBasal")} u"
            }
        }
        val boluses = events.filter { it.code == 20 }.takeLast(3).reversed()
        if (boluses.isNotEmpty()) {
            lines += ""
            lines += "Boluses completed (event 20), newest first:"
            boluses.forEach { e ->
                lines += "  ${clock(e.pumpTime!!)}  delivered ${number(e, "insulinDelivered")} u  iob ${number(e, "iob")}"
            }
        }
        lines += iobAnalysis(events, ::clock, ::secs)
        lines.joinToString("\n")
    }

    /**
     * Over every event held (about a week): how often the pump reports its IOB
     * (event 81), split by whether the report before was above 0 or at 0, and
     * every time IOB went from 0 to above 0. A rise is explained when a bolus
     * (completed, extended, or requested) falls between the report at 0 and the
     * next one; an unexplained rise would mean IOB can climb from 0 with no
     * bolus, from Control-IQ's basal alone. Debug builds only.
     */
    private fun iobAnalysis(
        events: List<PumpLogEvent>,
        clock: (LocalDateTime) -> String,
        secs: (LocalDateTime) -> Long,
    ): List<String> {
        val reports = events.filter { it.code == 81 && it.num("iob") != null }
        if (reports.size < 2) return emptyList()
        fun iob(e: PumpLogEvent) = e.num("iob") ?: 0.0
        fun minutes(gaps: List<Long>): String = if (gaps.isEmpty()) "none" else
            gaps.groupingBy { (it + 30) / 60 }.eachCount().entries
                .sortedByDescending { it.value }.take(6)
                .joinToString(", ") { "${it.key} min x${it.value}" }
        val afterAbove = mutableListOf<Long>()
        val afterZero = mutableListOf<Long>()
        reports.zipWithNext { a, b ->
            val gap = secs(b.pumpTime!!) - secs(a.pumpTime!!)
            if (iob(a) > 0.0) afterAbove += gap else afterZero += gap
        }
        val lines = mutableListOf("", "IOB ANALYSIS (every event held)")
        lines += "IOB reports (event 81): ${reports.size}, ${clock(reports.first().pumpTime!!)} to ${clock(reports.last().pumpTime!!)}"
        lines += "  gap to the next report when IOB was above 0: ${minutes(afterAbove)}"
        lines += "  gap to the next report when IOB was 0: ${minutes(afterZero)}"
        lines += "  reports on a minute ending in 0: ${reports.count { it.pumpTime!!.minute % 10 == 0 }} of ${reports.size}"

        // Every IOB the pump states: event 81 and each completed bolus (event 20).
        val carriers = events.filter { (it.code == 81 || it.code == 20) && it.num("iob") != null }
        val bolusCodes = setOf(20, 21, 59, 64, 66)
        val rises = carriers.zipWithNext().filter { (a, b) -> iob(a) <= 0.0 && iob(b) > 0.0 }
        val unexplained = rises.filter { (a, b) ->
            b.code != 20 && events.none { it.code in bolusCodes && it.pumpTime!! > a.pumpTime!! && it.pumpTime!! <= b.pumpTime!! }
        }
        lines += "IOB rising from 0: ${rises.size} times. With a bolus before the next report: ${rises.size - unexplained.size}. With no bolus: ${unexplained.size}"
        unexplained.takeLast(12).reversed().forEach { (a, b) ->
            val rates = events.filter { it.code == 279 && it.pumpTime!! > a.pumpTime!! && it.pumpTime!! <= b.pumpTime!! }
                .mapNotNull { it.num("commandedRate") }
            val basal = if (rates.isEmpty()) "" else
                ", Control-IQ basal ${com.pumpdash.core.presentation.Words.trimmed(rates.min() / 1000)} to ${com.pumpdash.core.presentation.Words.trimmed(rates.max() / 1000)} u/h"
            lines += "  ${clock(a.pumpTime!!)} iob 0 then ${clock(b.pumpTime!!)} iob ${com.pumpdash.core.presentation.Words.trimmed(iob(b))}$basal"
        }
        return lines
    }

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
                fetchEvents(now, forceFull = false, maxEvent = maxEvent)
                // Marked fetched only once applied, so a failed pull retries on the next poll.
                lastMaxEvent = maxEvent
            } else {
                // Nothing new uploaded: the mode search need not wait for the next upload.
                val pid = pumperId
                val dev = deviceId
                if (pid != null && dev != null && dev == cacheDevice && rawCache.isNotEmpty()) lookBackForModeIfDue(pid, dev, now)
            }
            if (isNew) lastSeenMax = maxEvent
            uploadLog.onCheck(now, meta.lastUploadedAt, newEvents = isNew)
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
            ?.filter { e ->
                (e.pumpTime?.date?.let { it >= minDate } ?: false) ||
                    e.code in PumpLogEvent.CGM_SESSION_CODES || e.code in PumpLogEvent.USER_MODE_CODES
            }
            ?: emptyList()
        return interpreter.interpret(events, metaOf(state["meta"] as? JsonObject), zone, now)
    }

    /** Full refetch of the event window. [days] is kept for the interface; the window is fixed. */
    override suspend fun sync(days: Int): SyncResult = lock.withLock {
        val now = clock()
        policy.markPolled(now)
        try {
            val meta = fetchMetadataLocked() ?: throw TandemApiException(200, "Tandem profile lists no pump with an upload")
            fetchEvents(now, forceFull = true, maxEvent = meta.maxDateWithEvents)
            uploadLog.onCheck(now, meta.lastUploadedAt, newEvents = meta.maxDateWithEvents != lastSeenMax)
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
        lastWideAt = null
        widesUnhelpful = 0
        widesOff = false
        lastPumpSwitchAt = null
        pendingPump = null
        pendingChecks = 0
        modeSearchedDevice = null
        modeFailedAt = null
        modeLookbacks = 0
        lateArrivals = 0
        widesRun = 0
        pumpSwitches = 0
        switchesHeld = 0
        client.traffic.clear()
        uploadLog.clear()
        policy.reset()
        policy.forgetUploads()
        cache?.clear()
    }

    /** Foreground hook: closes an open circuit so the next poll may run. */
    fun resume() = policy.resume()

    // --- profile -------------------------------------------------------------

    private var device: JsonObject? = null

    /**
     * Device discovery via the bff pumper profile, which lists every pump the
     * account has had. Only the pump in use is ever read: the one with the
     * newest upload, re-evaluated on every call so a replacement takes over
     * (see [choosePump]). Returns null when no pump has uploaded.
     */
    private suspend fun fetchMetadataLocked(): PumpMeta? {
        val pid = pumperId ?: client.auth.identity()?.pumperId?.also { pumperId = it }
            ?: throw AuthRequiredException("No Tandem identity; sign in first")
        val profile = client.pumperProfile(pid)
        val pumps = (profile["pumps"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
            .filter { it.str("lastUploadDate") != null }
        val newest = pumps.maxByOrNull { uploadOf(it) ?: Instant.DISTANT_PAST } ?: return null
        val best = choosePump(pumps, newest, clock())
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

    private fun uploadOf(pump: JsonObject): Instant? = parseTandemTime(pump.str("lastUploadDate"), zone)

    /**
     * The pump to read. A different pump takes over only once it has been the
     * newest upload for [SWITCH_CHECKS] checks in a row, at least
     * [SWITCH_LEAD] ahead of the one in use, and no sooner than
     * [SWITCH_MIN_GAP] after the last switch: each switch is a full pull, and
     * two pumps uploading side by side (a loaner, a replacement still paired)
     * must not flip back and forth. With no pump in use yet, or the one in use
     * gone from the profile, the newest is taken at once.
     */
    private fun choosePump(pumps: List<JsonObject>, newest: JsonObject, now: Instant): JsonObject {
        val newestId = newest.str("assignmentId")
        val current = deviceId?.let { id -> pumps.firstOrNull { it.str("assignmentId") == id } }
        if (current == null || newestId == deviceId) {
            if (current == null && deviceId != null) {
                lastPumpSwitchAt = now
                pumpSwitches += 1
            }
            pendingPump = null
            pendingChecks = 0
            return newest
        }
        pendingChecks = if (pendingPump == newestId) pendingChecks + 1 else 1
        pendingPump = newestId
        val newestAt = uploadOf(newest)
        val currentAt = uploadOf(current)
        val ahead = newestAt == null || currentAt == null || newestAt - currentAt >= SWITCH_LEAD
        val lastSwitch = lastPumpSwitchAt
        val rested = lastSwitch == null || now - lastSwitch >= SWITCH_MIN_GAP
        if (pendingChecks < SWITCH_CHECKS || !ahead || !rested) {
            switchesHeld += 1
            return current
        }
        pendingPump = null
        pendingChecks = 0
        lastPumpSwitchAt = now
        pumpSwitches += 1
        return newest
    }

    // --- events --------------------------------------------------------------

    /** What one incremental pull found: a pump clock change, and whether anything newer than the cache came. */
    private class Pull(val clockMoved: Boolean, val foundNew: Boolean)

    /**
     * Brings the cache up to date with as little as possible. Every pull asks
     * Tandem for only the types the app reads (eventCodes). A full pull runs
     * only when there is nothing usable to build on: the first pull after
     * sign-in, a different pump, or a cache more than 7 days behind.
     * Everything else is one small pull from [INCREMENTAL_OVERLAP] before the
     * newest cached event, plus:
     *  - after a pump clock change, one pull of the [CLOCK_WINDOW] around it;
     *  - when the profile reports new events but the small pull finds none
     *    and the profile's newest is no later than the cache (a pump clock
     *    set back), one [CLOCK_WINDOW] pull, at most hourly and switched off
     *    for good after two in a row find nothing.
     * Events older than the window are trimmed here on the phone, so there is
     * no daily full pull to keep the cache tidy.
     */
    private suspend fun fetchEvents(now: Instant, forceFull: Boolean, maxEvent: String?) {
        val pid = pumperId ?: throw AuthRequiredException("No Tandem identity; sign in first")
        val dev = deviceId ?: throw TandemApiException(200, "No Tandem pump to read events from")
        val minDate = windowStart(now)
        val maxDate = (now + 1.days).toLocalDateTime(TimeZone.UTC).date
        val floor = cacheFloor
        val newestDay = newestCached()?.let { PumpLogEvent.pumpTimeOf(it)?.date }
        val needsFull = forceFull ||
            rawCache.isEmpty() ||
            cacheDevice != dev ||
            floor == null || minDate < floor ||
            newestDay == null || newestDay < minDate
        if (needsFull) {
            pullFull(pid, dev, minDate, maxDate, now)
            return
        }
        val pull = pullIncremental(pid, dev, maxDate, INCREMENTAL_OVERLAP, TandemTraffic.EVENTS)
        when {
            // Events logged on the new clock can fall before the small pull's start.
            pull.clockMoved -> pullIncremental(pid, dev, maxDate, CLOCK_WINDOW, TandemTraffic.CLOCK_WINDOW)
            // New events, none found, and Tandem's newest is no later than what
            // is held: they are dated earlier than the pull reached (a pump
            // clock set back). An upload of only types the filter leaves out,
            // such as an alert, is dated after the newest held, so it never
            // sets this off.
            !pull.foundNew && !isPastCache(maxEvent) -> lookWider(pid, dev, maxDate, now)
        }
        lookBackForModeIfDue(pid, dev, now)
        trim(now)
    }

    /** The mode search on a small pull, or on a check with nothing new. A failure waits [MODE_RETRY_GAP]. */
    private suspend fun lookBackForModeIfDue(pid: String, dev: String, now: Instant) {
        if (!needsModeLookback(dev)) return
        val failed = modeFailedAt
        if (failed != null && now - failed < MODE_RETRY_GAP) return
        try {
            lookBackForMode(pid, dev, windowStart(now), sensorFrom = null, into = rawCache)
            modeFailedAt = null
        } catch (e: Exception) {
            // Sign-in and rate limits still stop the poll; anything else waits an hour.
            if (e is CancellationException || classify(e) == FailureKind.Auth || classify(e) == FailureKind.RateLimited) throw e
            modeFailedAt = now
        }
    }

    /** The profile's newest event time is later than the newest cached one. Unknown counts as later. */
    private fun isPastCache(maxEvent: String?): Boolean {
        val reported = maxEvent?.let { runCatching { LocalDateTime.parse(it.take(19)) }.getOrNull() } ?: return true
        val held = newestCached()?.let { PumpLogEvent.pumpTimeOf(it) } ?: return true
        return reported > held
    }

    /**
     * The 7-day window, in two filtered pulls: the last [RECENT_WINDOW] with
     * every type the app reads, and days 2 to 7 without the short-history
     * types (Control-IQ's basal rate and the pump's CGM readings, only shown
     * for a day). The sensor start can be older than the window (sessions run
     * about 10 days), so days 8 to 12 are searched for sensor events alone,
     * and only when the window holds no sensor start or stop and none is
     * already held for this pump.
     */
    private suspend fun pullFull(pid: String, dev: String, minDate: LocalDate, maxDate: LocalDate, now: Instant) {
        val cgmMin = (now - CGM_SESSION_LOOKBACK).toLocalDateTime(TimeZone.UTC).date
        // Pump-local, as the endpoint compares (Z kept for the validator).
        val recentStart = isoSeconds((now - RECENT_WINDOW).toLocalDateTime(zone)) + "Z"
        val older = client.pumpLogs(dev, pid, "${minDate}T00:00:00Z", recentStart, TandemTraffic.FULL, PumpLogEvent.LONG_HISTORY_CODES)
        val recent = client.pumpLogs(dev, pid, recentStart, "${maxDate}T23:59:59Z", TandemTraffic.FULL_RECENT, PumpLogEvent.KEPT_CODES)
        val fresh = LinkedHashMap<String, JsonObject>()
        var maxSeq = -1L
        for (e in older + recent) {
            PumpLogEvent.seqOf(e)?.let { if (it > maxSeq) maxSeq = it }
            val code = PumpLogEvent.codeOf(e)
            if (!PumpLogEvent.isKept(code)) continue
            val day = PumpLogEvent.pumpTimeOf(e)?.date
            if ((day != null && day >= minDate) || code in PumpLogEvent.CGM_SESSION_CODES) fresh[keyOf(e)] = e
        }
        // Sensor events and the newest mode switch already held for this pump still count.
        if (cacheDevice == dev) {
            rawCache.values.filter { isRecentSession(it, cgmMin) }.forEach { fresh[keyOf(it)] = it }
            newestMode(rawCache.values)?.let { fresh[keyOf(it)] = it }
        }
        // A full pull may search for the mode again, even if an earlier search found nothing.
        modeSearchedDevice = null
        val needsSensor = cgmMin < minDate && fresh.values.none { PumpLogEvent.codeOf(it) in PumpLogEvent.CGM_SESSION_CODES }
        val needsMode = fresh.values.none { PumpLogEvent.codeOf(it) in PumpLogEvent.USER_MODE_CODES }
        if (needsMode && !client.filterRefused) {
            // Its first request also covers the sensor lookback.
            lookBackForMode(pid, dev, minDate, sensorFrom = if (needsSensor) cgmMin else null, into = fresh)
        } else if (needsSensor) {
            client.pumpLogs(dev, pid, "${cgmMin}T00:00:00Z", "${minDate}T00:00:00Z", TandemTraffic.SENSOR_LOOKBACK, PumpLogEvent.CGM_SESSION_CODES)
                .filter { isRecentSession(it, cgmMin) }.forEach { fresh[keyOf(it)] = it }
        }
        rawCache = fresh
        cacheFloor = minDate
        cacheDevice = dev
        cacheMaxSeq = maxSeq
        lastFullFetch = now
    }

    /** No mode switch held for this pump, and no earlier search came up empty. */
    private fun needsModeLookback(dev: String): Boolean =
        !client.filterRefused && modeSearchedDevice != dev &&
            rawCache.values.none { PumpLogEvent.codeOf(it) in PumpLogEvent.USER_MODE_CODES }

    /**
     * The pump logs Sleep or Exercise (229) only when the mode changes, so a
     * mode left on for more than the 7-day window is not in it. This searches
     * back from [before] for the newest switch: [MODE_STEP_DAYS] per request,
     * newest first, at most [MODE_STEPS] requests, asking for 229 alone and
     * stopping at the first one found. With [sensorFrom], the first request
     * also asks for sensor events, in place of the separate sensor lookback.
     * Finding nothing means the mode has not changed in that time; the pump
     * is not searched again until the next full pull, and any later switch
     * arrives with the usual small pulls.
     */
    private suspend fun lookBackForMode(pid: String, dev: String, before: LocalDate, sensorFrom: LocalDate?, into: MutableMap<String, JsonObject>) {
        var end = before
        for (step in 0 until MODE_STEPS) {
            // Never a long unfiltered pull: if Tandem stops taking the filter, stop here.
            if (client.filterRefused) return
            val start = end.minus(MODE_STEP_DAYS, DateTimeUnit.DAY)
            val withSensor = step == 0 && sensorFrom != null
            val found = client.pumpLogs(
                dev, pid, "${start}T00:00:00Z", "${end}T00:00:00Z",
                if (withSensor) TandemTraffic.SENSOR_AND_MODE_LOOKBACK else TandemTraffic.MODE_LOOKBACK,
                if (withSensor) PumpLogEvent.USER_MODE_CODES + PumpLogEvent.CGM_SESSION_CODES else PumpLogEvent.USER_MODE_CODES,
            )
            modeLookbacks += 1
            if (withSensor && sensorFrom != null) found.filter { isRecentSession(it, sensorFrom) }.forEach { into[keyOf(it)] = it }
            val newest = newestMode(found)
            if (newest != null) {
                into[keyOf(newest)] = newest
                return
            }
            end = start
        }
        modeSearchedDevice = dev
    }

    /** The newest Sleep or Exercise switch, by sequence number. */
    private fun newestMode(events: Collection<JsonObject>): JsonObject? =
        events.filter { PumpLogEvent.codeOf(it) in PumpLogEvent.USER_MODE_CODES }.maxByOrNull { PumpLogEvent.seqOf(it) ?: -1L }

    private fun isRecentSession(e: JsonObject, cgmMin: LocalDate): Boolean {
        if (PumpLogEvent.codeOf(e) !in PumpLogEvent.CGM_SESSION_CODES) return false
        val day = PumpLogEvent.pumpTimeOf(e)?.date ?: return false
        return day >= cgmMin
    }

    /** Newest cached event by sequence, not by time: after a backward pump clock change it carries the new clock. */
    private fun newestCached(): JsonObject? = rawCache.values.maxByOrNull { PumpLogEvent.seqOf(it) ?: -1L }

    /**
     * Pulls from [overlap] before the newest cached event, filtered to the
     * types the app reads, and merges by sequence number. Reports a clock
     * change and whether anything newer than the cache came. An event older
     * than the newest held that was not held yet arrived late; the overlap
     * picks it up, and the debug report counts it.
     */
    private suspend fun pullIncremental(pid: String, dev: String, maxDate: LocalDate, overlap: Duration, kind: String): Pull {
        val none = Pull(clockMoved = false, foundNew = false)
        val newest = newestCached() ?: return none
        val newestAt = PumpLogEvent.pumpTimeOf(newest) ?: return none
        // The endpoint compares bounds against naive pump-local times, so the
        // pump-local value goes in as-is (Z kept for the validator).
        val start = isoSeconds(newestAt.shift(-overlap)) + "Z"
        val all = client.pumpLogs(dev, pid, start, "${maxDate}T23:59:59Z", kind, PumpLogEvent.KEPT_CODES)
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
            val key = keyOf(e)
            if (seq != null && seq <= prevMax && key !in rawCache) lateArrivals += 1
            rawCache[key] = e
        }
        return Pull(clockMoved, foundNew = cacheMaxSeq > prevMax)
    }

    /**
     * One [CLOCK_WINDOW] pull when the profile reports events the small pull
     * could not reach. At most hourly; off for good after two find nothing.
     */
    private suspend fun lookWider(pid: String, dev: String, maxDate: LocalDate, now: Instant) {
        if (widesOff) return
        val last = lastWideAt
        if (last != null && now - last < WIDE_MIN_GAP) return
        lastWideAt = now
        widesRun += 1
        val pull = pullIncremental(pid, dev, maxDate, CLOCK_WINDOW, TandemTraffic.WIDE)
        if (pull.foundNew) {
            widesUnhelpful = 0
        } else {
            widesUnhelpful += 1
            if (widesUnhelpful >= 2) widesOff = true
        }
    }

    /**
     * Drop what the app no longer shows: events older than the window, sensor
     * events older than the lookback, and the short-history types (basal rate,
     * pump CGM) older than [RECENT_WINDOW]. The newest mode switch always stays.
     */
    private fun trim(now: Instant) {
        val minDate = windowStart(now)
        val cgmMin = (now - CGM_SESSION_LOOKBACK).toLocalDateTime(TimeZone.UTC).date
        val recentFrom = (now - RECENT_WINDOW).toLocalDateTime(zone)
        val modeKey = newestMode(rawCache.values)?.let { keyOf(it) }
        val kept = LinkedHashMap<String, JsonObject>()
        for ((k, e) in rawCache) {
            val at = PumpLogEvent.pumpTimeOf(e)
            val day = at?.date
            val oldShort = at != null && at < recentFrom && PumpLogEvent.codeOf(e) in PumpLogEvent.SHORT_HISTORY_CODES
            if (k == modeKey || (!oldShort && (day == null || day >= minDate || isRecentSession(e, cgmMin)))) kept[k] = e
        }
        if (kept.size != rawCache.size) rawCache = kept
        val floor = cacheFloor
        if (floor == null || floor < minDate) cacheFloor = minDate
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
            lastWideAt?.let { put("lastWideAt", it.toString()) }
            put("widesUnhelpful", widesUnhelpful)
            put("widesOff", widesOff)
            lastPumpSwitchAt?.let { put("lastPumpSwitchAt", it.toString()) }
            modeSearchedDevice?.let { put("modeSearchedDevice", it) }
            put("cadenceGapsSeconds", JsonArray(policy.cadenceGaps.map { JsonPrimitive(it.inWholeSeconds) }))
            put("openUploadAgesSeconds", JsonArray(policy.openUploadAges.map { JsonPrimitive(it.inWholeSeconds) }))
            put("uploadLog", uploadLog.toJson())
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
        lastWideAt = saved.str("lastWideAt")?.let { runCatching { Instant.parse(it) }.getOrNull() }
        widesUnhelpful = (saved["widesUnhelpful"] as? JsonPrimitive)?.longOrNull?.toInt() ?: 0
        widesOff = saved.str("widesOff") == "true"
        lastPumpSwitchAt = saved.str("lastPumpSwitchAt")?.let { runCatching { Instant.parse(it) }.getOrNull() }
        modeSearchedDevice = saved.str("modeSearchedDevice")
        (saved["cadenceGapsSeconds"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.longOrNull?.seconds }
            ?.let { policy.restoreCadence(it) }
        (saved["openUploadAgesSeconds"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.longOrNull?.seconds }
            ?.let { policy.restoreOpenUploadAges(it) }
        uploadLog.restore(saved["uploadLog"] as? JsonArray)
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
         * once hourly is learned. Once the 5-minute rhythm is learned, the
         * first look is at the middle of the window the next upload lands in
         * and a second at its end, then every 5 minutes. With
         * [PollingPolicy.fastOverride] on (Sugarmate taken as linked, as PumpDash
         * does), the base is 5 minutes and an hourly rhythm never makes it wait,
         * so pump data is never checked less often than every 5 minutes.
         *
         * Courtesy limits: never two checks within 90 seconds, a forced check
         * (app opened) never within a minute of the last, and never more than
         * 20 checks in any hour.
         */
        val PUMP_POLICY = PollingConfig(
            baseInterval = 15.minutes,
            fastBaseInterval = 5.minutes,
            minInterval = 90.seconds,
            forceMinInterval = 60.seconds,
            maxPollsPerHour = 20,
            maxInterval = 2.hours,
            uploadGrace = 2.minutes,
            jitterFraction = 0.05,
            cadenceWindow = 24,
            rhythm = RhythmConfig(
                probes = listOf(5.minutes + 45.seconds, 7.minutes + 15.seconds),
                windowStartFraction = 0.5,
                stepMin = 90.seconds,
                stepMax = 150.seconds,
                lateInterval = 5.minutes,
                overdueInterval = 5.minutes,
                overdueAfter = 15.minutes,
            ),
        )

        /** The mode lookback asks for this many days per request... */
        const val MODE_STEP_DAYS = 30

        /** ...in at most this many requests (180 days). */
        const val MODE_STEPS = 6

        /** A mode lookback that failed on a small pull is tried again no sooner than this. */
        val MODE_RETRY_GAP: Duration = 1.hours

        /** CGM sessions run about 10 days plus grace, longer than the state window. */
        val CGM_SESSION_LOOKBACK: Duration = 12.days

        /**
         * Small pulls start this far before the newest cached event, for events
         * logged slightly out of order.
         */
        val INCREMENTAL_OVERLAP: Duration = 30.minutes

        /** After a pump clock change, one pull this far back covers a DST shift or a day's travel. */
        val CLOCK_WINDOW: Duration = 26.hours

        /** The short-history types (basal rate, pump CGM) are pulled and kept for this long. */
        val RECENT_WINDOW: Duration = 26.hours

        /** Wide checks are at least this far apart. */
        val WIDE_MIN_GAP: Duration = 1.hours

        /** A different pump takes over only after this many checks in a row as the newest upload... */
        const val SWITCH_CHECKS = 2

        /** ...this far ahead of the current pump's upload... */
        val SWITCH_LEAD: Duration = 10.minutes

        /** ...and at most once in this long. Each switch is a full pull. */
        val SWITCH_MIN_GAP: Duration = 1.hours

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
