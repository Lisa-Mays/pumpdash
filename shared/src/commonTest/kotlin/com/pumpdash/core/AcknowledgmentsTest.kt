package com.pumpdash.core

import com.pumpdash.core.dashboard.Acknowledgments
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AcknowledgmentsTest {
    @Test
    fun theThanksEndWithLessThanThree() {
        val p = Acknowledgments.paragraphs
        assertEquals("Special Thanks", Acknowledgments.TITLE)
        assertEquals(7, p.size)
        assertEquals("Thank you all for being part of this journey. <3", p.last())
        // No emoji anywhere.
        assertTrue(p.all { line -> line.all { it.code < 0x2000 } })
        // The beta testers are not named by platform, so both apps can say the same thing.
        assertTrue("To my brother and niece: Thank you for being my beta testers," in p[4])
        assertFalse(p.any { "Android" in it || "iOS" in it })
    }
}
