package com.pumpdash.core.tandem

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Decoded history-log events. Field layouts come from the pump's public
 * log format as documented by the tconnectsync project; offsets below are
 * payload offsets (header already stripped, so subtract 10 from the log
 * spec's byte positions).
 *
 * Only events the dashboard uses are decoded. Everything else stays a
 * [RawEvent] and is ignored by the interpreter.
 */
sealed class PumpEvent {
    abstract val raw: RawEvent
    val seqNum: Long get() = raw.seqNum
    fun at(zone: TimeZone): Instant = raw.timestamp(zone)

    /** 3: commanded basal rate changed. */
    data class BasalRateChange(
        override val raw: RawEvent,
        val commandedRate: Double,
        val baseRate: Double,
        val maxRate: Double,
        val changeType: Int,
    ) : PumpEvent()

    /** 11: delivery suspended. [insulinLeft] is cartridge units at that moment. */
    data class Suspended(override val raw: RawEvent, val reason: Int, val insulinLeft: Int) : PumpEvent()

    /** 12: delivery resumed. */
    data class Resumed(override val raw: RawEvent, val insulinLeft: Int) : PumpEvent()

    /** 16: BG entered or auto-populated from CGM; carries the pump's IOB. */
    data class BgReading(override val raw: RawEvent, val bg: Int, val iob: Double, val fromCgm: Boolean) : PumpEvent()

    /** 20 / 21: bolus (or extended bolus) finished. */
    data class BolusCompleted(
        override val raw: RawEvent,
        val bolusId: Int,
        val delivered: Double,
        val requested: Double,
        val iob: Double,
        val status: Int,
        val extended: Boolean,
    ) : PumpEvent() {
        val completed: Boolean get() = status == 3
    }

    /** 33: cartridge filled with [units]. */
    data class CartridgeFilled(override val raw: RawEvent, val units: Double) : PumpEvent()

    /** 36: pump put on charge. */
    data class ChargingStarted(override val raw: RawEvent) : PumpEvent()

    /** 48: carbs entered without a bolus. */
    data class CarbsEntered(override val raw: RawEvent, val carbs: Double) : PumpEvent()

    /** 55 / 59: bolus or extended bolus started. */
    data class BolusActivated(override val raw: RawEvent, val bolusId: Int, val units: Double, val iob: Double, val extended: Boolean) : PumpEvent()

    /** 61: cannula filled; a completed one is a site change. */
    data class CannulaFilled(override val raw: RawEvent, val primeUnits: Double, val status: Int) : PumpEvent() {
        val completed: Boolean get() = status == 3
    }

    /** 64: bolus request, part 1: carbs and type. */
    data class BolusRequest1(
        override val raw: RawEvent,
        val bolusId: Int,
        val bolusType: Int,
        val correctionIncluded: Boolean,
        val carbs: Int,
        val bg: Int,
        val iob: Double,
    ) : PumpEvent() {
        val automatic: Boolean get() = bolusType == 2
    }

    /** 65: bolus request, part 2: options and override flag. */
    data class BolusRequest2(override val raw: RawEvent, val bolusId: Int, val options: Int, val userOverride: Boolean, val durationMinutes: Int) : PumpEvent()

    /** 66: bolus request, part 3: sizes. */
    data class BolusRequest3(override val raw: RawEvent, val bolusId: Int, val food: Double, val correction: Double, val total: Double) : PumpEvent()

    /** 81: once a day: totals, IOB and the battery gauge. */
    data class DailyBasal(override val raw: RawEvent, val dailyTotalBasal: Double, val lastBasalRate: Double, val iob: Double, val batteryPercent: Int) : PumpEvent()

    /** 212 / 213 / 394 / 404 / 406: CGM session started or joined. */
    data class CgmSessionStarted(override val raw: RawEvent) : PumpEvent()

    /** 214 / 447 / 405: CGM session stopped. */
    data class CgmSessionStopped(override val raw: RawEvent) : PumpEvent()

    /** 229: Control-IQ activity mode changed. 0 normal, 1 sleep, 2 exercise, 3 eating soon. */
    data class UserModeChange(override val raw: RawEvent, val currentMode: Int, val previousMode: Int) : PumpEvent()

    /** 230: Control-IQ pump control mode changed. 3 is closed loop. */
    data class ControlModeChange(override val raw: RawEvent, val currentPcm: Int, val pumpSuspended: Boolean, val cgmAvailable: Boolean) : PumpEvent()

    /** 256 / 399 / 372: a CGM reading as the pump saw it. */
    data class CgmReading(
        override val raw: RawEvent,
        val value: Int,
        /** mg/dL per minute as reported, or null when the sensor gave none. */
        val rate: Int?,
        val dataType: Int,
        val valid: Boolean,
        val egvTimestampRaw: Long,
    ) : PumpEvent() {
        /** Reading time: the EGV's own stamp when it looks sane, else the event's. */
        fun readingTime(zone: TimeZone): Instant {
            val eventTime = raw.timestamp(zone)
            if (egvTimestampRaw <= 0) return eventTime
            val egv = (RawEvent.TANDEM_EPOCH + egvTimestampRaw.seconds).toLocalDateTime(TimeZone.UTC).toInstant(zone)
            val drift = (eventTime - egv).absoluteValue
            return if (drift <= 3600.seconds) egv else eventTime
        }
    }

    companion object {
        /** Event ids the dashboard needs, on top of the Source web app's own list. */
        val EXTRA_EVENT_IDS: List<Int> = listOf(81, 48, 36)

        fun decode(e: RawEvent): PumpEvent? = runCatching { decodeOrThrow(e) }.getOrNull()

        private fun decodeOrThrow(e: RawEvent): PumpEvent? = when (e.id) {
            3 -> BasalRateChange(e, e.f32(0).toDouble(), e.f32(4).toDouble(), e.f32(8).toDouble(), e.u8(13))
            11 -> Suspended(e, reason = e.u8(5), insulinLeft = e.u16(6))
            12 -> Resumed(e, insulinLeft = e.u16(6))
            16 -> BgReading(e, bg = e.u16(2), iob = e.f32(4).toDouble(), fromCgm = e.u8(0) == 1)
            20 -> BolusCompleted(e, e.u16(0), e.f32(8).toDouble(), e.f32(12).toDouble(), e.f32(4).toDouble(), e.u16(2), extended = false)
            21 -> BolusCompleted(e, e.u16(0), e.f32(8).toDouble(), e.f32(12).toDouble(), e.f32(4).toDouble(), e.u16(2), extended = true)
            33 -> CartridgeFilled(e, units = e.f32(4).toDouble().takeIf { it > 0 } ?: e.u32(0).toDouble())
            36 -> ChargingStarted(e)
            48 -> CarbsEntered(e, e.f32(0).toDouble())
            55 -> BolusActivated(e, e.u16(2), e.f32(8).toDouble(), e.f32(4).toDouble(), extended = false)
            59 -> BolusActivated(e, e.u16(2), e.f32(8).toDouble(), e.f32(4).toDouble(), extended = true)
            61 -> CannulaFilled(e, e.f32(0).toDouble(), e.u32(4).toInt())
            64 -> BolusRequest1(e, e.u16(2), e.u8(1), e.u8(0) == 1, e.u16(6), e.u16(4), e.f32(8).toDouble())
            65 -> BolusRequest2(e, e.u16(2), e.u8(1), e.u8(15) == 1, e.u16(6))
            66 -> BolusRequest3(e, e.u16(2), e.f32(4).toDouble(), e.f32(8).toDouble(), e.f32(12).toDouble())
            81 -> {
                val msb = e.u8(12); val lsb = e.u8(13)
                val pct = kotlin.math.round((256 * (msb - 14) + lsb) / (3.0 * 256) * 100).toInt()
                DailyBasal(e, e.f32(0).toDouble(), e.f32(4).toDouble(), e.f32(8).toDouble(), pct.coerceIn(0, 100))
            }
            212, 213, 394, 404, 406 -> CgmSessionStarted(e)
            214, 447, 405 -> CgmSessionStopped(e)
            229 -> UserModeChange(e, currentMode = e.u8(3), previousMode = e.u8(2))
            230 -> ControlModeChange(e, currentPcm = e.u8(3), pumpSuspended = e.u8(1) == 1, cgmAvailable = e.u8(7) == 1)
            256, 399 -> {
                val bits = e.u16(14)
                val validEgv = bits and (1 shl 6) != 0
                val rate = e.u8(0).toByte().toInt().takeIf { it != -128 }
                CgmReading(e, value = e.u16(4), rate = rate, dataType = e.u8(1), valid = validEgv && e.u16(4) in 20..600, egvTimestampRaw = e.u32(8))
            }
            372 -> {
                val bits = e.u16(14)
                val validEgv = bits and (1 shl 6) != 0
                CgmReading(e, value = e.u16(4), rate = null, dataType = e.u8(2), valid = validEgv && e.u16(4) in 20..600, egvTimestampRaw = e.u32(8))
            }
            else -> null
        }
    }
}
