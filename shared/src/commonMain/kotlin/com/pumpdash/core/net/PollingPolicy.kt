package com.pumpdash.core.net

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.concurrent.Volatile
import kotlin.math.floor
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Tunables for [PollingPolicy]. Defaults are deliberately conservative, a few
 * polls an hour; each source tunes its own (the pump's is
 * [com.pumpdash.core.tandem.TandemSourceProvider.PUMP_POLICY]).
 */
data class PollingConfig(
    /** Interval when nothing better is known. */
    val baseInterval: Duration = 15.minutes,
    /**
     * Base interval while [PollingPolicy.fastOverride] is on (uploads are
     * taken to come about every 5 minutes). Null keeps [baseInterval].
     */
    val fastBaseInterval: Duration? = null,
    /** Hard floor between two polls, whatever the cadence model says. */
    val minInterval: Duration = 5.minutes,
    /**
     * Floor for a forced poll (app opened, just signed in), which skips the
     * schedule but never comes sooner than this after the last poll.
     */
    val forceMinInterval: Duration = Duration.ZERO,
    /**
     * Most polls in any rolling hour, forced ones included. Past it nothing
     * runs until the oldest of them is an hour old. Null means no cap.
     */
    val maxPollsPerHour: Int? = null,
    /** Hard ceiling; guards against a cadence model gone wrong. */
    val maxInterval: Duration = 2.hours,
    /** How long after an expected upload to look for it. */
    val uploadGrace: Duration = 2.minutes,
    /** First backoff step after a failure. */
    val backoffInitial: Duration = 1.minutes,
    /** Backoff ceiling. */
    val backoffMax: Duration = 1.hours,
    /** Jitter as a fraction of the interval, both directions. */
    val jitterFraction: Double = 0.15,
    /** Consecutive failures that open the circuit. */
    val circuitThreshold: Int = 6,
    /** Upload timestamps kept for cadence learning. */
    val cadenceWindow: Int = 12,
    /** Multiplier applied to the base interval after each 429. Capped at [rateLimitMaxMultiplier]. */
    val rateLimitMultiplier: Double = 2.0,
    val rateLimitMaxMultiplier: Double = 8.0,
    /**
     * When an expected upload is late, retry this often for [overdueRetryLimit]
     * polls before dropping back to the base interval. Null disables it. Meant
     * for sources with a tight, regular cadence (a CGM every five minutes),
     * not for the pump, whose uploads are loose.
     */
    val overdueRetryInterval: Duration? = null,
    val overdueRetryLimit: Int = 3,
    /**
     * Learn the uploads' rhythm (period and spread) and poll across the window
     * the next one is learned to land in. Null keeps the plain median cadence.
     */
    val rhythm: RhythmConfig? = null,
    /**
     * After a rejected password, the saved one is tried again only after these
     * waits, then never: enough to ride out a temporary lock or a network
     * hiccup, too few to lock an account whose password really changed.
     * Empty (the default) stops at the first rejection, which is right for a
     * token-based sign-in where retrying cannot help.
     */
    val authRetryDelays: List<Duration> = emptyList(),
)

/**
 * Tunables for learning an upload rhythm that is regular but not exact: the
 * pump through Sugarmate uploads about every 5 minutes, give or take. The
 * period is the mean of recent single gaps; the spread is their 10th..90th
 * percentile less the period. See [PollingPolicy.learnRhythm].
 */
