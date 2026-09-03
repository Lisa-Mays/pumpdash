package com.pumpdash.core

import com.pumpdash.core.net.FailureKind
import com.pumpdash.core.net.PollingConfig
import com.pumpdash.core.net.PollingPolicy
import com.pumpdash.core.net.PollingState
import kotlinx.serialization.json.jsonPrimitive
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class PollingPolicyTest {

    /** No jitter so schedules are exact. Jitter has its own test. */
    private val exact = PollingConfig(jitterFraction = 0.0)

    private fun policy(config: PollingConfig = exact) = PollingPolicy(config, Random(42))

    // --- base schedule ---------------------------------------------------------

    @Test
    fun freshPolicyMayPollImmediately() {
        assertTrue(policy().mayPoll(T0))
        assertNull(policy().nextPollAt())
    }

    @Test
    fun successSchedulesBaseIntervalWhenCadenceUnknown() {
        val p = policy()
        p.markPolled(T0)
        p.onSuccess(T0)
        assertEquals(T0 + 15.minutes, p.nextPollAt())
        assertFalse(p.mayPoll(T0 + 14.minutes))
        assertTrue(p.mayPoll(T0 + 15.minutes))
    }

    @Test
    fun minIntervalIsAHardFloorEvenAfterResume() {
        val p = policy()
        p.markPolled(T0)
        p.resume()
        assertFalse(p.mayPoll(T0 + 4.minutes))
        assertTrue(p.mayPoll(T0 + 5.minutes))
    }

    // --- cadence learning -------------------------------------------------------

    @Test
    fun cadenceNeedsTwoGaps() {
        val p = policy()
        p.onSuccess(T0, uploadAt = T0)
        assertNull(p.learnedCadence)
        p.onSuccess(T0 + 1.hours, uploadAt = T0 + 1.hours)
        assertNull(p.learnedCadence)
        p.onSuccess(T0 + 2.hours, uploadAt = T0 + 2.hours)
        assertEquals(1.hours, p.learnedCadence)
    }

    @Test
    fun cadenceIsMedianSoOneOddGapDoesNotSkewIt() {
        val p = policy()
        var t = T0
        for (gap in listOf(60, 62, 5 * 60, 61, 59)) {
            p.onSuccess(t, uploadAt = t)
            t += gap.minutes
        }
        p.onSuccess(t, uploadAt = t)
        assertEquals(61.minutes, p.learnedCadence)
    }

    @Test
    fun knownCadenceSchedulesJustAfterNextExpectedUpload() {
        val p = policy()
        p.onSuccess(T0, uploadAt = T0)
        p.onSuccess(T0 + 1.hours, uploadAt = T0 + 1.hours)
        // Polled 10 minutes after the second upload; next upload expected at
        // T0+2h, so the poll lands at T0+2h + 2 min grace.
        val now = T0 + 2.hours
        p.onSuccess(now, uploadAt = now)
        val poll = now + 20.minutes
        p.markPolled(poll)
        p.onSuccess(poll, uploadAt = now)
        assertEquals(T0 + 3.hours + 2.minutes, p.nextPollAt())
    }

    @Test
    fun overdueUploadFallsBackToBaseIntervalNotAFranticLoop() {
        val p = policy()
        p.onSuccess(T0, uploadAt = T0)
        p.onSuccess(T0 + 1.hours, uploadAt = T0 + 1.hours)
        p.onSuccess(T0 + 2.hours, uploadAt = T0 + 2.hours)
        // It is now well past the expected T0+3h upload and nothing arrived.
        val now = T0 + 3.hours + 30.minutes
        p.markPolled(now)
        p.onSuccess(now, uploadAt = T0 + 2.hours)
        assertEquals(now + 15.minutes, p.nextPollAt())
    }

    @Test
    fun repeatedOrOlderUploadTimestampsAreIgnored() {
        val p = policy()
        p.onSuccess(T0, uploadAt = T0)
        p.onSuccess(T0 + 1.hours, uploadAt = T0 + 1.hours)
        p.onSuccess(T0 + 2.hours, uploadAt = T0 + 1.hours) // same again
        p.onSuccess(T0 + 2.hours, uploadAt = T0 + 30.minutes) // older
        assertNull(p.learnedCadence)
    }

    @Test
    fun scheduleNeverExceedsMaxInterval() {
        val p = policy(exact.copy(maxInterval = 90.minutes))
        p.onSuccess(T0, uploadAt = T0)
        p.onSuccess(T0 + 4.hours, uploadAt = T0 + 4.hours)
        p.onSuccess(T0 + 8.hours, uploadAt = T0 + 8.hours)
        p.markPolled(T0 + 8.hours)
        p.onSuccess(T0 + 8.hours, uploadAt = T0 + 8.hours)
        assertEquals(T0 + 8.hours + 90.minutes, p.nextPollAt())
    }

    // --- failures --------------------------------------------------------------

    @Test
    fun backoffDoublesAndCaps() {
        val p = policy(exact.copy(circuitThreshold = 100))
        val expected = listOf(1, 2, 4, 8, 16, 32, 60, 60)
        var now = T0
        for (minutes in expected) {
            p.onFailure(now, FailureKind.Server)
            assertEquals(PollingState.BackingOff, p.state)
            assertEquals(now + minutes.minutes, p.nextPollAt())
            now = p.nextPollAt()!!
        }
    }

    @Test
    fun successResetsBackoff() {
        val p = policy()
        p.onFailure(T0, FailureKind.Network)
        p.onFailure(T0 + 1.minutes, FailureKind.Network)
        p.onSuccess(T0 + 3.minutes)
        assertEquals(0, p.consecutiveFailures)
        assertEquals(PollingState.Active, p.state)
        p.onFailure(T0 + 18.minutes, FailureKind.Network)
        assertEquals(T0 + 19.minutes, p.nextPollAt())
    }

    @Test
    fun retryAfterIsHonouredWhenLongerThanBackoff() {
        val p = policy()
        p.onFailure(T0, FailureKind.RateLimited, retryAfter = 20.minutes)
        assertEquals(T0 + 20.minutes, p.nextPollAt())
    }

    @Test
    fun retryAfterShorterThanBackoffStillWaitsOutBackoff() {
        val p = policy(exact.copy(circuitThreshold = 100))
        p.onFailure(T0, FailureKind.Server)
        p.onFailure(T0 + 1.minutes, FailureKind.Server) // backoff now 2 min
        p.onFailure(T0 + 3.minutes, FailureKind.RateLimited, retryAfter = 30.seconds) // backoff 4 min
        assertEquals(T0 + 7.minutes, p.nextPollAt())
    }

    @Test
    fun rateLimitSlowsBaseIntervalUntilReset() {
        val p = policy()
        assertEquals(15.minutes, p.effectiveBaseInterval)
        p.onFailure(T0, FailureKind.RateLimited)
        assertEquals(30.minutes, p.effectiveBaseInterval)
        p.onFailure(T0 + 1.hours, FailureKind.RateLimited)
        assertEquals(60.minutes, p.effectiveBaseInterval)
        // A success does not forgive it.
        p.onSuccess(T0 + 2.hours)
        assertEquals(T0 + 3.hours, p.nextPollAt())
        // Capped at 8x, then at maxInterval.
        repeat(5) { p.onFailure(T0 + 3.hours, FailureKind.RateLimited) }
        assertEquals(120.minutes, p.effectiveBaseInterval)
        p.reset()
        assertEquals(15.minutes, p.effectiveBaseInterval)
    }

    // --- circuit breaker ------------------------------------------------------

    @Test
    fun circuitOpensAfterThresholdAndOnlyResumeCloses() {
        val p = policy(exact.copy(circuitThreshold = 3))
        p.onFailure(T0, FailureKind.Network)
        p.onFailure(T0, FailureKind.Network)
        assertEquals(PollingState.BackingOff, p.state)
        p.onFailure(T0, FailureKind.Server)
        assertEquals(PollingState.Open, p.state)
        assertNull(p.nextPollAt())
        assertFalse(p.mayPoll(T0 + 10.hours))
        p.onSuccess(T0 + 1.hours) // should not happen, but must not be needed
        p.resume()
        assertEquals(PollingState.Active, p.state)
        assertTrue(p.mayPoll(T0 + 10.hours))
    }

    @Test
    fun authFailureStopsPollingUntilReset() {
        val p = policy()
        p.onFailure(T0, FailureKind.Auth)
        assertEquals(PollingState.NeedsSignIn, p.state)
        assertNull(p.nextPollAt())
        p.resume()
        assertEquals(PollingState.NeedsSignIn, p.state)
        p.onSuccess(T0 + 1.minutes)
        assertEquals(PollingState.NeedsSignIn, p.state)
        p.reset()
        assertEquals(PollingState.Active, p.state)
        assertTrue(p.mayPoll(T0 + 2.minutes))
    }

    // --- jitter ----------------------------------------------------------------

    @Test
    fun jitterStaysWithinFractionAndVaries() {
        val cfg = PollingConfig(jitterFraction = 0.15)
        val seen = mutableSetOf<Long>()
        repeat(50) { i ->
            val p = PollingPolicy(cfg, Random(i))
            p.onSuccess(T0)
            val delay = p.nextPollAt()!! - T0
            assertTrue(delay >= 15.minutes * 0.85 && delay <= 15.minutes * 1.15, "delay $delay")
            seen += delay.inWholeSeconds
        }
        assertTrue(seen.size > 10, "jitter should spread: ${seen.size} distinct values")
    }

    // --- summary ---------------------------------------------------------------

    @Test
    fun summaryReportsCadenceAndState() {
        val p = policy()
        p.onSuccess(T0, uploadAt = T0)
        p.onSuccess(T0 + 1.hours, uploadAt = T0 + 1.hours)
        p.onSuccess(T0 + 2.hours, uploadAt = T0 + 2.hours)
        val s = p.summary()
        assertEquals("Active", s["state"]!!.jsonPrimitive.content)
        assertEquals("3600", s["cadenceSeconds"]!!.jsonPrimitive.content)
        assertEquals("3", s["uploadsObserved"]!!.jsonPrimitive.content)
        assertNotNull(s["nextPollAt"])
    }
}
