package com.pumpdash.core

import com.pumpdash.core.tandem.UploadLog
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class UploadLogTest {
    private val t0 = Instant.parse("2026-10-16T16:00:00Z")

    /** Checks every [every] from [from] to [to]; the newest upload at each check is the latest of [uploads] not after it. */
    private fun UploadLog.watch(uploads: List<Duration>, from: Duration, to: Duration, every: Duration = 1.minutes) {
        var at = from
        while (at <= to) {
            val newest = uploads.filter { it <= at }.maxOrNull()
            onCheck(t0 + at, newest?.let { t0 + it }, newEvents = true)
            at += every
        }
    }

    @Test
    fun steadyChecksMeasureEveryGapAndTheDelayToReceiveIt() {
        val log = UploadLog()
        val uploads = listOf(0.seconds, 5.minutes, 10.minutes + 30.seconds, 15.minutes)
        log.watch(uploads, from = 30.seconds, to = 16.minutes)
        val all = log.all
        assertEquals(4, all.size)
        assertFalse(all[0].watched, "the first upload has no gap before it")
        assertTrue(all.drop(1).all { it.watched })
        val s = log.stats()
        assertEquals(listOf(5.minutes, 5.minutes + 30.seconds, 4.minutes + 30.seconds), s.gaps)
        assertEquals(0, s.unwatched)
        assertEquals(5.minutes, s.median)
        assertEquals(5.minutes, s.mean)
        assertEquals(30.seconds, s.stdDev)
        // Checks at :30 past each minute: each upload is received 30 s after it, the one on the half minute at once.
        assertEquals(listOf(30.seconds, 0.seconds, 30.seconds), s.delays)
    }

    @Test
    fun aGapTheAppWasNotCheckingAcrossIsNotMeasured() {
        val log = UploadLog()
        log.watch(listOf(0.seconds, 5.minutes), from = 30.seconds, to = 6.minutes)
        // App asleep for 14 minutes: uploads at 10 and 15 went unseen; 20 is the next one seen.
        log.onCheck(t0 + 20.minutes + 30.seconds, t0 + 20.minutes, newEvents = true)
        val s = log.stats()
        assertEquals(listOf(5.minutes), s.gaps)
        assertEquals(1, s.unwatched)
        assertFalse(log.all.last().watched)
        // Back to steady checking: the next gap counts again.
        log.watch(listOf(20.minutes, 25.minutes), from = 21.minutes + 30.seconds, to = 26.minutes)
        assertEquals(listOf(5.minutes, 5.minutes), log.stats().gaps)
    }

    @Test
    fun oneUploadIsLoggedOnceAndAnOlderOneNever() {
        val log = UploadLog()
        assertTrue(log.onCheck(t0, t0, newEvents = true) != null)
        assertNull(log.onCheck(t0 + 1.minutes, t0, newEvents = true))
        assertNull(log.onCheck(t0 + 2.minutes, t0 - 5.minutes, newEvents = true))
        assertNull(log.onCheck(t0 + 3.minutes, null, newEvents = false))
        assertEquals(1, log.all.size)
    }

    @Test
    fun aRestoredLogKeepsItsUploadsButNotTheSteadyChecking() {
        val log = UploadLog()
        log.watch(listOf(0.seconds, 5.minutes), from = 30.seconds, to = 6.minutes)
        log.onCheck(t0 + 6.minutes + 30.seconds, t0 + 6.minutes, newEvents = false)
        val again = UploadLog()
        again.restore(log.toJson())
        assertEquals(log.all, again.all)
        assertFalse(again.all.last().newEvents)
        // After a relaunch the first upload seen may follow unseen ones.
        again.onCheck(t0 + 11.minutes + 10.seconds, t0 + 11.minutes, newEvents = true)
        assertFalse(again.all.last().watched)
    }

    @Test
    fun theLogKeepsOnlyTheNewestUploads() {
        val log = UploadLog(keep = 3)
        log.watch((0..5).map { 5.minutes * it }, from = 0.seconds, to = 26.minutes)
        assertEquals(listOf(15.minutes, 20.minutes, 25.minutes).map { t0 + it }, log.all.map { it.uploadedAt })
    }

    @Test
    fun theReportGivesTheSpreadAgainstFiveMinutes() {
        val log = UploadLog()
        val uploads = listOf(0.seconds, 5.minutes, 10.minutes + 30.seconds, 15.minutes, 25.minutes)
        log.watch(uploads, from = 30.seconds, to = 26.minutes)
        val r = log.report(t0 + 26.minutes, TimeZone.UTC)
        assertTrue("TANDEM SOURCE UPLOADS" in r, r)
        assertTrue("Logged: 5 uploads, 16:00:00 to 16:25:00" in r, r)
        assertTrue("Gaps measured: 4" in r, r)
        assertTrue("median 5:15, average 6:15 ± 2:32 (1 std dev)" in r, r)
        assertTrue("10th to 90th percentile 4:39 to 8:39" in r, r)
        assertTrue("shortest 4:30, longest 10:00" in r, r)
        assertTrue("against 5:00: typically -0:21 to +3:39, at most -0:30 / +5:00" in r, r)
        assertTrue("within ±0:30 of 5:00: 75% (3 of 4)" in r, r)
        assertTrue("over 1.5x the median (an upload likely skipped): 1" in r, r)
        assertTrue("16:25:00  received 16:25:30  +0:30  gap 10:00" in r, r)
        assertTrue("16:00:00  received 16:00:30  +0:30  first logged" in r, r)
        assertTrue("No uploads logged yet" in UploadLog().report(t0, TimeZone.UTC))
    }

    @Test
    fun durationsReadAsMinutesAndSeconds() {
        assertEquals("5:03", UploadLog.mmss(5.minutes + 3.seconds))
        assertEquals("-0:41", UploadLog.mmss((-41).seconds))
        assertEquals("1:02:10", UploadLog.mmss(62.minutes + 10.seconds))
        assertEquals("+0:00", UploadLog.signed(Duration.ZERO))
        assertEquals("2:32", UploadLog.mmss(151_987.milliseconds))
        assertEquals("-0:02", UploadLog.mmss((-1_600).milliseconds))
        assertEquals("-1:05", UploadLog.signed((-65).seconds))
    }
}
