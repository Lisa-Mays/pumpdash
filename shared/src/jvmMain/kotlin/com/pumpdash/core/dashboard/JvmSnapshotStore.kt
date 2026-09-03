package com.pumpdash.core.dashboard

import com.pumpdash.core.model.DashboardSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

class FileSnapshotStore(private val file: File) : SnapshotStore {
    override suspend fun load(): DashboardSnapshot? = withContext(Dispatchers.IO) {
        if (!file.exists()) null else DashboardEngine.decode(file.readText())
    }

    override suspend fun save(snapshot: DashboardSnapshot) = withContext(Dispatchers.IO) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(DashboardEngine.encode(snapshot))
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        Unit
    }

    override suspend fun clear() = withContext(Dispatchers.IO) { file.delete(); Unit }
}

actual fun platformSnapshotStore(group: String?): SnapshotStore {
    val home = System.getProperty("user.home") ?: "."
    return FileSnapshotStore(File(File(home, ".pumpdash"), "snapshot.json"))
}
