package com.pumpdash.core.model

import kotlinx.serialization.Serializable
import kotlin.time.Instant

/**
 * Standard: a wizard bolus. Automatic: a Control-IQ correction, which skips
 * the wizard. Combo: a standard bolus with an extended part started within
 * two minutes of it. Override is no longer derived (the pump-logs feed has no
 * override flag in the events PumpDash keeps) but stays decodable in saved
 * snapshots.
 */
@Serializable
enum class BolusType { Standard, Automatic, Override, Combo }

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
 * Every field is nullable because any of these may be missing from the
 * pump's log. Null means "not reported", which is a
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
    /**
     * When the pump last reported, i.e. its newest IOB snapshot (event 81).
     * Tandem's UTC time for it when known, else the pump clock. Estimates
     * run forward from here. The pump logs it only every 10 minutes, so
     * "Pump data" ages are measured from [latestEventTime] when there is one.
     */
    val dataTime: Instant? = null,
    /**
     * Tandem's UTC time of the newest pump event of any type (CGM and basal
     * land every ~5 minutes): how current the pump feed is. Null from caches
     * written before it existed, and for logs without UTC times.
     */
    val latestEventTime: Instant? = null,
    /** Insulin remaining was projected forward from [dataTime]. */
    val insulinEstimated: Boolean = false,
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
    /** Thresholds actually in force: sensible pump-profile values win over the defaults. */
    val ranges: GlucoseRange
        get() = GlucoseRange.forPump(pump.lowThreshold, pump.highThreshold)
}
