package com.pumpdash.core.platform

import android.content.Context
import android.util.Base64
import com.pumpdash.core.auth.KeystoreSecretStore
import com.pumpdash.core.auth.secureRandomBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * A text file in the app's no-backup storage, encrypted with AES-256-GCM.
 *
 * The data key is random, made once per install and stored only sealed by
 * the Android Keystore ([KeystoreSecretStore]), whose own key never leaves
 * the phone's secure hardware. The file is unreadable anywhere else, and
 * no-backup storage is never copied by cloud backup or a device-to-device
 * transfer, so it stays on this phone. The data itself is encrypted in
 * software under that key: Keystore ciphers are slow on the megabytes the
 * Tandem event cache can reach.
 *
 * [legacy] names the plaintext files earlier builds wrote, relative to the
 * app's storage. The first read converts the newest of them; every write
 * deletes them.
 */
internal class SealedFile(private val name: String, private val legacy: List<(Context) -> File> = emptyList()) {

    private val file: File get() = File(PumpDashAndroid.context.noBackupFilesDir, name)

    /** The file's text, or null when there is none or it cannot be opened. */
    suspend fun read(): String? = withContext(Dispatchers.IO) {
        lock.withLock {
            val f = file
            if (f.exists()) {
                val text = runCatching { open(f.readBytes()) }.getOrNull()
                // Unreadable (a torn write, a lost key): drop it; the next save replaces it.
                if (text == null) f.delete()
                text
            } else {
                convertLegacy()
            }
        }
    }

    suspend fun write(text: String): Unit = withContext(Dispatchers.IO) {
        lock.withLock { writeLocked(text) }
    }

    suspend fun delete(): Unit = withContext(Dispatchers.IO) {
        lock.withLock {
            file.delete()
            deleteLegacy()
        }
    }

    private suspend fun writeLocked(text: String) {
        val f = file
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeBytes(seal(text.toByteArray(Charsets.UTF_8)))
        if (!tmp.renameTo(f)) {
            f.delete()
            tmp.renameTo(f)
        }
        deleteLegacy()
    }

    private suspend fun convertLegacy(): String? {
        val context = PumpDashAndroid.context
        val found = legacy.map { it(context) }.filter { it.exists() }.maxByOrNull { it.lastModified() } ?: return null
        val text = runCatching { found.readText() }.getOrNull()
        if (text != null) runCatching { writeLocked(text) }
        deleteLegacy()
        return text
    }

    private fun deleteLegacy() {
        val context = PumpDashAndroid.context
        legacy.forEach { runCatching { it(context).delete() } }
    }

    private suspend fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, dataKey())
        return cipher.iv + cipher.doFinal(plain)
    }

    private suspend fun open(sealed: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, dataKey(), GCMParameterSpec(TAG_BITS, sealed, 0, IV_LEN))
        return String(cipher.doFinal(sealed, IV_LEN, sealed.size - IV_LEN), Charsets.UTF_8)
    }

    private companion object {
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV_LEN = 12
        const val TAG_BITS = 128
        const val KEY_BYTES = 32

        /** One lock for every sealed file: they share the data key, which is made at most once. */
        val lock = Mutex()
        val keyStore = KeystoreSecretStore("data-key")
        var cachedKey: SecretKey? = null

        /** Called only under [lock]. */
        suspend fun dataKey(): SecretKey {
            cachedKey?.let { return it }
            val stored = keyStore.load()?.let { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() }
            val bytes = if (stored != null && stored.size == KEY_BYTES) {
                stored
            } else {
                // None yet (or unreadable): a new key. Files sealed under a lost
                // key fail to open and are dropped, then rebuilt from the next refresh.
                secureRandomBytes(KEY_BYTES).also { keyStore.save(Base64.encodeToString(it, Base64.NO_WRAP)) }
            }
            return SecretKeySpec(bytes, "AES").also { cachedKey = it }
        }
    }
}
