package com.pumpdash.core.model

import kotlinx.serialization.Serializable
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.math.roundToInt

/**
 * Trend as reported by a data source. PumpDash does not display this directly:
 * every source runs through [com.pumpdash.core.math.TrendTracker] instead, so the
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
) {
    val mmolL: Double get() = ((value * 0.0555) * 10).roundToInt() / 10.0

    fun isStale(now: Instant, threshold: Duration = STALE_THRESHOLD): Boolean =
        now - timestamp > threshold

    companion object {
        val STALE_THRESHOLD: Duration = 10.minutes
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
