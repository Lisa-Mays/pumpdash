package com.pumpdash.core

import com.pumpdash.core.dashboard.UploadMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class UploadModeTest {

    @Test
    fun nothingSeenYetIsLearning() {
        assertEquals(UploadMode.Learning, UploadMode.classify(emptyList(), fiveMinuteConfirmed = false))
    }

    @Test
    fun oneHourlyGapIsEnoughToKnow() {
        // A new pump without Sugarmate: its first upload gap, within about an hour, says hourly.
        assertEquals(UploadMode.Hourly, UploadMode.classify(listOf(58.minutes), false))
        assertEquals(UploadMode.Hourly, UploadMode.classify(listOf(61.minutes, 59.minutes, 60.minutes), false))
    }

    @Test
    fun anyRecentFiveMinuteGapIsTheFiveMinuteRhythm() {
        assertEquals(UploadMode.FiveMinute, UploadMode.classify(listOf(5.minutes), false))
        // An app opened mid-gap first measures a long gap, then the real one.
        assertEquals(UploadMode.FiveMinute, UploadMode.classify(listOf(35.minutes, 5.minutes), false))
        // A phone out of range for two hours does not make it hourly.
        assertEquals(UploadMode.FiveMinute, UploadMode.classify(listOf(5.minutes, 5.minutes, 2.hours), false))
        // Skipped uploads still count as the 5-minute rhythm.
        assertEquals(UploadMode.FiveMinute, UploadMode.classify(listOf(15.minutes), false))
    }

    @Test
    fun threeHourlyGapsInARowMeanSugarmateStopped() {
        val gaps = listOf(5.minutes, 5.minutes, 60.minutes, 61.minutes, 59.minutes)
        assertEquals(UploadMode.Hourly, UploadMode.classify(gaps, false))
    }

    @Test
    fun theUserSayingSugarmateIsLinkedWins() {
        assertEquals(UploadMode.FiveMinute, UploadMode.classify(emptyList(), true))
        assertEquals(UploadMode.FiveMinute, UploadMode.classify(listOf(60.minutes), true))
    }

    @Test
    fun withoutGapsTheUploadAgeAtTwoOpeningsDecides() {
        fun mode(vararg minutes: Int) = UploadMode.classify(emptyList(), false, minutes.map { it.minutes })
        assertEquals(UploadMode.Learning, mode(2))
        assertEquals(UploadMode.FiveMinute, mode(3, 7))
        assertEquals(UploadMode.Hourly, mode(25, 48))
        assertEquals(UploadMode.Learning, mode(3, 48))
        assertEquals(UploadMode.Learning, mode(12, 14))
        assertEquals(UploadMode.Hourly, mode(2, 30, 40))
        // a gap seen while the app was open outranks the opening ages
        assertEquals(UploadMode.Hourly, UploadMode.classify(listOf(60.minutes), false, listOf(2.minutes, 3.minutes)))
        assertEquals(UploadMode.FiveMinute, UploadMode.classify(listOf(5.minutes), false, listOf(30.minutes, 40.minutes)))
    }

    @Test
    fun displayIntervalFitsTheMode() {
        assertEquals(5.minutes, UploadMode.displayInterval(UploadMode.FiveMinute, null))
        assertEquals(5.minutes + 10.seconds, UploadMode.displayInterval(UploadMode.FiveMinute, 5.minutes + 10.seconds))
        // Confirmed 5-minute uploads with only hourly ones seen: still 5 minutes.
        assertEquals(5.minutes, UploadMode.displayInterval(UploadMode.FiveMinute, 60.minutes))
        assertEquals(60.minutes, UploadMode.displayInterval(UploadMode.Hourly, null))
        assertEquals(62.minutes, UploadMode.displayInterval(UploadMode.Hourly, 62.minutes))
        assertEquals(2.hours, UploadMode.displayInterval(UploadMode.Hourly, 5.hours))
        assertEquals(60.minutes, UploadMode.displayInterval(UploadMode.Learning, 5.minutes))
    }
}
