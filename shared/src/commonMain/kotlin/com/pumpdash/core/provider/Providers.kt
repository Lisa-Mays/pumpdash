package com.pumpdash.core.provider

import com.pumpdash.core.model.ConnectionStatus
import com.pumpdash.core.model.GlucoseReading
import com.pumpdash.core.model.PumpStatus
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject

/**
 * Provider contracts, ported from src/core/providers/base.ts.
 *
 * PumpDash does not mean "Mobi + G7"; it means "a CGM provider and a pump
 * provider". Anything implementing these two interfaces can drive the app.
 *
 * Nothing in this module may depend on SwiftUI, Compose, Android or UIKit.
 * The whole point is that the iOS app, the Android app, both widget
 * extensions and the test suite all consume exactly this.
 *
 * Two changes from the TypeScript original:
 *  - push updates are a StateFlow rather than an onUpdate callback, so the
 *    background task, the widget refresh path and the UI can all observe the
 *    same source without racing each other.
 *  - the untyped `Record<string, unknown>` pump passthrough is a JsonObject,
 *    which survives the boundary into Swift and Kotlin/Native intact.
 */

/** Background task that watches for new data and broadcasts it. */
interface Poller {
    fun start()
    fun stop()
}

/** What a CGM provider hands to the app. */
data class CgmState(
    val current: GlucoseReading? = null,
    val history: List<GlucoseReading> = emptyList(),
    val status: ConnectionStatus = ConnectionStatus.Disconnected,
)

interface CgmProvider {
    /** Short machine name, e.g. "demo". */
    val id: String

    /** Verify credentials and prime the connection. Throws on bad credentials. */
    suspend fun connect()

    /** Latest state. Never a network call. */
    val state: StateFlow<CgmState>

    /** Begin background polling. Updates arrive through [state]. */
    fun start()

    fun stop()

    /**
     * State with extended history for the requested window. May hit the
     * network; falls back to the cached state on failure.
     */
    suspend fun historyState(hours: Int): CgmState
}

/** Result of a full pump event refetch. */
data class SyncResult(
    val eventCount: Int,
    val state: JsonObject,
)

interface PumpProvider {
    /** Short machine name, e.g. "tandem", "demo". */
    val id: String

    /** Authenticate and prime the provider. Returns metadata when available. */
    suspend fun connect(): JsonObject?

    /** Device metadata: thresholds, last upload, and so on. */
    suspend fun fetchMetadata(): JsonObject?

    /** Freshest raw pump state. May fetch if nothing is cached. */
    suspend fun latestState(): JsonObject?

    /**
     * Raw cached state only, never a network call. Null disables the
     * glucose-update piggyback that the demo provider relies on.
     */
    fun cachedState(): JsonObject?

    /** Raw state -> display state; values are estimated only once the pump's report is over 10 minutes old. */
    fun estimate(state: JsonObject): PumpStatus

    /** Full event refetch. */
    suspend fun sync(days: Int): SyncResult

    /** Background watcher that broadcasts pump updates. */
    fun createPoller(onUpdate: (JsonObject) -> Unit): Poller

    /** Upload-cadence stats for this provider. */
    fun patternSummary(): JsonObject

    /** Release sessions and resources. */
    fun close() {}
}
