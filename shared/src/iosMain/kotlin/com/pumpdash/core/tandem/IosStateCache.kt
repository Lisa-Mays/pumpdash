package com.pumpdash.core.tandem

import com.pumpdash.core.platform.IosDataFolder
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile

/**
 * The raw Tandem state as a JSON file in the PumpDash data folder: on this
 * phone only, encrypted at rest, unreadable while the phone is locked and
 * never included in a backup ([IosDataFolder]).
 */
@OptIn(ExperimentalForeignApi::class)
class IosTandemStateCache(private val group: String?) : StateCache {

    private val path: String by lazy { "${IosDataFolder.path(group)}/tandem-state.json" }

    override suspend fun load(): JsonObject? {
        val text = NSString.stringWithContentsOfFile(path, encoding = NSUTF8StringEncoding, error = null) ?: return null
        return runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
    }

    override suspend fun save(state: JsonObject) {
        // String to NSString is a supported bridging cast; the compiler cannot see that.
        @Suppress("CAST_NEVER_SUCCEEDS")
        (state.toString() as NSString).writeToFile(path, atomically = true, encoding = NSUTF8StringEncoding, error = null)
        IosDataFolder.lock(path)
    }

    override suspend fun clear() {
        NSFileManager.defaultManager.removeItemAtPath(path, error = null)
    }
}

actual fun platformTandemStateCache(group: String?): StateCache? = IosTandemStateCache(group)
