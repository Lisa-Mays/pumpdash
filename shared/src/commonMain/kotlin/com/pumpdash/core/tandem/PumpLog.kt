package com.pumpdash.core.tandem

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * One event from Tandem Source's pump-logs endpoint
 * (`api/reports/bff/pump-logs/{assignmentId}`), which replaced the retired
 * binary `reportsfacade/pumpevents` feed in August 2026. Events arrive as JSON:
 *
 *   eventCode, pumpDateTime (naive pump-local wall clock), estimatedDateTime
 *   (Tandem's UTC time for the same event, clock-change corrected),
 *   sequenceNumber (monotonic), eventProperties {...}
 *
 * Ported from tandem_client.normalize_pump_log_event.
 */
data class PumpLogEvent(
    val code: Int,
    val name: String,
    /** The pump's wall clock, verbatim. Every comparison and the estimate run on this. */
    val pumpTime: LocalDateTime?,
    /** Tandem's UTC time, kept only when it carries an explicit offset. Displayed times use it. */
    val utc: Instant?,
    val seq: Long?,
    /** The event's properties, limited to the keys [EVENT_MAP] lists for its code. */
    val props: Map<String, JsonElement>,
) {
    /** The moment to show: Tandem's UTC time, else the pump clock read in [zone]. */
    fun shown(zone: TimeZone): Instant? = utc ?: pumpTime?.toInstant(zone)

    // A pump event carrying "NaN" or "Infinity" parses to a non-finite Double,
    // which later throws in roundToInt(); drop it as if the key were absent.
    fun num(key: String): Double? =
        (props[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.doubleOrNull?.takeIf { it.isFinite() }

    fun long(key: String): Long? = (props[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }
        ?.let { it.longOrNull ?: it.doubleOrNull?.takeIf { d -> d.isFinite() }?.toLong() }

    /** Truthy the way the pump's flags are: true, or any non-zero number. */
    fun flag(key: String): Boolean {
        val p = props[key] as? JsonPrimitive ?: return false
        if (p is JsonNull) return false
        return p.booleanOrNull ?: ((p.doubleOrNull ?: 0.0) != 0.0)
    }

    companion object {
        /** CGM session start (394) and stop (447). Sessions outlast the 7-day state window. */
        val CGM_SESSION_CODES: Set<Int> = setOf(394, 447)

        /** Sleep or Exercise switched (229). Logged only on a switch, so the newest is kept at any age. */
        val USER_MODE_CODES: Set<Int> = setOf(229)

        /** Pump time or date changed. Kept only so the cache can spot a pump clock change. */
        val CLOCK_CHANGE_CODES: Set<Int> = setOf(13, 14)

        /**
         * Types only needed for the last day: Control-IQ's basal rate (the
         * basal chart and the current rate) and the pump's own CGM readings.
         * About three quarters of the events the app keeps.
         */
        val SHORT_HISTORY_CODES: Set<Int> = setOf(279, 399)

        /**
         * eventCode -> (name, properties kept). Its codes are the eventCodes
         * filter sent to pump-logs ([KEPT_CODES]), so Tandem only sends these;
         * codes not listed are also dropped before caching, in case the filter
         * is ever refused. 34/35/271 carry
         * ibc, the battery percent the pump itself displays. 63 (tubing filled)
         * is left out on purpose: whether insulin remaining should subtract the
         * tubing prime is unconfirmed against the pump screen.
         */
        val EVENT_MAP: Map<Int, Pair<String, List<String>>> = mapOf(
            11 to ("LID_PUMPING_SUSPENDED" to listOf("suspendReason")),
            12 to ("LID_PUMPING_RESUMED" to emptyList()),
            13 to ("LID_TIME_CHANGED" to listOf("timePrior", "timeAfter")),
            14 to ("LID_DATE_CHANGED" to listOf("datePrior", "dateAfter")),
            20 to ("LID_BOLUS_COMPLETED" to listOf("bolusId", "completionStatus", "iob", "insulinDelivered", "insulinRequested")),
            21 to ("LID_BOLEX_COMPLETED" to listOf("bolusId", "insulinDelivered")),
            // insulinVolume is plain units (observed 38)
            33 to ("LID_CARTRIDGE_FILLED" to listOf("insulinVolume", "v2Volume")),
            34 to ("LID_CHARGE_STARTED" to listOf("ibc", "liPoMV")),
            35 to ("LID_CHARGE_STOPPED" to listOf("ibc", "liPoMV")),
            48 to ("LID_CARBS_ENTERED" to listOf("carbAmount", "carbs")),
            59 to ("LID_BOLEX_ACTIVATED" to listOf("bolusId", "bolexSize")),
            61 to ("LID_CANNULA_FILLED" to listOf("primeSize")),
            // Bolus wizard request messages 1 and 3: classify the chart's bolus
            // markers, and carry the carb totals on the Mobi, which never emits
            // 48. When 48 events exist they own the totals, so a pump that emits
            // both never double counts.
            64 to ("LID_BOLUS_REQ1" to listOf("carbAmount", "bg", "bolusId", "bolusType")),
            66 to ("LID_BOLUS_REQ3" to listOf("bolusId", "foodBolusSize", "correctionBolusSize", "totalBolusSize")),
            // The pump's own IOB, daily basal and battery: every 10 minutes while IOB is
            // above 0, only on the hour once it is 0 (seen on a Mobi in October 2026).
            81 to ("LID_DAILY_BASAL" to listOf("dailyTotalBasal", "lastBasalRate", "iob", "ibc", "abc", "liPoMV")),
            229 to ("LID_USER_MODE_CHANGE" to listOf("currentUserMode", "previousUserMode")),
            230 to ("LID_CIQ_STATE" to listOf("currentPcm", "closedLoopPreferred", "pumpSuspended", "cgmAvailable", "sufficientClosedLoopParams")),
            // About hourly fuel-gauge report; ibc is the percent the pump displays.
            271 to ("LID_BATTERY_STATUS" to listOf("ibc", "voltage", "remainingChargeCapacity", "fullChargeCapacity")),
            // Control-IQ commanded basal rate, about every 5 minutes, in milli-units/hour (500 = 0.5 u/h).
            279 to ("LID_CIQ_BASAL_RATE" to listOf("commandedRate", "commandedRateSource")),
            // CGM session started; pumpDateTime is the session start.
            394 to ("LID_CGM_SESSION_STARTED" to listOf("cgmTimestamp")),
            // CGM reading as the pump saw it; glucoseValueStatus 0 is valid.
            399 to ("LID_CGM_READING" to listOf("currentGlucoseDisplayValue", "rate", "glucoseValueStatus")),
            447 to ("LID_CGM_SESSION_STOPPED" to listOf("sessionStopReason")),
        )

        fun isKept(code: Int?): Boolean = code != null && code in EVENT_MAP

        /** Every type the app reads: the eventCodes list sent with each pull. */
        val KEPT_CODES: Set<Int> get() = EVENT_MAP.keys

        /** [KEPT_CODES] without [SHORT_HISTORY_CODES]: what is needed from further back than a day. */
        val LONG_HISTORY_CODES: Set<Int> get() = EVENT_MAP.keys - SHORT_HISTORY_CODES

        fun codeOf(raw: JsonObject): Int? = (raw["eventCode"] as? JsonPrimitive)?.longOrNull?.toInt()

        fun seqOf(raw: JsonObject): Long? = (raw["sequenceNumber"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.longOrNull

        fun pumpTimeTextOf(raw: JsonObject): String? =
            (raw["pumpDateTime"] as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content

        fun pumpTimeOf(raw: JsonObject): LocalDateTime? =
            pumpTimeTextOf(raw)?.let { runCatching { LocalDateTime.parse(it.take(19)) }.getOrNull() }

        /** Tandem's UTC time, only when it carries an explicit offset: a bare time would shift by hours. */
        fun utcOf(raw: JsonObject): Instant? {
            val text = (raw["estimatedDateTime"] as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content
                ?: return null
            return runCatching { Instant.parse(text) }.getOrNull()
        }

        /** The pump clock's offset from UTC at this event, or null when either time is missing. */
        fun clockOffsetOf(raw: JsonObject): Duration? {
            val local = pumpTimeOf(raw) ?: return null
            val utc = utcOf(raw) ?: return null
            return local.toInstant(TimeZone.UTC) - utc
        }

        /** One pump-logs event, or null for codes the pipeline does not consume. */
        fun normalize(raw: JsonObject): PumpLogEvent? {
            val code = codeOf(raw) ?: return null
            val (name, keys) = EVENT_MAP[code] ?: return null
            val props = (raw["eventProperties"] as? JsonObject).orEmpty()
            return PumpLogEvent(
                code = code,
                name = name,
                pumpTime = pumpTimeOf(raw),
                utc = utcOf(raw),
                seq = seqOf(raw),
                props = keys.mapNotNull { k -> props[k]?.let { k to it } }.toMap(),
            )
        }

        /**
         * Battery percent from LiPo millivolts. Fallback only: extraction
         * prefers ibc, the percent the pump itself displays, whenever an event has it.
         */
        fun batteryPercentLookup(millivolts: Double): Int {
            val thresholds = listOf(
                4124 to 100, 4096 to 95, 4058 to 90, 4039 to 85, 4011 to 80,
                3984 to 75, 3956 to 70, 3928 to 65, 3900 to 60, 3872 to 55,
                3844 to 50, 3816 to 45, 3788 to 40, 3760 to 35, 3732 to 30,
                3704 to 25, 3676 to 20, 3648 to 15, 3620 to 10, 3592 to 5,
            )
            for ((threshold, percent) in thresholds) if (millivolts >= threshold) return percent
            return 0
        }
    }
}

/** Pump wall clock shifted by [d]; LocalDateTime has no duration arithmetic of its own. */
internal fun LocalDateTime.shift(d: Duration): LocalDateTime =
    (toInstant(TimeZone.UTC) + d).toLocalDateTime(TimeZone.UTC)

/** Wall-clock difference between two pump times. */
internal fun LocalDateTime.since(earlier: LocalDateTime): Duration =
    toInstant(TimeZone.UTC) - earlier.toInstant(TimeZone.UTC)
