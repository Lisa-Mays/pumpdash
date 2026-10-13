package com.pumpdash.core.platform

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileProtectionComplete
import platform.Foundation.NSFileProtectionKey
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask

/**
 * Where PumpDash keeps health data on the phone: Application Support/PumpDash
 * (or the same folder in an App Group container when one is given).
 *
 * The folder and every file in it are kept on this phone only and locked:
 *  - NSFileProtectionComplete: encrypted at rest and unreadable while the
 *    phone is locked. New files in the folder inherit it, and each write sets
 *    it again, because an atomic write replaces the file;
 *  - excluded from backup: never copied to iCloud or a computer backup, so
 *    it cannot be restored onto another device.
 */
@OptIn(ExperimentalForeignApi::class)
internal object IosDataFolder {

    // Foundation's key and value constants arrive in Kotlin as String?, and the
    // attribute parameters take Map<Any?, *>: the map is typed to match.
    private val protection: Map<Any?, Any?> = mapOf<Any?, Any?>(NSFileProtectionKey to NSFileProtectionComplete)

    /** The folder's path, created and locked on first use. */
    fun path(group: String?): String {
        val fm = NSFileManager.defaultManager
        val dir: NSURL? = group?.let { fm.containerURLForSecurityApplicationGroupIdentifier(it) }
            ?: fm.URLsForDirectory(NSApplicationSupportDirectory, NSUserDomainMask).firstOrNull() as? NSURL
        val base = dir?.path ?: fm.currentDirectoryPath
        val folder = "$base/PumpDash"
        fm.createDirectoryAtPath(folder, withIntermediateDirectories = true, attributes = protection, error = null)
        // A folder left by an earlier build has neither setting yet.
        lock(folder, isDirectory = true)
        return folder
    }

    /** Applies both settings to a file just written (or to the folder itself). */
    fun lock(path: String, isDirectory: Boolean = false) {
        NSFileManager.defaultManager.setAttributes(protection, ofItemAtPath = path, error = null)
        NSURL.fileURLWithPath(path, isDirectory = isDirectory)
            .setResourceValue(NSNumber(bool = true), forKey = NSURLIsExcludedFromBackupKey, error = null)
    }
}
