package com.pumpdash.core.tandem

import com.pumpdash.core.auth.Pkce
import com.pumpdash.core.auth.TokenSet
import com.pumpdash.core.auth.TokenStore
import com.pumpdash.core.auth.randomState
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.Parameters
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.io.encoding.Base64
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The user has to sign in again. Nothing automatic can fix this. */
class AuthRequiredException(message: String) : Exception(message)

/** Tandem answered with something other than success. */
class TandemApiException(
    val status: Int,
    message: String,
    val retryAfter: Duration? = null,
) : Exception("HTTP $status: $message")

/** Claims PumpDash needs from the id token. */
data class TandemIdentity(
    val pumperId: String,
    val accountId: String?,
    val email: String?,
    val name: String?,
)

/** What the sign-in web view should do with a navigation it is about to make. */
sealed class NavigationDecision {
    /** Let it load. */
    data object Allow : NavigationDecision()

    /** Cancel it and load this URL instead. */
    data class Redirect(val url: String) : NavigationDecision()

    /** Cancel it; the code has been captured. Call [TandemAuth.completeSignIn]. */
    data class Complete(val code: String) : NavigationDecision()

    /** Cancel it; Tandem refused. [retryWithoutOfflineAccess] means try again with the narrower scope. */
    data class Failed(val error: String, val description: String?, val retryWithoutOfflineAccess: Boolean) : NavigationDecision()
}

/**
 * One attempt to sign in. Holds the PKCE pair and `state` for its lifetime,
 * and tells the web view what to do with each navigation.
 *
 * The web view loads [authorizeUrl]. With no session, Tandem's IdP bounces to
 * its sign-in page; the user signs in there; the IdP then redirects to
 * [TandemRegion.redirectUri] with a code bound to our challenge. If Tandem's
 * own web app gets there first (its callback carries a `state` we did not
 * issue), the session cookie now exists, so we simply reload [authorizeUrl]
 * and get our own code without the user doing anything more.
 */
class SignInFlow internal constructor(
    val region: TandemRegion,
    val scopes: List<String>,
    internal val pkce: Pkce,
    val state: String,
) {
    val authorizeUrl: String = buildString {
        append(region.authorizeEndpoint)
        append("?client_id=").append(region.clientId.encodeURLParameter())
        append("&response_type=code")
        append("&scope=").append(scopes.joinToString(" ").encodeURLParameter())
        append("&redirect_uri=").append(region.redirectUri.encodeURLParameter())
        append("&state=").append(state.encodeURLParameter())
        append("&code_challenge=").append(pkce.challenge.encodeURLParameter())
        append("&code_challenge_method=").append(pkce.method)
    }

    val offlineAccessRequested: Boolean get() = "offline_access" in scopes

    fun onNavigation(url: String): NavigationDecision {
        val parsed = runCatching { Url(url) }.getOrNull() ?: return NavigationDecision.Allow
        val target = Url(region.redirectUri)
        val isCallback = parsed.host.equals(target.host, ignoreCase = true) &&
            parsed.encodedPath.trimEnd('/') == target.encodedPath.trimEnd('/')
        if (!isCallback) return NavigationDecision.Allow

        val q = parsed.parameters
        val error = q["error"]
        if (error != null) {
            val invalidScope = error == "invalid_scope" && offlineAccessRequested
            return NavigationDecision.Failed(error, q["error_description"], invalidScope)
        }
        val code = q["code"] ?: return NavigationDecision.Allow
        val theirState = q["state"]
        return if (theirState == state) NavigationDecision.Complete(code)
        else NavigationDecision.Redirect(authorizeUrl)
    }
}

/**
 * Tokens for one Tandem account. Everything that talks to Tandem asks this
 * for a bearer token; it refreshes when needed, once, however many callers
 * ask at the same moment, and it fails closed: a refresh that does not work
 * clears the stored tokens and throws [AuthRequiredException] rather than
 * retrying.
 */
