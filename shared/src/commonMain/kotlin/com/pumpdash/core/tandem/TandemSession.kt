package com.pumpdash.core.tandem

import com.pumpdash.core.auth.SecretStore
import io.ktor.http.Url
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Instant

/**
 * Tandem's own sign-in session: the identity provider's cookies, by host,
 * captured from the sign-in web view the moment the user finishes signing in.
 *
 * Tandem refuses `offline_access` for the Source web app's client, so there
 * is no refresh token and the access token lasts 30 minutes. What the Source
 * site itself does instead, and what desktop PumpDash does, is re-run the
 * authorize step in the background: with this session cookie the identity
 * provider answers straight away with a new code, and no password is sent.
 *
 * Kept only in the platform secure store (Keychain / Keystore) and sent only
 * to Tandem's identity provider. Never to Tandem Source, never anywhere else.
 */
@Serializable
data class TandemSession(
    /** Host -> cookie name -> value. */
    val cookies: Map<String, Map<String, String>>,
    val savedAt: Instant,
) {
    val isEmpty: Boolean get() = cookies.values.all { it.isEmpty() }

    /** The Cookie header for a request to [host], or null when nothing is held for it. */
    fun cookieHeader(host: String): String? =
        cookies[host.lowercase()]?.takeIf { it.isNotEmpty() }?.entries?.joinToString("; ") { "${it.key}=${it.value}" }

    /**
     * The session after a response from [host] set or cleared cookies, so a
     * session the provider slides forward on each use stays current.
     */
    fun withSetCookies(host: String, setCookies: List<String>, at: Instant): TandemSession {
        if (setCookies.isEmpty()) return this
        val key = host.lowercase()
        val jar = cookies[key].orEmpty().toMutableMap()
        for (header in setCookies) {
            val parts = header.split(';').map { it.trim() }
            val pair = parts.firstOrNull() ?: continue
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val name = pair.substring(0, eq).trim()
            val value = pair.substring(eq + 1).trim()
            val attrs = parts.drop(1).map { it.lowercase() }
            val expired = value.isEmpty() ||
                attrs.any { it.startsWith("max-age=") && (it.removePrefix("max-age=").trim().toLongOrNull() ?: 1) <= 0 } ||
                attrs.any { it.startsWith("expires=") && it.contains("1970") }
            if (expired) jar.remove(name) else jar[name] = value
        }
        return copy(cookies = cookies + (key to jar.toMap()), savedAt = at)
    }

    /** Never log cookie values. */
    override fun toString(): String =
        "TandemSession(hosts=${cookies.mapValues { it.value.keys }}, savedAt=$savedAt)"

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun encode(s: TandemSession): String = json.encodeToString(serializer(), s)

        fun decode(text: String): TandemSession? = runCatching { json.decodeFromString(serializer(), text) }.getOrNull()

        /**
         * From the web view: [byUrl] maps each of [TandemRegion.sessionCookieUrls]
         * to the Cookie header the web view would send there ("a=1; b=2").
         * Blank or unparseable entries are skipped.
         */
        fun fromCookieHeaders(byUrl: Map<String, String>, at: Instant): TandemSession {
            val cookies = LinkedHashMap<String, Map<String, String>>()
            for ((url, header) in byUrl) {
                val host = runCatching { Url(url).host.lowercase() }.getOrNull()?.takeIf { it.isNotEmpty() } ?: continue
                val jar = LinkedHashMap<String, String>(cookies[host].orEmpty())
                header.split(';').forEach { part ->
                    val eq = part.indexOf('=')
                    if (eq > 0) {
                        val name = part.substring(0, eq).trim()
                        val value = part.substring(eq + 1).trim()
                        if (name.isNotEmpty() && value.isNotEmpty()) jar[name] = value
                    }
                }
                if (jar.isNotEmpty()) cookies[host] = jar
            }
            return TandemSession(cookies, at)
        }
    }
}

/** Where the session lives between launches. A thin typed wrapper over a [SecretStore]. */
class TandemSessionStore(private val secrets: SecretStore) {
    suspend fun load(): TandemSession? = secrets.load()?.let { TandemSession.decode(it) }?.takeUnless { it.isEmpty }
    suspend fun save(session: TandemSession) {
        if (session.isEmpty) secrets.clear() else secrets.save(TandemSession.encode(session))
    }
    suspend fun clear() = secrets.clear()
}

/**
 * The pages whose cookies make up the sign-in session: the authorize
 * endpoint (where the session cookie must go) and the sign-in page.
 */
val TandemRegion.sessionCookieUrls: List<String>
    get() = listOf(authorizeEndpoint, loginPage)
