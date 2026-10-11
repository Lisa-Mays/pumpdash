package com.pumpdash.core.dashboard

import com.pumpdash.core.model.DashboardSnapshot
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile

/**
 * JSON file in Application Support, or in an App Group container when one
 * is given (not used today; there is no extension to share with).
 */
@OptIn(ExperimentalForeignApi::class)
class AppGroupSnapshotStore(private val group: String?) : SnapshotStore {

    private val path: String by lazy {
        val fm = NSFileManager.defaultManager
        val dir: NSURL? = group?.let { fm.containerURLForSecurityApplicationGroupIdentifier(it) }
            ?: fm.URLsForDirectory(NSApplicationSupportDirectory, NSUserDomainMask).firstOrNull() as? NSURL
        val base = dir?.path ?: NSFileManager.defaultManager.currentDirectoryPath
        val folder = "$base/PumpDash"
        fm.createDirectoryAtPath(folder, withIntermediateDirectories = true, attributes = null, error = null)
        "$folder/snapshot.json"
    }

    override suspend fun load(): DashboardSnapshot? {
        val text = NSString.stringWithContentsOfFile(path, encoding = NSUTF8StringEncoding, error = null) ?: return null
        return DashboardEngine.decode(text)
    }

    override suspend fun save(snapshot: DashboardSnapshot) {
        val text = DashboardEngine.encode(snapshot)
        // String to NSString is a supported bridging cast; the compiler cannot see that.
        @Suppress("CAST_NEVER_SUCCEEDS")
        (text as NSString).writeToFile(path, atomically = true, encoding = NSUTF8StringEncoding, error = null)
    }

    override suspend fun clear() {
        NSFileManager.defaultManager.removeItemAtPath(path, error = null)
    }
}

actual fun platformSnapshotStore(group: String?): SnapshotStore = AppGroupSnapshotStore(group)
