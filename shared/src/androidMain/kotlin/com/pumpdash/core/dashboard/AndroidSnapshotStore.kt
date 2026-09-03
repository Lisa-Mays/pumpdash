package com.pumpdash.core.dashboard

import com.pumpdash.core.model.DashboardSnapshot
import com.pumpdash.core.platform.PumpDashAndroid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** JSON file in the app's private storage. */
class AndroidSnapshotStore : SnapshotStore {
    private val file: File get() = File(PumpDashAndroid.context.filesDir, "snapshot.json")

    override suspend fun load(): DashboardSnapshot? = withContext(Dispatchers.IO) {
        val f = file
        if (!f.exists()) null else DashboardEngine.decode(f.readText())
    }

    override suspend fun save(snapshot: DashboardSnapshot) = withContext(Dispatchers.IO) {
        val f = file
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(DashboardEngine.encode(snapshot))
        if (!tmp.renameTo(f)) {
            f.delete()
            tmp.renameTo(f)
        }
        Unit
    }

    override suspend fun clear() = withContext(Dispatchers.IO) { file.delete(); Unit }
}

actual fun platformSnapshotStore(group: String?): SnapshotStore = AndroidSnapshotStore()
