package com.pumpdash.core.dashboard

import com.pumpdash.core.math.ComputedTrend
import com.pumpdash.core.math.GlucoseMath
import com.pumpdash.core.math.Trend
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
 * [DashboardSnapshot], keeping one merged glucose history across refreshes.
 *
 * Source rules, ported from hooks/backendState.ts and the server's pump-CGM
 * piggyback: the pump's own CGM readings join the history only while the CGM
 * feed is stale or absent, and the CGM feed wins whenever both carry the same
 * sample. History is merged, never replaced, so a short CGM fetch never wipes
 * the chart and pump readings that filled an outage survive it. The current
 * reading is the newest merged one, so it only moves forward.
 */
class DashboardEngine(
    private val staleAfter: Duration = GlucoseReading.STALE_THRESHOLD,
) {
    var lastTrend: ComputedTrend? = null
        private set

    private var history: List<GlucoseReading> = emptyList()

    fun build(
        cgm: CgmState?,
        pump: PumpInterpretation?,
        now: Instant,
        cgmConfigured: Boolean,
        pumpConfigured: Boolean,
    ): DashboardSnapshot {
        val feedCurrent = cgm?.current
        val feedStale = feedCurrent == null || feedCurrent.isStale(now, staleAfter)

        val feed = (cgm?.history.orEmpty() + listOfNotNull(feedCurrent)).map { it.copy(source = GlucoseSource.Cgm) }
        // A pump reading dated past this is from a pump clock running ahead of
        // the phone (a missed DST change); shown, it would stay "newest" and
        // hold the big number.
        val pumpReadings = if (feedStale) {
            pump?.pumpCgm.orEmpty()
                .filter { it.timestamp <= now + PUMP_FUTURE_TOLERANCE }
                .map { it.copy(source = GlucoseSource.Pump) }
        } else {
            emptyList()
        }
        history = GlucoseMath.trimHistory(
            GlucoseMath.mergeReadings(GlucoseMath.mergeReadings(history, feed), pumpReadings),
            now,
        )
        val current = history.lastOrNull()

        lastTrend = Trend.compute(history, current)

        // Either feed working keeps the dashboard live: with Dexcom failing, the
        // pump's relayed readings carry on, each judged by its own age, rather
        // than every value turning "not connected".
        val status = when {
            !cgmConfigured && !pumpConfigured -> ConnectionStatus.Disconnected
            cgmConfigured && cgm?.status == ConnectionStatus.Connected -> ConnectionStatus.Connected
            pumpConfigured && pump != null -> ConnectionStatus.Connected
            cgm?.status == ConnectionStatus.Error -> ConnectionStatus.Error
            cgm?.status == ConnectionStatus.Connecting -> ConnectionStatus.Connecting
            else -> ConnectionStatus.Disconnected
        }

        return DashboardSnapshot(
            current = current,
            history = history,
            source = current?.source ?: GlucoseSource.Cgm,
            pump = pump?.status ?: PumpStatus.Empty,
            lastBolus = pump?.lastBolus,
            iob = pump?.iob,
            dailyCarbs = pump?.dailyCarbs,
            status = status,
            updatedAt = now,
        )
    }

    /** Restore a saved snapshot's history so the chart and arrow are right straight after launch. */
    fun prime(snapshot: DashboardSnapshot) {
        history = snapshot.history
        lastTrend = Trend.compute(snapshot.history, snapshot.current)
    }

    /**
     * Forget all held glucose history and the last trend. Called when the user
     * signs out or deletes their data, so no reading from the previous account
     * can survive into the next one's chart.
     */
    fun reset() {
        history = emptyList()
        lastTrend = null
    }

    companion object {
        /** On-device snapshot file format. Field names are part of the contract. */
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun encode(s: DashboardSnapshot): String = json.encodeToString(DashboardSnapshot.serializer(), s)
        fun decode(text: String): DashboardSnapshot? =
            runCatching { json.decodeFromString(DashboardSnapshot.serializer(), text) }.getOrNull()

        /** A snapshot older than this is shown, but flagged. */
        val SNAPSHOT_STALE: Duration = 15.minutes

        /** Pump CGM readings dated further ahead of the phone than this are dropped. */
        val PUMP_FUTURE_TOLERANCE: Duration = 2.minutes
    }
}
