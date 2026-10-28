package com.pumpdash.core.auth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom

private val rng = SecureRandom()

actual fun secureRandomBytes(count: Int): ByteArray = ByteArray(count).also { rng.nextBytes(it) }

/**
 * Desktop/JVM store: one JSON file per service under `~/.pumpdash/`, owner
 * read/write only where the filesystem supports it. This is for the test
 * harness and desktop tooling; Android replaces it with a Keystore-backed
 * store when the Android target is added.
 */
class FileSecretStore(private val file: File) : SecretStore {
    private val mutex = Mutex()

    override suspend fun load(): String? = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (!file.exists()) null else file.readText()
        }
    }

    override suspend fun save(value: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(value)
            runCatching {
                Files.setPosixFilePermissions(tmp.toPath(), PosixFilePermissions.fromString("rw-------"))
            }
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            Unit
        }
    }

    override suspend fun clear() = mutex.withLock {
        withContext(Dispatchers.IO) { file.delete(); Unit }
    }
}

actual fun platformSecretStore(service: String, group: String?, whenUnlockedOnly: Boolean): SecretStore {
    val home = System.getProperty("user.home") ?: "."
    return FileSecretStore(File(File(home, ".pumpdash"), "$service.secret"))
}
