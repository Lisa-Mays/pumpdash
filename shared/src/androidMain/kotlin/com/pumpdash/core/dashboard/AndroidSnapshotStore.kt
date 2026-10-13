package com.pumpdash.core.dashboard

import android.content.Context
import com.pumpdash.core.model.DashboardSnapshot
import com.pumpdash.core.platform.SealedFile
import java.io.File

/**
 * The dashboard snapshot (glucose, insulin and bolus history), encrypted
 * under a Keystore-sealed key in the app's no-backup storage ([SealedFile]).
 * Plaintext copies from earlier builds (no-backup storage, and files storage
 * before that) are converted and deleted.
 */
class AndroidSnapshotStore : SnapshotStore {
    private val sealed = SealedFile(
        "snapshot.sealed",
        legacy = listOf(
            { c: Context -> File(c.noBackupFilesDir, "snapshot.json") },
            { c: Context -> File(c.filesDir, "snapshot.json") },
        ),
    )

    override suspend fun load(): DashboardSnapshot? = sealed.read()?.let { DashboardEngine.decode(it) }

    override suspend fun save(snapshot: DashboardSnapshot) = sealed.write(DashboardEngine.encode(snapshot))

    override suspend fun clear() = sealed.delete()
}

actual fun platformSnapshotStore(group: String?): SnapshotStore = AndroidSnapshotStore()
