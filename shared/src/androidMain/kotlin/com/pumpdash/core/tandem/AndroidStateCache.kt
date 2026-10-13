package com.pumpdash.core.tandem

import android.content.Context
import com.pumpdash.core.platform.SealedFile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File

/**
 * The raw Tandem state, encrypted under a Keystore-sealed key in the app's
 * no-backup storage ([SealedFile]): it holds pump event data, so it is
 * unreadable off this phone and never carried off it by cloud backup or a
 * device-to-device transfer. A plaintext copy from an earlier build is
 * converted and deleted.
 */
class AndroidTandemStateCache : StateCache {
    private val sealed = SealedFile(
        "tandem-state.sealed",
        legacy = listOf({ c: Context -> File(c.noBackupFilesDir, "tandem-state.json") }),
    )

    override suspend fun load(): JsonObject? =
        sealed.read()?.let { text -> runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() }

    override suspend fun save(state: JsonObject) = sealed.write(state.toString())

    override suspend fun clear() = sealed.delete()
}

actual fun platformTandemStateCache(group: String?): StateCache? = AndroidTandemStateCache()
