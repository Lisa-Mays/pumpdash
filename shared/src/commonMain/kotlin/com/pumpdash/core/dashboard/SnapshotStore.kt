package com.pumpdash.core.dashboard

import com.pumpdash.core.model.DashboardSnapshot

/**
 * The last built [DashboardSnapshot], persisted so the app has something to
 * show the instant it opens, before any network: Application Support on iOS,
 * app storage on Android, `~/.pumpdash` on the JVM.
 */
interface SnapshotStore {
    suspend fun load(): DashboardSnapshot?
    suspend fun save(snapshot: DashboardSnapshot)
    suspend fun clear()
}

class InMemorySnapshotStore : SnapshotStore {
    var current: DashboardSnapshot? = null
    override suspend fun load(): DashboardSnapshot? = current
    override suspend fun save(snapshot: DashboardSnapshot) { current = snapshot }
    override suspend fun clear() { current = null }
}

/** [group] is an optional iOS App Group container; null keeps the file private to the app. */
expect fun platformSnapshotStore(group: String?): SnapshotStore
