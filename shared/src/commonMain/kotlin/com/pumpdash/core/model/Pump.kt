package com.pumpdash.core.model

import kotlinx.serialization.Serializable
import kotlin.time.Instant

@Serializable
enum class BolusType { Standard, Automatic, Override }

@Serializable
data class BolusEvent(
    val type: BolusType,
    val units: Double,
    val carbs: Int?,
    val timestamp: Instant,
)

@Serializable
data class ActiveExtendedBolus(
    val bolusId: Long,
    val units: Double,
    val timestamp: Instant,
)

@Serializable
enum class ChartEventType { Food, Correction, AutoCorrection, Suspend, SiteChange }

/** A marker drawn in the chart's event lane. */
@Serializable
data class ChartEventMarker(
    val t: Instant,
    val type: ChartEventType,
    val units: Double? = null,
    val carbs: Int? = null,
)

/** A commanded basal rate point, u/h. */
@Serializable
data class BasalPoint(
    val t: Instant,
    val rate: Double,
)

/** Control-IQ activity mode. Null means the pump did not report one. */
@Serializable
enum class UserMode { Standard, Sleep, Exercise }

@Serializable
enum class ControlIqState { On, Off, Suspended }

/**
 * Display-ready pump state, after estimation. Ported from types/glucose.ts.
 *
 * Every field is nullable because the pump uploads roughly hourly and any of
 * these may be unknown between uploads. Null means "not reported", which is a
 * different thing from zero, and the UI renders it as "---".
 */
@Serializable
data class PumpStatus(
    val batteryPercent: Int? = null,
    val insulinRemaining: Double? = null,
    val lastChargeTime: Instant? = null,
    val lastSiteChange: Instant? = null,
    val lastUploadTime: Instant? = null,
    val activeExtendedBolus: ActiveExtendedBolus? = null,
    /** Pump-profile high glucose threshold, mg/dL. */
    val highThreshold: Int? = null,
    /** Pump-profile low glucose threshold, mg/dL. */
    val lowThreshold: Int? = null,
    /** Pump-profile site-change reminder interval, days. */
    val siteChangeDays: Int? = null,
    val userMode: UserMode? = null,
    val controlIq: ControlIqState? = null,
    /** Commanded basal rate, u/h. Zero while suspended. */
    val currentBasalRate: Double? = null,
    /** Newest CGM session start. Null means unknown or stopped. */
    val cgmSessionStart: Instant? = null,
    val chartEvents: List<ChartEventMarker> = emptyList(),
    val basalSeries: List<BasalPoint> = emptyList(),
) {
    companion object {
        val Empty = PumpStatus()
    }
}

/**
 * Everything the dashboard renders, in one snapshot.
 *
 * This is the type written to the shared container (App Group on iOS,
 * DataStore on Android) and read back by the widgets. Keeping it one flat
 * serialisable value is what lets a widget render without touching the
 * network or the provider stack.
 */
@Serializable
data class DashboardSnapshot(
    val current: GlucoseReading? = null,
    val history: List<GlucoseReading> = emptyList(),
    val source: GlucoseSource = GlucoseSource.Cgm,
    val pump: PumpStatus = PumpStatus.Empty,
    val lastBolus: BolusEvent? = null,
    val iob: Double? = null,
    val dailyCarbs: Int? = null,
    val status: ConnectionStatus = ConnectionStatus.Disconnected,
    val updatedAt: Instant? = null,
) {
    /** Thresholds actually in force: pump profile wins over the defaults. */
    val ranges: GlucoseRange
        get() = GlucoseRange(
            urgentLow = GlucoseRange.Default.urgentLow,
            low = pump.lowThreshold ?: GlucoseRange.Default.low,
            high = pump.highThreshold ?: GlucoseRange.Default.high,
            urgentHigh = GlucoseRange.Default.urgentHigh,
        )
}
