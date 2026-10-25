package com.pumpdash.core

import com.pumpdash.core.net.FailureKind
import com.pumpdash.core.net.PollingConfig
import com.pumpdash.core.net.PollingPolicy
import com.pumpdash.core.net.PollingState
import com.pumpdash.core.tandem.TandemSourceProvider
import kotlinx.serialization.json.jsonPrimitive
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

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

    // --- the pump's policy: every 5 minutes give or take (Sugarmate) ---

    private val pump = TandemSourceProvider.PUMP_POLICY.copy(jitterFraction = 0.0)

    /** Uploads [gaps] apart from [start], each seen by a poll the moment it lands. Returns the last. */
    private fun PollingPolicy.feed(start: Instant, gaps: List<Duration>): Instant {
        var t = start
        markPolled(t)
        onSuccess(t, uploadAt = t)
        for (g in gaps) {
            t += g
            markPolled(t)
            onSuccess(t, uploadAt = t)
        }
        return t
    }

    private fun near(expected: Duration, actual: Duration) =
        assertTrue((expected - actual).absoluteValue < 1.milliseconds, "expected $expected, was $actual")

    @Test
    fun probesLookWhereTheNextFiveMinuteUploadWouldLand() {
        val p = policy(pump)
        p.markPolled(T0)
        p.onSuccess(T0, uploadAt = T0 - 1.minutes)
        val first = T0 + 4.minutes + 45.seconds      // 5:45 after the upload
        assertEquals(first, p.nextPollAt())
        p.markPolled(first)
        p.onSuccess(first)
        val second = T0 + 6.minutes + 15.seconds     // 7:15: one landing up to ~2 min late
        assertEquals(second, p.nextPollAt())
        p.markPolled(second)
        p.onSuccess(second)
        // then the 15-minute base while the rhythm is unknown
        assertEquals(second + 15.minutes, p.nextPollAt())
    }

    @Test
    fun probesTurnAnHourlyCadenceIntoTheFiveMinuteOne() {
        val p = policy(pump)
        var upload = p.feed(T0, List(3) { 1.hours })
        assertEquals(1.hours, p.learnedCadence)
        var polls = 0
        while (p.learnedCadence!! > 5.minutes) {
            val next = p.nextPollAt()!!
            assertEquals(upload + 5.minutes + 45.seconds, next, "probe after $upload")
            upload += 5.minutes
            p.markPolled(next)
            p.onSuccess(next, uploadAt = upload)
            polls++
        }
        // the newest gaps decide: four 5-minute gaps outvote three hourly ones
        assertEquals(4, polls)
        // spread not learned yet: the first look is mid-window, 5:00 + 0:15
        assertEquals(upload + 5.minutes + 15.seconds, p.nextPollAt())
    }

    @Test
    fun learnsPeriodAndSpreadFromJitteredUploads() {
        val p = policy(pump)
        val jitter = listOf(-40, 25, -10, 60, 5, -30, 15, 45, -20, 0, 35, -50)
        p.feed(T0, jitter.map { 5.minutes + it.seconds })
        val r = p.rhythm!!
        near(5.minutes + (35.0 / 12).seconds, r.period)   // mean gap
        near(261.seconds - r.period, r.early)             // 10th percentile gap, less the period
        near(344.seconds - r.period, r.late)              // 90th
        assertEquals(12, r.samples)
        assertEquals("12", p.summary()["rhythmSamples"]!!.jsonPrimitive.content)
    }

    @Test
    fun pollsSpreadAcrossTheLandingWindow() {
        val p = policy(pump)
        // 5 minutes give or take 2
        val jitter = listOf(-120, 120, -90, 90, -60, 60, -120, 120, 0, -90, 90, 0)
        val last = p.feed(T0, jitter.map { 5.minutes + it.seconds })
        val r = p.rhythm!!
        near(183.seconds - r.period, r.early)
        near(417.seconds - r.period, r.late)
        // the first look is mid-window, the second at its end
        val middle = last + r.period + (r.early + r.late) / 2 + 15.seconds
        val end = last + r.period + r.late + 15.seconds
        var t = p.nextPollAt()!!
        assertEquals(middle, t)
        val inWindow = mutableListOf<Instant>()
        while (t <= end) {
            inWindow += t
            p.markPolled(t)
            p.onSuccess(t)
            t = p.nextPollAt()!!
        }
        assertEquals(listOf(middle, end), inWindow)
        assertEquals(end + 5.minutes, t)  // past it: every 5 minutes
    }

    @Test
    fun tightRhythmGetsOnePollPerUpload() {
        val p = policy(pump)
        val last = p.feed(T0, List(8) { 5.minutes })
        assertEquals(Duration.ZERO, p.rhythm!!.early)
        assertEquals(Duration.ZERO, p.rhythm!!.late)
        assertEquals(last + 5.minutes + 15.seconds, p.nextPollAt())
    }

    @Test
    fun aGapSpanningASkippedUploadStaysOutOfTheRhythm() {
        val p = policy(pump)
        p.feed(T0, List(6) { 5.minutes } + listOf(10.minutes, 5.minutes, 10.minutes + 10.seconds))
        assertEquals(5.minutes, p.learnedCadence)
        assertEquals(7, p.rhythm!!.samples)
        assertEquals(Duration.ZERO, p.rhythm!!.late)
    }

    @Test
    fun wideJitterKeepsTheTruePeriod() {
        // a fixed 5-minute grid, each upload up to 2 minutes either side
        val rnd = Random(7)
        val ups = (0 until 30).map { T0 + (it * 300).seconds + (rnd.nextDouble() * 240 - 120).seconds }.sorted()
        val p = policy(pump)
        p.feed(ups.first(), ups.zipWithNext { a, b -> b - a })
        val r = p.rhythm!!
        assertTrue(r.period in 285.seconds..315.seconds, "${r.period}")
        assertTrue(r.early < (-60).seconds && r.late > 60.seconds, "$r")
    }

    @Test
    fun lateFiveMinuteUploadIsCheckedEveryFiveMinutesNotEveryMinute() {
        val p = policy(pump)
        val last = p.feed(T0, List(6) { 5.minutes })
        val end = last + 5.minutes + 15.seconds
        assertEquals(end, p.nextPollAt())
        var t = end
        repeat(2) {
            p.markPolled(t)
            p.onSuccess(t)
            assertEquals(t + 5.minutes, p.nextPollAt(), "at ${t - last}")
            t += 5.minutes
        }
        // 15 minutes on with nothing: the base interval (15 minutes without the Sugarmate override)
        p.markPolled(t)
        p.onSuccess(t)
        assertEquals(t + 15.minutes, p.nextPollAt())
    }

    @Test
    fun withTheOverrideALongLateUploadIsStillCheckedEveryFiveMinutes() {
        val p = policy(pump)
        p.fastOverride = true
        val last = p.feed(T0, List(6) { 5.minutes })
        val long = last + 31.minutes
        p.markPolled(long)
        p.onSuccess(long)
        assertEquals(long + 5.minutes, p.nextPollAt())
    }

    @Test
    fun hourlyRhythmProbesThenWaitsForTheExpectedUpload() {
        val p = policy(pump)
        val last = p.feed(T0, List(3) { 1.hours })
        assertEquals(last + 5.minutes + 45.seconds, p.nextPollAt())
        p.markPolled(last + 5.minutes + 45.seconds)
        p.onSuccess(last + 5.minutes + 45.seconds)
        assertEquals(last + 7.minutes + 15.seconds, p.nextPollAt())
        p.markPolled(last + 7.minutes + 15.seconds)
        p.onSuccess(last + 7.minutes + 15.seconds)
        assertEquals(last + 1.hours + 2.minutes, p.nextPollAt())
    }

    @Test
    fun lateHourlyUploadGetsNoMinutePolls() {
        val p = policy(pump)
        val last = p.feed(T0, List(3) { 1.hours })
        val t = last + 1.hours + 2.minutes
        p.markPolled(t)
        p.onSuccess(t)
        assertEquals(t + 15.minutes, p.nextPollAt())
    }

    @Test
    fun confirmedFiveMinuteUploadsNeverWaitForAnHourlyOne() {
        // The user says Sugarmate is linked: every 5 minutes after the probes,
        // even though only hourly uploads have been seen so far.
        val p = policy(pump)
        p.fastOverride = true
        val last = p.feed(T0, List(3) { 1.hours })
        p.markPolled(last + 7.minutes + 15.seconds)
        p.onSuccess(last + 7.minutes + 15.seconds)
        assertEquals(last + 12.minutes + 15.seconds, p.nextPollAt())
        assertEquals(5.minutes, p.effectiveBaseInterval)
        p.fastOverride = false
        assertEquals(15.minutes, p.effectiveBaseInterval)
    }

    @Test
    fun observedCadenceAnswersFromTheFirstGap() {
        val p = policy(pump)
        assertNull(p.observedCadence)
        p.feed(T0, listOf(58.minutes))
        assertEquals(58.minutes, p.observedCadence)
        assertNull(p.learnedCadence)
    }

    @Test
    fun forgetUploadsStartsLearningAgainButKeepsTheOverride() {
        val p = policy(pump)
        p.fastOverride = true
        p.feed(T0, listOf(1.hours, 1.hours, 1.hours))
        assertEquals(3, p.cadenceGaps.size)
        p.forgetUploads()
        assertTrue(p.cadenceGaps.isEmpty())
        assertNull(p.observedCadence)
        assertTrue(p.fastOverride)
    }

    @Test
    fun timeAwayFromTheAppIsNeverAnUploadGap() {
        val p = policy(pump)
        p.markPolled(T0)
        p.onSuccess(T0, uploadAt = T0 - 2.minutes)
        p.resume()
        // three hours later, uploads every 5 minutes meanwhile; only the newest is seen
        val back = T0 + 3.hours
        p.markPolled(back)
        p.onSuccess(back, uploadAt = back - 1.minutes)
        assertTrue(p.cadenceGaps.isEmpty())
        // staying open, the next upload is a real gap
        p.markPolled(back + 5.minutes)
        p.onSuccess(back + 5.minutes, uploadAt = back + 4.minutes)
        assertEquals(listOf(5.minutes), p.cadenceGaps)
    }

    @Test
    fun theNewestUploadsAgeIsSampledOncePerOpening() {
        val p = policy(pump)
        p.markPolled(T0)
        p.onSuccess(T0, uploadAt = T0 - 30.minutes)
        // polls while open are timed to uploads and add no sample
        p.markPolled(T0 + 31.minutes)
        p.onSuccess(T0 + 31.minutes, uploadAt = T0 + 30.minutes)
        assertEquals(listOf(30.minutes), p.openUploadAges)
        p.resume()
        // an upload with no new events still counts at an opening, and anchors the next gap
        p.markPolled(T0 + 50.minutes)
        p.onSuccess(T0 + 50.minutes, uploadAt = null, newestUpload = T0 + 30.minutes)
        assertEquals(listOf(30.minutes, 20.minutes), p.openUploadAges)
        // opening again before the next upload: the same upload is not sampled twice
        p.resume()
        p.markPolled(T0 + 55.minutes)
        p.onSuccess(T0 + 55.minutes, uploadAt = null, newestUpload = T0 + 30.minutes)
        assertEquals(listOf(30.minutes, 20.minutes), p.openUploadAges)
        p.markPolled(T0 + 91.minutes)
        p.onSuccess(T0 + 91.minutes, uploadAt = T0 + 90.minutes)
        assertEquals(listOf(60.minutes), p.cadenceGaps.takeLast(1))
    }

    @Test
    fun turningOnTheOverridePullsAnHourlyWaitIn() {
        val p = policy(pump)
        p.feed(T0, listOf(1.hours, 1.hours, 1.hours))
        var t = T0 + 3.hours
        // let the probes for a switch to 5-minute uploads pass without one
        repeat(2) {
            t = p.nextPollAt()!!
            p.markPolled(t)
            p.onSuccess(t)
        }
        assertTrue(p.nextPollAt()!! > t + 30.minutes)
        p.fastOverride = true
        assertTrue(p.nextPollAt()!! <= t + 5.minutes)
    }

    @Test
    fun pumpPolicyNeverPollsWithinNinetySeconds() {
        val p = policy(pump)
        p.markPolled(T0)
        assertFalse(p.mayPoll(T0 + 89.seconds))
        assertTrue(p.mayPoll(T0 + 90.seconds))
    }

    @Test
    fun aForcedPollWaitsAMinuteAfterTheLastOne() {
        val p = policy(pump)
        assertTrue(p.mayForcePoll(T0))
        p.markPolled(T0)
        assertFalse(p.mayForcePoll(T0 + 59.seconds))
        assertTrue(p.mayForcePoll(T0 + 60.seconds))
    }

    @Test
    fun noMoreThanTwentyPollsInAnyHour() {
        val p = policy(pump)
        p.fastOverride = true
        var t = T0
        repeat(20) {
            p.markPolled(t)
            p.onSuccess(t)
            t += 90.seconds
        }
        assertEquals(20, p.pollsInLastHour(t))
        // the 21st waits until the first of the twenty is an hour old, forced or not
        assertFalse(p.mayPoll(t))
        assertFalse(p.mayForcePoll(t))
        assertEquals(T0 + 1.hours, p.nextPollAt())
        assertTrue(p.mayPoll(T0 + 1.hours))
        assertTrue(p.mayForcePoll(T0 + 1.hours))
    }

    @Test
    fun theDefaultConfigHasNoHourlyCapOrForceFloor() {
        val p = policy(PollingConfig(minInterval = 1.minutes, baseInterval = 1.minutes, jitterFraction = 0.0))
        var t = T0
        repeat(40) {
            assertTrue(p.mayPoll(t))
            p.markPolled(t)
            p.onSuccess(t)
            t += 1.minutes
        }
        assertTrue(p.mayForcePoll(t - 1.minutes))
    }

    @Test
    fun restoredCadenceIsUsedUntilThisRunLearnsItsOwn() {
        val p = policy(pump)
        p.restoreCadence(listOf(30.seconds, 5.minutes, 5.minutes, 5.minutes))
        // under the 90-second floor says nothing about cadence
        assertEquals(listOf(5.minutes, 5.minutes, 5.minutes), p.cadenceGaps)
        assertEquals(5.minutes, p.learnedCadence)
        p.onSuccess(T0, uploadAt = T0)
        assertEquals(T0 + 5.minutes + 15.seconds, p.nextPollAt())
        p.restoreCadence(listOf(1.hours, 1.hours))
        assertEquals(5.minutes, p.learnedCadence)
    }

    @Test
    fun defaultConfigHasNoRhythm() {
        val p = policy()
        p.markPolled(T0)
        p.onSuccess(T0, uploadAt = T0 - 1.minutes)
        assertEquals(T0 + 15.minutes, p.nextPollAt())
        assertNull(p.rhythm)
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
