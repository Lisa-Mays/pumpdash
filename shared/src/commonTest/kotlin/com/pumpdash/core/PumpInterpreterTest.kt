package com.pumpdash.core

import com.pumpdash.core.model.BolusType
import com.pumpdash.core.model.ChartEventType
import com.pumpdash.core.model.ControlIqState
import com.pumpdash.core.model.PumpStatus
import com.pumpdash.core.model.TrendDirection
import com.pumpdash.core.model.UserMode
import com.pumpdash.core.tandem.PumpEvent
import com.pumpdash.core.tandem.RawEvent
import com.pumpdash.core.tandem.TandemInterpreter
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

class PumpInterpreterTest {

    private val zone = TimeZone.of("America/Chicago")
    private var seq = 1000L

    // --- byte builders -------------------------------------------------------------

    private class Payload {
        val b = ByteArray(16)
        fun u8(off: Int, v: Int) = apply { b[off] = v.toByte() }
        fun u16(off: Int, v: Int) = apply { b[off] = (v shr 8).toByte(); b[off + 1] = v.toByte() }
        fun u32(off: Int, v: Long) = apply { for (i in 0 until 4) b[off + i] = (v shr (8 * (3 - i))).toByte() }
        fun f32(off: Int, v: Float) = apply { u32(off, v.toRawBits().toLong() and 0xffffffffL) }
    }

    /** Event with header for [id] at pump wall-clock [local] and the given payload. */
    private fun ev(id: Int, local: LocalDateTime, payload: Payload.() -> Unit = {}): RawEvent {
        val pumpSeconds = (local.toInstant(TimeZone.UTC) - RawEvent.TANDEM_EPOCH).inWholeSeconds
        val h = ByteArray(10)
        h[0] = (0x10 or (id shr 8)).toByte(); h[1] = id.toByte()
        for (i in 0 until 4) h[2 + i] = (pumpSeconds shr (8 * (3 - i))).toByte()
        val s = seq++
        for (i in 0 until 4) h[6 + i] = (s shr (8 * (3 - i))).toByte()
        return RawEvent.parse(h + Payload().apply(payload).b)
    }

    private fun at(h: Int, m: Int) = LocalDateTime(2026, 8, 17, h, m)
    private fun instant(h: Int, m: Int): Instant = at(h, m).toInstant(zone)

    private fun basalChange(t: LocalDateTime, rate: Float) = ev(3, t) { f32(0, rate); f32(4, rate); f32(8, 3f); u8(13, 1) }
    private fun bolusRequest1(t: LocalDateTime, id: Int, carbs: Int, type: Int = 1) = ev(64, t) { u8(0, 1); u8(1, type); u16(2, id); u16(4, 120); u16(6, carbs); f32(8, 0.5f) }
    private fun bolusRequest2(t: LocalDateTime, id: Int, override: Boolean = false) = ev(65, t) { u16(2, id); u8(1, 0); u8(15, if (override) 1 else 0) }
    private fun bolusCompleted(t: LocalDateTime, id: Int, delivered: Float, iob: Float, status: Int = 3) =
        ev(20, t) { u16(0, id); u16(2, status); f32(4, iob); f32(8, delivered); f32(12, delivered) }
    private fun dailyBasal(t: LocalDateTime, iob: Float, batteryFraction: Double) = ev(81, t) {
        f32(0, 20f); f32(4, 0.8f); f32(8, iob)
        // batteryChargePercent = (256*(msb-14)+lsb)/(3*256)
        val raw = (batteryFraction * 3 * 256).toInt()
        u8(12, 14 + raw / 256); u8(13, raw % 256)
    }
    private fun cgm(t: LocalDateTime, value: Int, rate: Int, valid: Boolean = true) = ev(399, t) {
        u8(0, rate); u8(1, 0); u16(4, value)
        u32(8, (t.toInstant(TimeZone.UTC) - RawEvent.TANDEM_EPOCH).inWholeSeconds)
        u16(14, if (valid) (1 shl 6) or (1 shl 5) else 0)
    }

    private fun interpret(events: List<RawEvent>, now: Instant) =
        TandemInterpreter().interpret(events, zone, PumpStatus(lastUploadTime = now), now)

    // --- decoding ------------------------------------------------------------------

