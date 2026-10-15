package com.pumpdash.core

import com.pumpdash.core.tips.TipJar
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TipJarTest {

    @Test
    fun productIdsMatchTheStoreConsoles() {
        // These strings are created by hand in App Store Connect and Play Console.
        // A rename here without a rename there makes that tip disappear from the app.
        assertEquals(listOf("tip_small", "tip_coffee", "tip_lunch", "tip_big"), TipJar.productIds)
    }

    @Test
    fun productIdsAreUnique() {
        assertEquals(TipJar.productIds.size, TipJar.productIds.toSet().size)
    }

    @Test
    fun tipsAreSmallestFirst() {
        val prices = TipJar.options.map { it.usPriceCents }
        assertEquals(prices.sorted(), prices)
        assertEquals(listOf(99, 299, 499, 999), prices)
    }

    @Test
    fun capIsTheLargestTip() {
        assertEquals(999, TipJar.capUsCents)
        assertTrue(TipJar.options.all { it.usPriceCents <= TipJar.capUsCents })
    }

    @Test
    fun everyTipHasAName() {
        assertTrue(TipJar.options.all { it.title.isNotBlank() })
    }

    @Test
    fun lookupByProductId() {
        assertEquals("Lunch", TipJar.option("tip_lunch")?.title)
        assertNull(TipJar.option("tip_unknown"))
    }

    @Test
    fun wordingNeverCallsItADonation() {
        // Both stores read "donate" as charity fundraising, which needs nonprofit status.
        val copy = listOf(TipJar.title, TipJar.settingsFooter, TipJar.intro, TipJar.thanksTitle, TipJar.thanksBody) +
            TipJar.options.map { it.title }
        assertFalse(copy.any { it.contains("donat", ignoreCase = true) })
    }
}