data class RhythmConfig(
    /** Newest gaps the rough period comes from, so a cadence switch takes over within a few uploads. */
    val periodSamples: Int = 9,
    /**
     * Gaps under [shortCutoff] or over [mergeCutoff] rough periods stay out:
     * the other cadence (an hourly gap is 12 five-minute periods), or a gap
     * spanning a skipped upload or two that landed between polls.
     */
    val shortCutoff: Double = 0.15,
    val mergeCutoff: Double = 1.9,
    /** Fewer usable gaps than this: [defaultEarly]..[defaultLate] stands in for the spread. */
    val spreadMinSamples: Int = 6,
    val defaultEarly: Duration = (-90).seconds,
    val defaultLate: Duration = 90.seconds,
    /** Poll this long after an upload could have landed. */
    val lag: Duration = 15.seconds,
    /**
     * Where in the landing window the first poll goes: 0 at its start (the
     * 10th percentile), 0.5 at its middle. Later starts take fewer polls to
     * find an upload, at the cost of seeing an early one a little later.
     */
    val windowStartFraction: Double = 0.0,
    /** Spacing of the polls across the landing window: a third of its width, within these. */
    val stepMin: Duration = 45.seconds,
    val stepMax: Duration = 90.seconds,
    /** Periods at or under this get the window schedule; slower ones the plain one. */
    val windowMaxPeriod: Duration = 15.minutes,
    /** Past the window, poll this often for one more period (late, or skipped and the next one due). */
    val lateInterval: Duration = 1.minutes,
    /** Then this often until [overdueAfter] since the last upload, then the base interval. */
    val overdueInterval: Duration = 3.minutes,
    val overdueAfter: Duration = 30.minutes,
    /**
     * While the period is unknown or over [probeAbove], poll at these offsets
     * after each upload, then every base interval. Polling slower than the
     * uploads only ever shows the newest one, so the measured gaps would be
     * the poll interval and a faster cadence could never be learned; looks
     * where the next fast upload would land find it at the first one.
     */
    val probes: List<Duration> = emptyList(),
    val probeAbove: Duration = 7.minutes + 30.seconds,
)

/** A learned upload rhythm: the period, and how early/late uploads land against it (10th/90th percentile). */
data class UploadRhythm(
    val period: Duration,
    val early: Duration,
    val late: Duration,
    /** Gaps the spread came from; under [RhythmConfig.spreadMinSamples] it is the default. */
    val samples: Int,
)

enum class FailureKind {
    /** DNS, timeout, connection reset. Probably us or the network. */
    Network,
    /** 5xx. Their side is unhappy; back off. */
    Server,
    /** 429 or 503 with Retry-After. Back off and stay slower. */
    RateLimited,
    /** 401/403 after refresh. Polling cannot help; user must sign in. */
    Auth,
}

enum class PollingState {
    /** Polling on the normal schedule. */
    Active,
    /** Recent failure; waiting out a backoff. */
    BackingOff,
    /** Too many failures in a row. Nothing scheduled until [PollingPolicy.resume]. */
    Open,
    /** Auth failure with no retries left. Nothing scheduled until the user signs in again. */
    NeedsSignIn,
}

/**
 * Decides *when* a provider may next talk to a third-party server, and
 * nothing else. It has no clock and does no I/O; the caller reports what
 * happened and asks when to try again. That keeps every courtesy rule in one
 * place and every one of them testable on the JVM.
 *
 * Rules enforced:
 *  - never poll faster than [PollingConfig.minInterval], nor more than
 *    [PollingConfig.maxPollsPerHour] times in any hour;
 *  - once upload cadence is known, poll just after the next expected upload
 *    rather than on a fixed timer; with [PollingConfig.rhythm], learn how
 *    early or late uploads land and spread polls across that window;
 *  - exponential backoff with jitter on network and server errors;
 *  - `Retry-After` honoured verbatim, and each rate-limit response slows the
 *    base interval until [reset];
 *  - a circuit breaker opens after [PollingConfig.circuitThreshold]
 *    consecutive failures, and only [resume] (app foregrounded) closes it;
 *  - an auth failure stops polling outright; only [reset] restarts it.
 */