    @Test
    fun decodesBasalRateChange() {
        val e = PumpEvent.decode(basalChange(at(8, 0), 0.75f))
        assertIs<PumpEvent.BasalRateChange>(e)
        assertEquals(0.75, e.commandedRate, 1e-6)
        assertEquals(1, e.changeType)
    }

    @Test
    fun decodesBatteryFromDailyBasal() {
        val e = PumpEvent.decode(dailyBasal(at(0, 0), iob = 1.2f, batteryFraction = 0.62))
        assertIs<PumpEvent.DailyBasal>(e)
        assertEquals(62, e.batteryPercent)
        assertEquals(1.2, e.iob, 1e-6)
    }

    @Test
    fun unknownEventDecodesToNull() {
        assertNull(PumpEvent.decode(ev(999, at(0, 0))))
    }

    // --- interpretation ------------------------------------------------------------

    @Test
    fun bolusWithCarbsBecomesFoodMarkerAndLastBolus() {
        val events = listOf(
            bolusRequest1(at(7, 58), id = 7, carbs = 45),
            bolusRequest2(at(7, 58), id = 7),
            bolusCompleted(at(8, 0), id = 7, delivered = 4.5f, iob = 4.5f),
        )
        val r = interpret(events, instant(8, 0))
        val bolus = assertNotNull(r.lastBolus)
        assertEquals(BolusType.Standard, bolus.type)
        assertEquals(4.5, bolus.units, 1e-6)
        assertEquals(45, bolus.carbs)
        assertEquals(instant(8, 0), bolus.timestamp)
        assertEquals(45, r.dailyCarbs)
        assertEquals(ChartEventType.Food, r.status.chartEvents.single().type)
        assertEquals(4.5, r.iob!!, 1e-6)
    }

    @Test
    fun automaticCorrectionIsLabelledAsSuch() {
        val events = listOf(
            bolusRequest1(at(9, 0), id = 8, carbs = 0, type = 2),
            bolusCompleted(at(9, 1), id = 8, delivered = 0.6f, iob = 2.0f),
        )
        val r = interpret(events, instant(9, 1))
        assertEquals(BolusType.Automatic, r.lastBolus!!.type)
        assertNull(r.lastBolus!!.carbs)
        assertEquals(ChartEventType.AutoCorrection, r.status.chartEvents.single().type)
        assertNull(r.dailyCarbs)
    }

    @Test
    fun overrideBolusIsLabelled() {
        val events = listOf(
            bolusRequest1(at(9, 0), id = 9, carbs = 30),
            bolusRequest2(at(9, 0), id = 9, override = true),
            bolusCompleted(at(9, 1), id = 9, delivered = 3.0f, iob = 3.0f),
        )
        assertEquals(BolusType.Override, interpret(events, instant(9, 1)).lastBolus!!.type)
    }

    @Test
    fun abortedBolusWithNothingDeliveredIsIgnored() {
        val events = listOf(bolusCompleted(at(9, 1), id = 9, delivered = 0f, iob = 1.0f, status = 0))
        val r = interpret(events, instant(9, 1))
        assertNull(r.lastBolus)
        assertTrue(r.status.chartEvents.isEmpty())
    }

    @Test
    fun iobDecaysLinearlyBetweenUploads() {
        val events = listOf(bolusCompleted(at(8, 0), id = 1, delivered = 2f, iob = 5.0f))
        assertEquals(5.0, interpret(events, instant(8, 0)).iob!!, 1e-6)
        assertEquals(2.5, interpret(events, instant(8, 0) + 2.5.hours).iob!!, 1e-6)
        assertEquals(0.0, interpret(events, instant(8, 0) + 6.hours).iob!!, 1e-6)
    }

    @Test
    fun suspendZeroesBasalAndMarksControlIq() {
        val events = listOf(
            basalChange(at(7, 0), 1.0f),
            ev(230, at(7, 1)) { u8(3, 3); u8(1, 0); u8(7, 1) },
            ev(11, at(8, 0)) { u8(5, 6); u16(6, 150) },
        )
        val r = interpret(events, instant(8, 30))
        assertEquals(0.0, r.status.currentBasalRate)
        assertEquals(ControlIqState.Suspended, r.status.controlIq)
        assertEquals(listOf(1.0, 0.0), r.status.basalSeries.map { it.rate })
        assertEquals(ChartEventType.Suspend, r.status.chartEvents.single().type)
        assertEquals(150.0, r.status.insulinRemaining!!, 1e-6)

        val resumed = events + ev(12, at(9, 0)) { u16(6, 150) }
        val r2 = interpret(resumed, instant(9, 0))
        assertEquals(1.0, r2.status.currentBasalRate)
        assertEquals(ControlIqState.On, r2.status.controlIq)
    }

