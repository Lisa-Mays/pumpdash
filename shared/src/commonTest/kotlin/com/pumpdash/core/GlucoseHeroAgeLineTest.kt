package com.pumpdash.core

import com.pumpdash.core.presentation.GlucoseHeroContent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The small line under the glucose number: where the reading came from and how old it is. */
class GlucoseHeroAgeLineTest {
    private fun hero(
        source: String = "Pump",
        age: String = "4 minutes ago",
        freshness: String = "Fresh",
        stale: Boolean = false,
        glucose: String = "132",
    ) = GlucoseHeroContent(
        GlucoseHeroContent.Input(
            glucoseText = glucose, glucoseMmolText = "7.3", zoneName = "InRange", zoneLabel = "In range",
            trendLevel = "Flat", trendArrow = "→", trendText = "Steady", deltaText = "+1 mg/dL",
            readingAgeText = age, readingClockText = "4:12 PM", readingIsStale = stale, glucoseSource = source,
            summaryText = "", showMmol = false, cgmFreshness = freshness, pumpCheckedText = "1m ago",
        ),
    )

    @Test
    fun aCurrentReadingSaysItsSourceAndAge() {
        val pump = hero()
        assertEquals("CGM via pump · 4 minutes ago", pump.ageLine)
        assertFalse(pump.ageIsWarning)
        assertTrue("CGM via pump reading 4 minutes ago" in pump.spokenLabel, pump.spokenLabel)
        val dexcom = hero(source = "Cgm", age = "1 minute ago")
        assertEquals("CGM · 1 minute ago", dexcom.ageLine)
    }

    @Test
    fun aLateReadingIsMarkedDelayed() {
        val late = hero(age = "14 minutes ago", freshness = "Delayed")
        assertEquals("Delayed · CGM via pump · 14 minutes ago", late.ageLine)
        assertTrue(late.ageIsWarning)
        assertTrue("delayed, CGM via pump reading 14 minutes ago" in late.spokenLabel, late.spokenLabel)
    }

    @Test
    fun noLineWithoutACurrentReading() {
        // Too old to show: the "Last reading" line explains instead.
        val gone = hero(age = "1h 5m ago", freshness = "Unavailable")
        assertEquals("", gone.ageLine)
        assertTrue(gone.lastReadingLine.isNotEmpty())
        assertTrue("from CGM via pump" in gone.spokenLabel, gone.spokenLabel)
        assertEquals("", hero(glucose = GlucoseHeroContent.NO_VALUE, age = "").ageLine)
    }
}
