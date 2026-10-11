package com.pumpdash.core.net

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Tunables for [PollingPolicy]. Defaults are deliberately conservative: the
 * pump uploads roughly hourly, so anything faster than a few polls an hour is
 * wasted traffic on somebody else's servers.
 */
data class PollingConfig(
    /** Interval when nothing better is known. */
    val baseInterval: Duration = 15.minutes,
    /** Hard floor between two polls, whatever the cadence model says. */
    val minInterval: Duration = 5.minutes,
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
     * After a rejected password, the saved one is tried again only after these
     * waits, then never: enough to ride out a temporary lock or a network
     * hiccup, too few to lock an account whose password really changed.
     * Empty (the default) stops at the first rejection, which is right for a
     * token-based sign-in where retrying cannot help.
     */
    val authRetryDelays: List<Duration> = emptyList(),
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
 *  - never poll faster than [PollingConfig.minInterval];
 *  - once upload cadence is known, poll just after the next expected upload
 *    rather than on a fixed timer;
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

    /** The service refused the credentials; a retry may be scheduled, or polling has stopped. */
    var authRejected: Boolean = false
        private set

    /** Median gap between the observed uploads, or null before two uploads have been seen. */
    val learnedCadence: Duration?
        get() {
            if (uploadGaps.size < 2) return null
            val sorted = uploadGaps.sorted()
            val mid = sorted.size / 2
            return if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2 else sorted[mid]
        }

    /** Base interval after any rate-limit slowdown. */
    val effectiveBaseInterval: Duration
        get() = (config.baseInterval * rateLimitFactor).coerceAtMost(config.maxInterval)

    /** When the last poll started, or null before the first. */
    val lastPolledAt: Instant? get() = lastPollAt

    /** Call before each poll so the floor between polls is enforced. */
    fun markPolled(now: Instant) {
        lastPollAt = now
    }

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
     */
    fun onSuccess(now: Instant, uploadAt: Instant? = null) {
        consecutiveFailures = 0
        backoff = Duration.ZERO
        authRejected = false
        authRetriesUsed = 0
        if (state != PollingState.NeedsSignIn) state = PollingState.Active
        if (uploadAt != null) recordUpload(uploadAt)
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
            when {
                next == null && floor == null -> null
                next == null -> floor
                floor == null -> next
                else -> maxOf(next, floor)
            }
        }
    }

    /** True if a poll started at [now] would respect every rule. */
    fun mayPoll(now: Instant): Boolean {
        if (state == PollingState.Open || state == PollingState.NeedsSignIn) return false
        val floor = lastPollAt?.plus(config.minInterval)
        if (floor != null && now < floor) return false
        val next = nextAllowedAt
        return next == null || now >= next
    }

    /**
     * Whether a user-initiated poll (pull to refresh, app opened) may skip the
     * schedule. Never while credentials stand rejected: resending a rejected
     * password on every app open is how accounts get locked.
     */
    fun mayForcePoll(now: Instant): Boolean = when {
        state == PollingState.NeedsSignIn -> false
        authRejected -> mayPoll(now)
        else -> true
    }

    /**
     * App came to the foreground. Closes an open circuit and allows one poll
     * (still subject to [PollingConfig.minInterval]). Does nothing for
     * [PollingState.NeedsSignIn]; only [reset] clears that.
     */
    fun resume() {
        if (state == PollingState.Open) {
            state = PollingState.Active
            consecutiveFailures = 0
            backoff = Duration.ZERO
            nextAllowedAt = null
        }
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
        lastUploadAt?.let { put("lastUploadAt", it.toString()) }
        nextPollAt()?.let { put("nextPollAt", it.toString()) }
    }

    // --- internals ---------------------------------------------------------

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
            }
        }
        lastUploadAt = at
    }

    /**
     * Interval to the next poll: aim just past the next expected upload when
     * the cadence is known and that moment is still ahead; otherwise the base.
     */
    private fun scheduleInterval(now: Instant): Duration {
        val cadence = learnedCadence
        val last = lastUploadAt
        val base = effectiveBaseInterval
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

    private fun jittered(d: Duration): Duration {
        if (config.jitterFraction <= 0.0) return d
        val spread = (random.nextDouble() * 2 - 1) * config.jitterFraction
        return (d * (1 + spread)).coerceAtLeast(1.seconds)
    }
}