class PollingPolicy(
    val config: PollingConfig = PollingConfig(),
    private val random: Random = Random.Default,
) {
    var state: PollingState = PollingState.Active
        private set

    var consecutiveFailures: Int = 0
        private set

    private var rateLimitFactor: Double = 1.0
    private var backoff: Duration = Duration.ZERO
    private var lastPollAt: Instant? = null
    private var nextAllowedAt: Instant? = null
    private var lastUploadAt: Instant? = null
    private var overdueRetriesUsed: Int = 0
    private var authRetriesUsed: Int = 0
    private val uploadGaps = ArrayDeque<Duration>()

    /**
     * Start times of the polls in the last hour, for [PollingConfig.maxPollsPerHour].
     * Replaced, never changed, since the UI reads it through [nextPollAt].
     */
    @Volatile
    private var recentPolls: List<Instant> = emptyList()

    /** Copy of [uploadGaps] for readers on other threads (the UI); replaced, never changed. */
    @Volatile
    private var gapsView: List<Duration> = emptyList()

    /** The newest upload judged by [recordOpenSighting], so one upload is never judged twice. */
    private var lastSightedUpload: Instant? = null
    private val openAges = ArrayDeque<Duration>()

    @Volatile
    private var openAgesView: List<Duration> = emptyList()

    /** The service refused the credentials; a retry may be scheduled, or polling has stopped. */
    var authRejected: Boolean = false
        private set

    /**
     * Uploads are taken to come about every 5 minutes (Sugarmate linked to
     * Tandem Source; PumpDash assumes it): poll on [PollingConfig.fastBaseInterval]
     * and never wait for a slow upload, whatever rhythm has been learned so far.
     */
    @Volatile
    var fastOverride: Boolean = false
        set(value) {
            field = value
            // Turned on: the next poll comes on the fast schedule, not after the
            // slow upload the current schedule is waiting for.
            val fast = config.fastBaseInterval
            val last = lastPollAt
            val next = nextAllowedAt
            if (value && fast != null && state == PollingState.Active && last != null && next != null && next > last + fast) {
                nextAllowedAt = last + fast
            }
        }

    /**
     * The upload interval seen so far: the learned rhythm's period once there
     * is one, else the median of the newest gaps (one is enough), else null.
     * Answers within the first hour, where [learnedCadence] needs three gaps.
     */
    val observedCadence: Duration?
        get() {
            rhythm?.let { return it.period }
            val recent = gapsView.takeLast(config.rhythm?.periodSamples ?: config.cadenceWindow)
            return if (recent.isEmpty()) null else median(recent)
        }

    /**
     * Median gap between the observed uploads, or null before two uploads have
     * been seen. With [PollingConfig.rhythm], the learned rhythm's period (null
     * before three gaps).
     */
    val learnedCadence: Duration?
        get() {
            if (config.rhythm != null) return rhythm?.period
            val gaps = gapsView
            if (gaps.size < 2) return null
            return median(gaps)
        }

    /** The learned upload rhythm, or null without [PollingConfig.rhythm] or before three gaps. */
    val rhythm: UploadRhythm?
        get() = config.rhythm?.let { learnRhythm(gapsView, it, config.minInterval, config.maxInterval) }

    /** The gaps [learnedCadence] is the median of, oldest first. */
    val cadenceGaps: List<Duration>
        get() = gapsView

    /**
     * How old the newest upload was at the first poll after each time the app
     * opened, oldest first, one per upload. Polls while the app stays open
     * are timed to the uploads, but the moment someone opens the app is not,
     * so these ages show the upload rhythm even to someone who only glances:
     * every 5 minutes keeps them under about 8 minutes, hourly mostly does not.
     */
    val openUploadAges: List<Duration>
        get() = openAgesView

    /** Seed [openUploadAges] from a previous run. Ignored once this run has its own. */
    fun restoreOpenUploadAges(ages: List<Duration>) {
        if (openAges.isNotEmpty()) return
        ages.filter { !it.isNegative() }.takeLast(OPEN_AGES_KEPT).forEach { openAges.addLast(it) }
        openAgesView = openAges.toList()
    }

    /**
     * Seed the cadence from a previous run's [cadenceGaps], so a relaunch
     * keeps the learned rhythm instead of relearning it from the base
     * interval. Only gaps; the last upload is relearned at the first poll, so
     * the time the app was closed never counts as a gap. Ignored once this
     * run has learned gaps of its own.
     */
    fun restoreCadence(gaps: List<Duration>) {
        if (uploadGaps.isNotEmpty()) return
        gaps.filter { it >= config.minInterval }.takeLast(config.cadenceWindow).forEach { uploadGaps.addLast(it) }
        gapsView = uploadGaps.toList()
    }

    /**
     * Forget every upload seen (sign-out), so the next account's pump is
     * learned afresh. [fastOverride] is kept.
     */
    fun forgetUploads() {
        uploadGaps.clear()
        gapsView = emptyList()
        openAges.clear()
        openAgesView = emptyList()
        lastSightedUpload = null
        lastUploadAt = null
        overdueRetriesUsed = 0
    }

    /** Base interval after any rate-limit slowdown. */
    val effectiveBaseInterval: Duration
        get() {
            val base = if (fastOverride) config.fastBaseInterval ?: config.baseInterval else config.baseInterval
            return (base * rateLimitFactor).coerceAtMost(config.maxInterval)
        }

    /** When the last poll started, or null before the first. */
    val lastPolledAt: Instant? get() = lastPollAt

    /** Call before each poll so the floor between polls is enforced. */
    fun markPolled(now: Instant) {
        lastPollAt = now
        recentPolls = recentPolls.filter { now - it < 1.hours } + now
    }

    /** Polls started within the hour before [now]. */
    fun pollsInLastHour(now: Instant): Int = recentPolls.count { now - it < 1.hours }

    /** When the hourly cap next allows a poll, or null when it is not in the way. */
    private fun capFreesAt(): Instant? {
        val max = config.maxPollsPerHour ?: return null
        val polls = recentPolls
        if (max <= 0 || polls.size < max) return null
        return polls[polls.size - max] + 1.hours
    }

    private fun capAllows(now: Instant): Boolean = capFreesAt()?.let { now >= it } ?: true

    /**
     * Feed upload timestamps the poll revealed, oldest first, so cadence is
     * learned from every upload rather than only the newest per poll. Then
     * call [onSuccess] with the newest (or null).
     */
    fun noteUploads(uploads: Iterable<Instant>) {
        uploads.sorted().forEach { recordUpload(it) }
    }

    /**
     * A poll finished cleanly. [uploadAt] is the newest upload timestamp the
     * server reported, if any; repeating the same one is fine and is ignored.
     * [newestUpload] is the newest upload even when it is not counted as one
     * (no new events): it anchors the next gap after the app opens.
     */
    fun onSuccess(now: Instant, uploadAt: Instant? = null, newestUpload: Instant? = uploadAt) {
        consecutiveFailures = 0
        backoff = Duration.ZERO
        authRejected = false
        authRetriesUsed = 0
        if (state != PollingState.NeedsSignIn) state = PollingState.Active
        // The first upload seen since the app opened: its age is a fair sample.
        val opening = lastUploadAt == null
        if (opening && newestUpload != null) recordOpenSighting(now, newestUpload)
        if (uploadAt != null) recordUpload(uploadAt)
        else if (opening && newestUpload != null) lastUploadAt = newestUpload
        nextAllowedAt = now + jittered(scheduleInterval(now))
    }

    /** A poll failed. [retryAfter] is the server's `Retry-After`, if it sent one. */
    fun onFailure(now: Instant, kind: FailureKind, retryAfter: Duration? = null) {
        if (kind == FailureKind.Auth) {
            authRejected = true
            val delays = config.authRetryDelays
            if (authRetriesUsed < delays.size) {
                state = PollingState.BackingOff
                nextAllowedAt = now + delays[authRetriesUsed]
                authRetriesUsed += 1
                return
            }
            state = PollingState.NeedsSignIn
            nextAllowedAt = null
            return
        }
        consecutiveFailures += 1
        if (kind == FailureKind.RateLimited) {
            rateLimitFactor = (rateLimitFactor * config.rateLimitMultiplier)
                .coerceAtMost(config.rateLimitMaxMultiplier)
        }
        if (consecutiveFailures >= config.circuitThreshold) {
            state = PollingState.Open
            nextAllowedAt = null
            return
        }
        state = PollingState.BackingOff
        backoff = if (backoff == Duration.ZERO) config.backoffInitial else (backoff * 2).coerceAtMost(config.backoffMax)
        val wait = if (retryAfter != null) maxOf(retryAfter, backoff) else jittered(backoff)
        nextAllowedAt = now + wait
    }

    /**
     * When the next poll may run. Null means "not until something changes":
     * the circuit is open or the user needs to sign in.
     */
    fun nextPollAt(): Instant? = when (state) {
        PollingState.Open, PollingState.NeedsSignIn -> null
        else -> {
            val floor = lastPollAt?.plus(config.minInterval)
            val next = nextAllowedAt
            val scheduled = when {
                next == null && floor == null -> null
                next == null -> floor
                floor == null -> next
                else -> maxOf(next, floor)
            }
            val cap = capFreesAt()
            if (scheduled != null && cap != null) maxOf(scheduled, cap) else scheduled
        }
    }

    /** True if a poll started at [now] would respect every rule. */
    fun mayPoll(now: Instant): Boolean {
        if (state == PollingState.Open || state == PollingState.NeedsSignIn) return false
        val floor = lastPollAt?.plus(config.minInterval)
        if (floor != null && now < floor) return false
        if (!capAllows(now)) return false
        val next = nextAllowedAt
        return next == null || now >= next
    }

    /**
     * Whether a poll on opening the app may skip the schedule. Never while
     * credentials stand rejected: resending a rejected password on every app
     * open is how accounts get locked.
     */
    fun mayForcePoll(now: Instant): Boolean = when {
        state == PollingState.NeedsSignIn -> false
        authRejected -> mayPoll(now)
        !capAllows(now) -> false
        else -> lastPollAt?.let { now - it >= config.forceMinInterval } ?: true
    }

    /**
     * App came to the foreground. Closes an open circuit and allows one poll
     * (still subject to [PollingConfig.minInterval]). Does nothing for
     * [PollingState.NeedsSignIn]; only [reset] clears that.
     */
    fun resume() {
        // Uploads made while the app was away were not seen, so the next one
        // seen must not count as one long gap (an every-5-minutes pump would
        // look hourly to someone who only glances).
        lastUploadAt = null
        if (state == PollingState.Open) {
            state = PollingState.Active
            consecutiveFailures = 0
            backoff = Duration.ZERO
            nextAllowedAt = null
        }
    }

    /** Forget when the last poll ran so the next check is allowed at once. For the debug end-session button. */
    fun allowNextPollNow() {
        lastPollAt = null
        nextAllowedAt = null
    }

    /** User signed in again or explicitly reset. Forgets the rate-limit slowdown too. */
    fun reset() {
        state = PollingState.Active
        authRejected = false
        authRetriesUsed = 0
        consecutiveFailures = 0
        backoff = Duration.ZERO
        rateLimitFactor = 1.0
        nextAllowedAt = null
    }

    /** Upload-cadence stats, in the shape [com.pumpdash.core.provider.PumpProvider.patternSummary] returns. */
    fun summary(): JsonObject = buildJsonObject {
        put("state", state.name)
        put("consecutiveFailures", consecutiveFailures)
        put("authRejected", authRejected)
        put("rateLimitFactor", rateLimitFactor)
        put("baseIntervalSeconds", effectiveBaseInterval.inWholeSeconds)
        put("uploadsObserved", uploadGaps.size + (if (lastUploadAt != null) 1 else 0))
        learnedCadence?.let { put("cadenceSeconds", it.inWholeSeconds) }
        rhythm?.let {
            put("rhythmEarlySeconds", it.early.inWholeSeconds)
            put("rhythmLateSeconds", it.late.inWholeSeconds)
            put("rhythmSamples", it.samples)
        }
        lastUploadAt?.let { put("lastUploadAt", it.toString()) }
        nextPollAt()?.let { put("nextPollAt", it.toString()) }
    }

    // --- internals ---------------------------------------------------------

    private fun recordOpenSighting(now: Instant, at: Instant) {
        val prev = lastSightedUpload
        if (prev != null && at <= prev) return
        lastSightedUpload = at
        openAges.addLast((now - at).coerceAtLeast(Duration.ZERO))
        while (openAges.size > OPEN_AGES_KEPT) openAges.removeFirst()
        openAgesView = openAges.toList()
    }

    private fun recordUpload(at: Instant) {
        val prev = lastUploadAt
        if (prev != null && at <= prev) return
        overdueRetriesUsed = 0
        if (prev != null) {
            val gap = at - prev
            // Gaps under the floor are the same upload seen twice with a skewed
            // clock, or a manual double upload. Neither says anything about cadence.
            if (gap >= config.minInterval) {
                uploadGaps.addLast(gap)
                while (uploadGaps.size > config.cadenceWindow) uploadGaps.removeFirst()
                gapsView = uploadGaps.toList()
            }
        }
        lastUploadAt = at
    }

    /**
     * Interval to the next poll. With a rhythm: the probes while it is unknown
     * or slow, the landing window once it is fast. A slow rhythm then waits
     * for just past its next expected upload, unless [fastOverride] is on,
     * when it polls on the base interval instead. Without one: just past the
     * next expected upload when the cadence is known and that moment is still
     * ahead, else the base.
     */
    private fun scheduleInterval(now: Instant): Duration {
        val cadence = learnedCadence
        val last = lastUploadAt
        val base = effectiveBaseInterval
        val rc = config.rhythm
        if (rc != null && last != null) {
            val since = now - last
            val r = rhythm
            if (r == null || r.period > rc.probeAbove) {
                rc.probes.sorted().firstOrNull { since < it }
                    ?.let { return (it - since).coerceIn(config.minInterval, config.maxInterval) }
            }
            if (r != null && r.period <= rc.windowMaxPeriod) {
                return windowInterval(since, r, rc, base).coerceIn(config.minInterval, config.maxInterval)
            }
            if (r != null && fastOverride) return base.coerceIn(config.minInterval, config.maxInterval)
        }
        if (cadence == null || last == null) return base
        val expected = last + cadence + config.uploadGrace
        val untilExpected = expected - now
        if (untilExpected <= config.minInterval) {
            // Expected upload is overdue. A few quick retries if configured,
            // then the base interval so a late upload is caught without
            // polling every minute for it.
            val retry = config.overdueRetryInterval
            if (retry != null && overdueRetriesUsed < config.overdueRetryLimit) {
                overdueRetriesUsed += 1
                return retry.coerceIn(config.minInterval, config.maxInterval)
            }
            return minOf(base, cadence).coerceIn(config.minInterval, config.maxInterval)
        }
        return untilExpected.coerceIn(config.minInterval, config.maxInterval)
    }

    /**
     * The window the next upload is learned to land in runs from period +
     * early to period + late (plus the lag), [since] the last one. The first
     * poll goes [RhythmConfig.windowStartFraction] of the way in, the rest
     * spread across what is left; past it every [RhythmConfig.lateInterval] for one
     * more period, then [RhythmConfig.overdueInterval], then the base.
     */
    private fun windowInterval(since: Duration, r: UploadRhythm, rc: RhythmConfig, base: Duration): Duration {
        val start = r.period + r.early + (r.late - r.early) * rc.windowStartFraction.coerceIn(0.0, 1.0) + rc.lag
        val end = r.period + r.late + rc.lag
        return when {
            since < start -> start - since
            since < end -> {
                // What is left fits in one step: look once more, at the end.
                val left = end - since
                if (left <= rc.stepMax) left else minOf(((end - start) / 3).coerceIn(rc.stepMin, rc.stepMax), left)
            }
            since < end + r.period -> rc.lateInterval
            since < rc.overdueAfter -> rc.overdueInterval
            else -> base
        }
    }

    private fun jittered(d: Duration): Duration {
        if (config.jitterFraction <= 0.0) return d
        val spread = (random.nextDouble() * 2 - 1) * config.jitterFraction
        return (d * (1 + spread)).coerceAtLeast(1.seconds)
    }

    companion object {
        /** Open-time upload ages kept (see [openUploadAges]). */
        const val OPEN_AGES_KEPT = 6

        private fun median(values: Collection<Duration>): Duration {
            val sorted = values.sorted()
            val mid = sorted.size / 2
            return if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2 else sorted[mid]
        }

        /** Linear-interpolated quantile of an already sorted list. */
        private fun quantile(sorted: List<Duration>, q: Double): Duration {
            val pos = (sorted.size - 1) * q
            val lo = floor(pos).toInt()
            val hi = minOf(lo + 1, sorted.size - 1)
            return sorted[lo] + (sorted[hi] - sorted[lo]) * (pos - lo)
        }

        /**
         * The rhythm of [gaps] (oldest first), or null with fewer than three.
         * The rough period is the median of the newest [RhythmConfig.periodSamples],
         * so a switch between a slow cadence and 5-minute uploads takes over
         * within a few uploads. The rhythm then comes from every gap of
         * [RhythmConfig.shortCutoff]..[RhythmConfig.mergeCutoff] rough periods.
         * The period is their mean (on a fixed grid consecutive gaps telescope,
         * so the mean is far steadier than the median when uploads wander by
         * minutes) and the spread their 10th..90th percentile less the period:
         * measured from the last upload, the window the next one lands in.
         */
        fun learnRhythm(gaps: List<Duration>, rc: RhythmConfig, floor: Duration, ceiling: Duration): UploadRhythm? {
            val recent = gaps.takeLast(rc.periodSamples)
            if (recent.size < 3) return null
            val rough = median(recent)
            var single = gaps.filter { it >= rough * rc.shortCutoff && it <= rough * rc.mergeCutoff }.sorted()
            if (single.size < 3) single = recent.sorted()
            val total = single.fold(Duration.ZERO) { acc, g -> acc + g }
            val period = (total / single.size).coerceIn(floor, ceiling)
            if (single.size < rc.spreadMinSamples) return UploadRhythm(period, rc.defaultEarly, rc.defaultLate, single.size)
            return UploadRhythm(period, quantile(single, 0.1) - period, quantile(single, 0.9) - period, single.size)
        }
    }
}
