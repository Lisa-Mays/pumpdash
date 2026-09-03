package com.pumpdash.core.auth

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * What a successful sign-in or refresh leaves behind. Serialised as-is into
 * the platform secure store, so field names are part of the on-device format.
 */
@Serializable
data class TokenSet(
    val accessToken: String,
    val refreshToken: String?,
    val idToken: String? = null,
    val tokenType: String = "Bearer",
    val scope: String? = null,
    /** Absolute expiry of [accessToken]. */
    val expiresAt: Instant,
    /** When this set was issued; informational, drives the "signed in since" UI. */
    val issuedAt: Instant,
) {
    /** True if the access token will expire within [leeway] of [now]. */
    fun needsRefresh(now: Instant, leeway: Duration = 60.seconds): Boolean =
        now + leeway >= expiresAt

    /** Same set with the secrets blanked, for logs and bug reports. */
    fun redacted(): TokenSet = copy(
        accessToken = "***",
        refreshToken = refreshToken?.let { "***" },
        idToken = idToken?.let { "***" },
    )

    companion object {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun encode(set: TokenSet): String = json.encodeToString(serializer(), set)

        fun decode(text: String): TokenSet? = runCatching { json.decodeFromString(serializer(), text) }.getOrNull()
    }
}

/**
 * Where tokens live between launches. The iOS actual is a Keychain item in
 * the App Group so the widget extension and the background task read the
 * same one; the Android actual will be Keystore-wrapped DataStore.
 *
 * Every implementation must be safe to call from several processes: the
 * refresh path replaces the whole set atomically and re-reads before use.
 */
interface TokenStore {
    suspend fun load(): TokenSet?
    suspend fun save(set: TokenSet)
    suspend fun clear()
}

/** Tests and the demo provider. Nothing persists. */
class InMemoryTokenStore(initial: TokenSet? = null) : TokenStore {
    private val mutex = Mutex()
    private var current: TokenSet? = initial
    var saves: Int = 0
        private set

    override suspend fun load(): TokenSet? = mutex.withLock { current }
    override suspend fun save(set: TokenSet) = mutex.withLock { current = set; saves += 1 }
    override suspend fun clear() = mutex.withLock { current = null }
}

/**
 * The platform's secure store for [service]. [group] is the iOS App Group
 * identifier (ignored elsewhere) so widgets share the item with the app.
 */
expect fun platformTokenStore(service: String, group: String? = null): TokenStore
