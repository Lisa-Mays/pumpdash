package com.pumpdash.core.auth

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.pumpdash.core.platform.PumpDashAndroid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val rng = SecureRandom()

actual fun secureRandomBytes(count: Int): ByteArray = ByteArray(count).also { rng.nextBytes(it) }

/**
 * AES-GCM under a non-exportable Android Keystore key, one file per
 * service in the app's private files directory. The key never leaves the
 * hardware-backed store; the file is useless without it, so backups and
 * root reads get ciphertext only.
 */
class KeystoreSecretStore(private val service: String) : SecretStore {
    private val mutex = Mutex()
    private val file: File get() = File(File(PumpDashAndroid.context.noBackupFilesDir, "secrets"), "$service.bin")

    override suspend fun load(): String? = mutex.withLock {
        withContext(Dispatchers.IO) {
            val f = file
            if (!f.exists()) return@withContext null
            runCatching {
                val bytes = f.readBytes()
                val iv = bytes.copyOfRange(0, IV_LEN)
                val body = bytes.copyOfRange(IV_LEN, bytes.size)
                val cipher = Cipher.getInstance(TRANSFORM)
                cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
                String(cipher.doFinal(body), Charsets.UTF_8)
            }.getOrNull()
        }
    }

    override suspend fun save(value: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val body = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            val f = file
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeBytes(cipher.iv + body)
            if (!tmp.renameTo(f)) {
                f.delete()
                tmp.renameTo(f)
            }
            Unit
        }
    }

    override suspend fun clear() = mutex.withLock {
        withContext(Dispatchers.IO) { file.delete(); Unit }
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "pumpdash.secrets"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV_LEN = 12
    }
}

actual fun platformSecretStore(service: String, group: String?, whenUnlockedOnly: Boolean): SecretStore = KeystoreSecretStore(service)
