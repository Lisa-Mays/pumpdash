package com.pumpdash.core.model

import kotlinx.serialization.Serializable
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.math.roundToInt

/**
 * Trend as reported by a data source. PumpDash does not display this directly:
 * every source runs through [com.pumpdash.core.math.Trend] instead, so the
 * arrow, the word beside it and the summary sentence can never disagree.
 */
@Serializable
enum class TrendDirection {
    DoubleUp,
    SingleUp,
    FortyFiveUp,
    Flat,
    FortyFiveDown,
    SingleDown,
    DoubleDown,
    NotComputable,
    RateOutOfRange,
    None,
}

/**
 * A single CGM reading.
 *
 * Ported from types/glucose.ts, with two deliberate changes:
 *  - mmolL is derived rather than stored; it was never independent data.
 *  - isStale is a function of a caller-supplied `now` rather than a stored
 *    boolean. A value that silently goes wrong as time passes has no business
 *    being a field, and a widget rendering an hour after the fetch needs to
 *    evaluate staleness at render time, not at parse time.
 */
@Serializable
data class GlucoseReading(
    /** mg/dL */
    val value: Int,
    val timestamp: Instant,
    /** What the source claimed. Informational only. */
    val sourceTrend: TrendDirection = TrendDirection.None,
    /** Which feed produced it. The CGM feed wins when both carry the same sample. */
    val source: GlucoseSource = GlucoseSource.Cgm,
) {
    val mmolL: Double get() = ((value * 0.0555) * 10).roundToInt() / 10.0

    /**
     * Stale once two 5-minute samples have been missed, plus slack. A reading
     * dated ahead of [now] (pump clock skew) counts as just taken.
     */
    fun isStale(now: Instant, threshold: Duration = STALE_THRESHOLD): Boolean =
        now - timestamp > threshold

    companion object {
        val STALE_THRESHOLD: Duration = 12.minutes
    }
}

/**
 * Glucose thresholds. Defaults are the standard clinical values; the pump
 * overrides high/low from its own profile when it reports them.
 */
@Serializable
data class GlucoseRange(
    val urgentLow: Int = 55,
    val low: Int = 70,
    val high: Int = 180,
    val urgentHigh: Int = 250,
) {
    companion object {
        val Default = GlucoseRange()

        /** Pump-profile thresholds outside this are bad data, not a setting. */
        private val PLAUSIBLE = 40..400

        /**
         * The pump profile's low/high thresholds when it reports sensible
         * ones, else the defaults. The urgent bands stay outside them, so an
         * in-range value is never "urgent".
         */
        fun forPump(lowThreshold: Int?, highThreshold: Int?): GlucoseRange {
            var low = lowThreshold?.takeIf { it in PLAUSIBLE } ?: Default.low
            var high = highThreshold?.takeIf { it in PLAUSIBLE } ?: Default.high
            if (low >= high) {
                low = Default.low
                high = Default.high
            }
            return GlucoseRange(
                urgentLow = minOf(Default.urgentLow, low),
                low = low,
                high = high,
                urgentHigh = maxOf(Default.urgentHigh, high),
            )
        }
    }
}

@Serializable
enum class GlucoseZone { UrgentLow, Low, InRange, High, UrgentHigh }

@Serializable
enum class ConnectionStatus { Connected, Connecting, Error, Disconnected }

/** Where the current reading came from. Pump CGM is the backup when the CGM feed is absent or stale. */
@Serializable
enum class GlucoseSource { Cgm, Pump }

/** Urgency tier for device/status values; drives calm -> amber -> red styling in each UI. */
@Serializable
enum class StatusLevel { Ok, Warn, Danger }

@Serializable
enum class DexcomRegion { US, OUS, JP }

/** A Dexcom Share sign-in. Kept only in the phone's secure store and sent only to Dexcom. */
@Serializable
data class DexcomCredentials(
    val username: String,
    val password: String,
    val region: DexcomRegion,
) {
    /** Never log or display the password. */
    override fun toString(): String = "DexcomCredentials(username=$username, region=$region)"

    companion object {
        private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        fun encode(c: DexcomCredentials): String = json.encodeToString(serializer(), c)
        fun decode(text: String): DexcomCredentials? = runCatching { json.decodeFromString(serializer(), text) }.getOrNull()
    }
}
