package com.pumpdash.core.tandem

import com.pumpdash.core.auth.Pkce
import com.pumpdash.core.auth.TokenSet
import com.pumpdash.core.auth.TokenStore
import com.pumpdash.core.auth.randomState
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.Parameters
import io.ktor.http.URLBuilder
import io.ktor.http.takeFrom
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

    // Swift reads the decision through these instead of casting to the nested
    // classes: Objective-C export renames nested types and clashing members
    // (Failed.description becomes description_), and these names stay put.

    /** True for [Allow]. */
    val isAllow: Boolean get() = this is Allow

    /** The URL to load instead, for [Redirect]; otherwise null. */
    val redirectUrl: String? get() = (this as? Redirect)?.url

    /** The captured authorization code, for [Complete]; otherwise null. */
    val completionCode: String? get() = (this as? Complete)?.code

    /** What to tell the user, for [Failed]; otherwise null. */
    val failureMessage: String? get() = (this as? Failed)?.let { it.description ?: it.error }

    /** For [Failed]: try again without `offline_access` rather than giving up. */
    val retriesWithoutOfflineAccess: Boolean get() = (this as? Failed)?.retryWithoutOfflineAccess == true
}

/**
 * One attempt to sign in. Holds the PKCE pair and `state` for its lifetime,
 * and tells the web view what to do with each navigation.
 *
 * The web view loads [authorizeUrl]. With no session, Tandem's IdP bounces to
 * its sign-in page; the user signs in there; the IdP then redirects to
 * [TandemRegion.redirectUri] with a code bound to our challenge. If Tandem's
 * own web app gets there first (its callback carries a `state` we did not
 * issue), or Tandem's pages land the user in the Source app instead, the
 * session cookie now exists, so we simply reload [authorizeUrl] and get our
 * own code without the user doing anything more. That reload happens at most
 * [MAX_RESTARTS] times per flow, so a page that keeps bouncing cannot loop.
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

    private var restarts = 0

    fun onNavigation(url: String): NavigationDecision {
        val parsed = runCatching { Url(url) }.getOrNull() ?: return NavigationDecision.Allow
        val target = Url(region.redirectUri)
        val isCallback = parsed.host.equals(target.host, ignoreCase = true) &&
            parsed.encodedPath.trimEnd('/') == target.encodedPath.trimEnd('/')
        if (!isCallback) {
            // Tandem's IdP sends request errors (such as a refused scope) to its
            // own "Link not working" page, not to our callback. Read the error
            // there, so a refused offline_access retries instead of stranding
            // the user on that page.
            if (isTandemErrorPage(parsed)) {
                val error = parsed.parameters["error"] ?: return NavigationDecision.Allow
                return failure(error, parsed.parameters["error_description"])
            }
            // Tandem's pages sent the user on into the Source app: they are
            // signed in now, but our authorize request was dropped. Ask again.
            val sourceHost = Url(region.sourceBase).host
            return if (parsed.host.equals(sourceHost, ignoreCase = true)) restart() else NavigationDecision.Allow
        }

        val q = parsed.parameters
        val error = q["error"]
        if (error != null) return failure(error, q["error_description"])
        val code = q["code"] ?: return NavigationDecision.Allow
        val theirState = q["state"]
        return if (theirState == state) NavigationDecision.Complete(code) else restart()
    }

    private fun failure(error: String, description: String?): NavigationDecision =
        NavigationDecision.Failed(error, description, error == "invalid_scope" && offlineAccessRequested)

    /** Tandem's authorize error page, on the sign-in host or the IdP host (`.../authorize/error`). */
    private fun isTandemErrorPage(url: Url): Boolean {
        val hosts = listOf(Url(region.loginPage).host, Url(region.authorizeEndpoint).host)
        return hosts.any { url.host.equals(it, ignoreCase = true) } &&
            url.encodedPath.trimEnd('/').endsWith("/authorize/error")
    }

    /** Reload [authorizeUrl], up to [MAX_RESTARTS] times; after that, let the page be. */
    private fun restart(): NavigationDecision {
        if (restarts >= MAX_RESTARTS) return NavigationDecision.Allow
        restarts += 1
        return NavigationDecision.Redirect(authorizeUrl)
    }

    companion object {
        /** Reloads of [authorizeUrl] one sign-in may make before giving up on steering. */
        const val MAX_RESTARTS = 3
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
    /** Tandem's sign-in session, for renewing without a refresh token. Null disables silent renewal. */
    private val sessionStore: TandemSessionStore? = null,
) {
    private val refreshMutex = Mutex()

    /** Same engine, but redirects are inspected by hand: the code arrives in a Location header. */
    private val noRedirect: HttpClient by lazy { http.config { followRedirects = false } }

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

    /** Forget the tokens and the sign-in session. */
    suspend fun signOut() {
        store.clear()
        sessionStore?.clear()
    }

    /**
     * Keep Tandem's sign-in session from the web view, so the token can be
     * renewed without the user signing in again. [cookiesByUrl] maps each of
     * [TandemRegion.sessionCookieUrls] to the Cookie header the web view
     * holds for it. Call right after [completeSignIn].
     */
    suspend fun rememberSession(cookiesByUrl: Map<String, String>) {
        val store = sessionStore ?: return
        store.save(TandemSession.fromCookieHeaders(cookiesByUrl, clock()))
    }

    /** Whether a sign-in session is held for silent renewal. */
    suspend fun hasSession(): Boolean = sessionStore?.load() != null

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

    /**
     * Renewal order, as on desktop: the refresh token if Tandem ever issued
     * one, then a silent re-authorize on the saved sign-in session (no
     * password, no web view), then nothing: the user signs in again. A
     * network or server failure anywhere in here propagates with the tokens
     * kept, so polling backs off and tries later instead of signing out.
     */
    private suspend fun refresh(set: TokenSet): TokenSet {
        val refreshToken = set.refreshToken
        if (refreshToken != null) {
            val fresh = try {
                tokenRequest(
                    Parameters.build {
                        append("grant_type", "refresh_token")
                        append("client_id", region.clientId)
                        append("refresh_token", refreshToken)
                    },
                )
            } catch (e: TandemApiException) {
                if (e.status !in 400..499) throw e
                null
            }
            if (fresh != null) {
                // Some IdPs omit the refresh token on refresh; keep the one we have.
                val merged = if (fresh.refreshToken == null) fresh.copy(refreshToken = refreshToken) else fresh
                store.save(merged)
                return merged
            }
        }
        silentRenew()?.let { return it }
        store.clear()
        sessionStore?.clear()
        throw AuthRequiredException(
            if (refreshToken != null) "Refresh rejected and the Tandem session has ended" else "Tandem session ended; sign in again",
        )
    }

    /**
     * Re-run the authorize step with the saved session cookie, the way the
     * Source site renews in the background. Returns the new tokens, or null
     * when there is no session or Tandem has ended it (it answers with its
     * sign-in page, or an error that means "sign in again"). Throws on an
     * outage, so a temporary failure never signs the user out.
     */
    private suspend fun silentRenew(): TokenSet? {
        val sessions = sessionStore ?: return null
        var session = sessions.load() ?: return null
        val flow = startSignIn(offlineAccess = false)
        var url = flow.authorizeUrl
        repeat(MAX_RENEW_HOPS) {
            val host = Url(url).host
            val response = noRedirect.get(url) {
                header(HttpHeaders.UserAgent, userAgent)
                header(HttpHeaders.Accept, "text/html,application/xhtml+xml,*/*")
                session.cookieHeader(host)?.let { header(HttpHeaders.Cookie, it) }
            }
            session = session.withSetCookies(host, response.headers.getAll(HttpHeaders.SetCookie).orEmpty(), clock())
            val status = response.status.value
            if (status == 429 || status >= 500) {
                sessions.save(session)
                throw TandemApiException(status, "Tandem sign-in is unavailable", retryAfterOf(response.headers[HttpHeaders.RetryAfter]))
            }
            val location = response.headers[HttpHeaders.Location]
            if (status !in 300..399 || location == null) {
                // A page instead of a redirect: the sign-in form. The session is gone.
                return null
            }
            val next = URLBuilder(url).takeFrom(location).buildString()
            when (val decision = flow.onNavigation(next)) {
                is NavigationDecision.Complete -> {
                    val set = try {
                        completeSignIn(flow, decision.code)
                    } catch (e: TandemApiException) {
                        // A code the token endpoint refuses will not work next time either.
                        if (e.status in 400..499) return null
                        sessions.save(session)
                        throw e
                    }
                    sessions.save(session.copy(savedAt = clock()))
                    return set
                }
                is NavigationDecision.Failed -> {
                    if (decision.error in REAUTH_ERRORS) return null
                    sessions.save(session)
                    throw TandemApiException(503, "Tandem sign-in is unavailable (${decision.error})")
                }
                is NavigationDecision.Redirect -> url = decision.url
                NavigationDecision.Allow -> url = next
            }
        }
        return null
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

        /** Redirects followed during a silent renewal before giving up. */
        private const val MAX_RENEW_HOPS = 5

        /**
         * Authorize errors that mean "sign in again". Anything else
         * (server_error, temporarily_unavailable) is an outage, not a signed-out user.
         */
        private val REAUTH_ERRORS = setOf("login_required", "access_denied", "interaction_required", "consent_required")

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
