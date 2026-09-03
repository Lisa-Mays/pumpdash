package com.pumpdash.core.dashboard

import com.pumpdash.core.math.ComputedTrend
import com.pumpdash.core.math.TrendTracker
import com.pumpdash.core.model.ConnectionStatus
import com.pumpdash.core.model.DashboardSnapshot
import com.pumpdash.core.model.GlucoseReading
import com.pumpdash.core.model.GlucoseSource
import com.pumpdash.core.model.PumpStatus
import com.pumpdash.core.provider.CgmState
import com.pumpdash.core.tandem.PumpInterpretation
import kotlinx.serialization.json.Json
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Folds the CGM feed and the pump interpretation into one
 * [DashboardSnapshot], and owns the one [TrendTracker] so the arrow has
 * hysteresis across refreshes.
 *
 * Source selection: the CGM feed wins while it is fresh. When it is absent
 * or stale, the pump's own CGM trace stands in (it lags by an upload, so it
 * is usually stale too, but stale-and-labelled beats blank).
 */
class DashboardEngine(
    private val staleAfter: Duration = GlucoseReading.STALE_THRESHOLD,
) {
    private val tracker = TrendTracker()

    var lastTrend: ComputedTrend? = null
        private set

    fun build(
        cgm: CgmState?,
        pump: PumpInterpretation?,
        now: Instant,
        cgmConfigured: Boolean,
        pumpConfigured: Boolean,
    ): DashboardSnapshot {
        val feedCurrent = cgm?.current
        val feedFresh = feedCurrent != null && !feedCurrent.isStale(now, staleAfter)

        val pumpTrace = pump?.pumpCgm.orEmpty()
        val pumpCurrent = pumpTrace.lastOrNull()

        val feedHistory = cgm?.history.orEmpty()
        val (current, history, source) = when {
            feedFresh -> Triple(feedCurrent, feedHistory, GlucoseSource.Cgm)
            feedCurrent == null && pumpCurrent != null -> Triple(pumpCurrent, pumpTrace, GlucoseSource.Pump)
            feedCurrent != null && pumpCurrent != null && pumpCurrent.timestamp > feedCurrent.timestamp ->
                Triple(pumpCurrent, mergeTraces(feedHistory, pumpTrace), GlucoseSource.Pump)
            feedCurrent != null -> Triple(feedCurrent, feedHistory, GlucoseSource.Cgm)
            else -> Triple(null, emptyList(), GlucoseSource.Cgm)
        }

        lastTrend = tracker.update(history, current)

        val status = when {
            !cgmConfigured && !pumpConfigured -> ConnectionStatus.Disconnected
            cgm?.status == ConnectionStatus.Error -> ConnectionStatus.Error
            cgm?.status == ConnectionStatus.Connecting -> ConnectionStatus.Connecting
            cgmConfigured && cgm?.status == ConnectionStatus.Connected -> ConnectionStatus.Connected
            !cgmConfigured && pumpConfigured && pump != null -> ConnectionStatus.Connected
            else -> ConnectionStatus.Disconnected
        }

        return DashboardSnapshot(
            current = current,
            history = history,
            source = source,
            pump = pump?.status ?: PumpStatus.Empty,
            lastBolus = pump?.lastBolus,
            iob = pump?.iob,
            dailyCarbs = pump?.dailyCarbs,
            status = status,
            updatedAt = now,
        )
    }

    /** Re-run the tracker over a restored snapshot so the arrow is right straight after launch. */
    fun prime(snapshot: DashboardSnapshot) {
        lastTrend = tracker.update(snapshot.history, snapshot.current)
    }

    private fun mergeTraces(a: List<GlucoseReading>, b: List<GlucoseReading>): List<GlucoseReading> {
        val byTime = LinkedHashMap<Instant, GlucoseReading>()
        a.forEach { byTime[it.timestamp] = it }
        b.forEach { byTime.putIfAbsent(it.timestamp, it) }
        return byTime.values.sortedBy { it.timestamp }
    }

    companion object {
        /** On-device snapshot file format. Field names are part of the contract. */
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun encode(s: DashboardSnapshot): String = json.encodeToString(DashboardSnapshot.serializer(), s)
        fun decode(text: String): DashboardSnapshot? =
            runCatching { json.decodeFromString(DashboardSnapshot.serializer(), text) }.getOrNull()

        /** A snapshot older than this is shown, but flagged. */
        val SNAPSHOT_STALE: Duration = 15.minutes
    }
}
