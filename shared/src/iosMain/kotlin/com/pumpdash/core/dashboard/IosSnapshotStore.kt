package com.pumpdash.core.dashboard

import com.pumpdash.core.model.DashboardSnapshot
import com.pumpdash.core.platform.IosDataFolder
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile

/**
 * JSON file in the PumpDash data folder (an App Group container when one is
 * given; not used today, there is no extension to share with). It holds
 * glucose, insulin and bolus history, so it is kept on this phone only,
 * encrypted at rest, unreadable while the phone is locked and never included
 * in a backup ([IosDataFolder]).
 */
@OptIn(ExperimentalForeignApi::class)
class AppGroupSnapshotStore(private val group: String?) : SnapshotStore {

    private val path: String by lazy { "${IosDataFolder.path(group)}/snapshot.json" }

    override suspend fun load(): DashboardSnapshot? {
        val text = NSString.stringWithContentsOfFile(path, encoding = NSUTF8StringEncoding, error = null) ?: return null
        return DashboardEngine.decode(text)
    }

    override suspend fun save(snapshot: DashboardSnapshot) {
        val text = DashboardEngine.encode(snapshot)
        // String to NSString is a supported bridging cast; the compiler cannot see that.
        @Suppress("CAST_NEVER_SUCCEEDS")
        (text as NSString).writeToFile(path, atomically = true, encoding = NSUTF8StringEncoding, error = null)
        IosDataFolder.lock(path)
    }

    override suspend fun clear() {
        NSFileManager.defaultManager.removeItemAtPath(path, error = null)
    }
}

actual fun platformSnapshotStore(group: String?): SnapshotStore = AppGroupSnapshotStore(group)