class TandemAuth(
    val region: TandemRegion,
    private val store: TokenStore,
    private val http: HttpClient,
    private val userAgent: String = DEFAULT_USER_AGENT,
    private val clock: () -> Instant = { Clock.System.now() },
    /** Refresh this long before actual expiry. */
    private val leeway: Duration = 60.seconds,
) {
    private val refreshMutex = Mutex()

    fun startSignIn(offlineAccess: Boolean = true): SignInFlow {
        val scopes = buildList {
            add("openid"); add("profile"); add("email")
            if (offlineAccess) add("offline_access")
        }
        return SignInFlow(region, scopes, Pkce.generate(), randomState())
    }

    /** Exchange the code from [NavigationDecision.Complete] for tokens and store them. */
    suspend fun completeSignIn(flow: SignInFlow, code: String): TokenSet {
        val set = tokenRequest(
            Parameters.build {
                append("grant_type", "authorization_code")
                append("client_id", region.clientId)
                append("code", code)
                append("redirect_uri", region.redirectUri)
                append("code_verifier", flow.pkce.verifier)
            },
        )
        store.save(set)
        return set
    }

    /** Stored tokens, if any. Never refreshes. */
    suspend fun current(): TokenSet? = store.load()

    suspend fun isSignedIn(): Boolean = store.load() != null

    suspend fun signOut() = store.clear()

    /** Identity claims from the stored id token, or null when signed out. */
    suspend fun identity(): TandemIdentity? = store.load()?.idToken?.let { decodeIdentity(it) }

    /**
     * A bearer token good for at least [leeway]. Refreshes if needed. Throws
     * [AuthRequiredException] when there is nothing to refresh with or the
     * refresh is rejected.
     */
    suspend fun validAccessToken(): String {
        val now = clock()
        val set = store.load() ?: throw AuthRequiredException("Not signed in")
        if (!set.needsRefresh(now, leeway)) return set.accessToken
        return refreshMutex.withLock {
            // Another caller may have refreshed while we waited for the lock.
            val latest = store.load() ?: throw AuthRequiredException("Signed out during refresh")
            if (!latest.needsRefresh(clock(), leeway)) return latest.accessToken
            refresh(latest).accessToken
        }
    }

    /** Force a refresh, e.g. after a 401 on a token that looked valid. */
    suspend fun forceRefresh(): String = refreshMutex.withLock {
        val latest = store.load() ?: throw AuthRequiredException("Not signed in")
        refresh(latest).accessToken
    }

    private suspend fun refresh(set: TokenSet): TokenSet {
        val refreshToken = set.refreshToken
        if (refreshToken == null) {
            store.clear()
            throw AuthRequiredException("Access token expired and Tandem issued no refresh token")
        }
        val fresh = try {
            tokenRequest(
                Parameters.build {
                    append("grant_type", "refresh_token")
                    append("client_id", region.clientId)
                    append("refresh_token", refreshToken)
                },
            )
        } catch (e: TandemApiException) {
            if (e.status in 400..499) {
                store.clear()
                throw AuthRequiredException("Refresh rejected (${e.status})")
            }
            throw e
        }
        // Some IdPs omit the refresh token on refresh; keep the one we have.
        val merged = if (fresh.refreshToken == null) fresh.copy(refreshToken = refreshToken) else fresh
        store.save(merged)
        return merged
    }

    private suspend fun tokenRequest(form: Parameters): TokenSet {
        val response = http.submitForm(region.tokenEndpoint, form) {
            header(HttpHeaders.UserAgent, userAgent)
            header(HttpHeaders.Accept, "application/json")
            header(HttpHeaders.Origin, region.loginPage.trimEnd('/'))
        }
        val text = response.bodyAsText()
        if (response.status.value !in 200..299) {
            throw TandemApiException(response.status.value, text.take(500), retryAfterOf(response.headers[HttpHeaders.RetryAfter]))
        }
        val json = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: throw TandemApiException(response.status.value, "Token response was not JSON")
        val access = json.str("access_token") ?: throw TandemApiException(response.status.value, "No access_token in response")
        val expiresIn = json["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600L
        val now = clock()
        return TokenSet(
            accessToken = access,
            refreshToken = json.str("refresh_token"),
            idToken = json.str("id_token"),
            tokenType = json.str("token_type") ?: "Bearer",
            scope = json.str("scope"),
            expiresAt = now + expiresIn.seconds,
            issuedAt = now,
        )
    }

    companion object {
        const val DEFAULT_USER_AGENT = "PumpDash/1.0"

        fun retryAfterOf(header: String?): Duration? = header?.trim()?.toLongOrNull()?.seconds

        /** Payload claims of a JWT, unverified. We only read our own token, fresh from Tandem over TLS. */
        fun jwtPayload(jwt: String): JsonObject? {
            val parts = jwt.split('.')
            if (parts.size < 2) return null
            val bytes = runCatching {
                Base64.UrlSafe.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(parts[1])
            }.getOrNull() ?: return null
            return runCatching { Json.parseToJsonElement(bytes.decodeToString()).jsonObject }.getOrNull()
        }

        fun decodeIdentity(idToken: String): TandemIdentity? {
            val p = jwtPayload(idToken) ?: return null
            val pumperId = p.str("pumperId") ?: return null
            return TandemIdentity(
                pumperId = pumperId,
                accountId = p.str("accountId"),
                email = p.str("email"),
                name = p.str("name"),
            )
        }

        private fun JsonObject.str(key: String): String? =
            this[key]?.let { v -> runCatching { v.jsonPrimitive.content }.getOrNull() }
    }
}

/** Absolute URL for a path under the region's source base. */
internal fun TandemRegion.sourceUrl(path: String, params: Map<String, String> = emptyMap()): String {
    val b = URLBuilder(sourceBase + path.trimStart('/'))
    params.forEach { (k, v) -> b.parameters.append(k, v) }
    return b.buildString()
}