    @Test
    fun insulinRemainingFallsWithBasalAndBoluses() {
        val events = listOf(
            ev(33, at(6, 0)) { u32(0, 200); f32(4, 200f) },   // cartridge filled 200u
            basalChange(at(6, 0), 1.0f),                      // 1 u/h
            bolusCompleted(at(8, 0), id = 3, delivered = 5f, iob = 5f),
            basalChange(at(9, 0), 2.0f),                      // 2 u/h from 09:00
        )
        // 06:00-09:00 at 1u/h = 3u, 09:00-10:00 at 2u/h = 2u, bolus 5u => 190
        assertEquals(190.0, interpret(events, instant(10, 0)).status.insulinRemaining!!, 1e-6)
    }

    @Test
    fun batteryUserModeSiteChangeAndCharge() {
        val events = listOf(
            dailyBasal(at(0, 0), iob = 0.4f, batteryFraction = 0.80),
            ev(229, at(22, 0)) { u8(2, 0); u8(3, 1) },
            ev(61, at(12, 0)) { f32(0, 0.3f); u32(4, 3) },
            ev(36, at(13, 0)),
        )
        val r = interpret(events, instant(23, 0))
        assertEquals(80, r.status.batteryPercent)
        assertEquals(UserMode.Sleep, r.status.userMode)
        assertEquals(instant(12, 0), r.status.lastSiteChange)
        assertEquals(instant(13, 0), r.status.lastChargeTime)
        assertEquals(ChartEventType.SiteChange, r.status.chartEvents.single().type)
    }

    @Test
    fun pumpCgmReadingsAreExtractedWithTrendAndInvalidOnesDropped() {
        val events = listOf(
            cgm(at(8, 0), 120, rate = 0),
            cgm(at(8, 5), 126, rate = 1),
            cgm(at(8, 10), 0, rate = 0, valid = false),
            cgm(at(8, 15), 140, rate = -2),
            cgm(at(8, 15), 140, rate = -2), // duplicate backfill
        )
        val r = interpret(events, instant(8, 16))
        assertEquals(listOf(120, 126, 140), r.pumpCgm.map { it.value })
        assertEquals(instant(8, 5), r.pumpCgm[1].timestamp)
        assertEquals(TrendDirection.FortyFiveUp, r.pumpCgm[1].sourceTrend)
        assertEquals(TrendDirection.SingleDown, r.pumpCgm[2].sourceTrend)
    }

    @Test
    fun cgmSessionStartAndStop() {
        val start = listOf(ev(394, at(6, 0)) { u32(0, 1); u32(4, 2) })
        assertEquals(instant(6, 0), interpret(start, instant(7, 0)).status.cgmSessionStart)
        val stopped = start + ev(447, at(6, 30))
        assertNull(interpret(stopped, instant(7, 0)).status.cgmSessionStart)
    }

    @Test
    fun extendedBolusStaysActiveUntilCompleted() {
        val activated = listOf(ev(59, at(8, 0)) { u16(2, 12); f32(4, 1f); f32(8, 3f) })
        val r = interpret(activated, instant(8, 30))
        assertEquals(12L, r.status.activeExtendedBolus!!.bolusId)
        assertEquals(3.0, r.status.activeExtendedBolus!!.units, 1e-6)
        val done = activated + ev(21, at(10, 0)) { u16(0, 12); u16(2, 3); f32(4, 2f); f32(8, 3f); f32(12, 3f) }
        assertNull(interpret(done, instant(10, 1)).status.activeExtendedBolus)
    }

    @Test
    fun emptyLogGivesBaseStatusOnly() {
        val r = interpret(emptyList(), instant(8, 0))
        assertEquals(instant(8, 0), r.status.lastUploadTime)
        assertNull(r.iob)
        assertNull(r.status.batteryPercent)
        assertTrue(r.pumpCgm.isEmpty())
    }
}
