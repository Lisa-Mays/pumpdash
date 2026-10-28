package com.pumpdash.core.tandem

import com.pumpdash.core.auth.SecretStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The user's Tandem email and password, kept only so the app can sign back in
 * on its own when Tandem's 1-hour sign-in session has lapsed and the user
 * reopens the app. Stored only when "Stay signed in" is on.
 *
 * Lives in the same platform secure store as the tokens (iOS Keychain,
 * Android Keystore-encrypted file), device-only, never in a backup and never
 * sent anywhere but Tandem's own sign-in page. On iOS it is held with the
 * strict "when unlocked" class, so it is readable only while the phone is
 * unlocked. Cleared on sign-out, on Delete all data, and when the user turns
 * "Stay signed in" off.
 */
@Serializable
data class TandemCredentials(val username: String, val password: String) {
    val isComplete: Boolean get() = username.isNotBlank() && password.isNotBlank()

    /** Never log the password. */
    override fun toString(): String = "TandemCredentials(username=***, password=***)"
}

class TandemCredentialStore(private val secrets: SecretStore) {
    suspend fun load(): TandemCredentials? =
        secrets.load()?.let { runCatching { json.decodeFromString(TandemCredentials.serializer(), it) }.getOrNull() }
            ?.takeIf { it.isComplete }

    suspend fun save(credentials: TandemCredentials) {
        if (credentials.isComplete) secrets.save(json.encodeToString(TandemCredentials.serializer(), credentials))
    }

    suspend fun clear() = secrets.clear()

    suspend fun has(): Boolean = load() != null

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
