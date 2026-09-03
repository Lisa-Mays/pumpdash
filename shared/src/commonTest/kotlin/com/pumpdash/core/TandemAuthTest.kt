package com.pumpdash.core

import com.pumpdash.core.auth.InMemoryTokenStore
import com.pumpdash.core.auth.TokenSet
import com.pumpdash.core.tandem.AuthRequiredException
import com.pumpdash.core.tandem.NavigationDecision
import com.pumpdash.core.tandem.TandemApiException
import com.pumpdash.core.tandem.TandemAuth
import com.pumpdash.core.tandem.TandemRegion
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class TandemAuthTest {

    private val region = TandemRegion.US
    private var now: Instant = T0

    private class Recorder {
        val requests = mutableListOf<HttpRequestData>()
        fun form(i: Int): Map<String, String> {
            val body = requests[i].body as FormDataContent
            return body.formData.entries().associate { it.key to it.value.first() }
        }
    }

    private fun tokenJson(access: String = "acc", refresh: String? = "ref", expiresIn: Int = 3600, idToken: String? = null) = buildString {
        append("""{"access_token":"$access","token_type":"Bearer","expires_in":$expiresIn""")
        if (refresh != null) append(""","refresh_token":"$refresh"""")
        if (idToken != null) append(""","id_token":"$idToken"""")
        append(""","scope":"openid profile email"}""")
    }

    private fun client(
        recorder: Recorder,
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ) = HttpClient(MockEngine { req -> recorder.requests += req; handler(req) })

    private fun ok(body: String) = headersOf(HttpHeaders.ContentType, "application/json") to body

    private fun auth(store: InMemoryTokenStore, http: HttpClient) =
        TandemAuth(region, store, http, clock = { now })

    private fun stored(expiresIn: kotlin.time.Duration, refresh: String? = "ref", id: String? = null) =
        TokenSet("old", refresh, idToken = id, expiresAt = T0 + expiresIn, issuedAt = T0)

    // --- sign-in flow ------------------------------------------------------------

    @Test
    fun authorizeUrlCarriesPkceStateAndScopes() {
        val flow = auth(InMemoryTokenStore(), HttpClient(MockEngine { error("no network") })).startSignIn()
        val url = Url(flow.authorizeUrl)
        assertEquals("tdcservices.tandemdiabetes.com", url.host)
        val q = url.parameters
        assertEquals(region.clientId, q["client_id"])
        assertEquals("code", q["response_type"])
        assertEquals("openid profile email offline_access", q["scope"])
        assertEquals(region.redirectUri, q["redirect_uri"])
        assertEquals(flow.state, q["state"])
        assertEquals(flow.pkce.challenge, q["code_challenge"])
        assertEquals("S256", q["code_challenge_method"])
    }

    @Test
    fun withoutOfflineAccessScopeIsNarrower() {
        val flow = auth(InMemoryTokenStore(), HttpClient(MockEngine { error("no network") })).startSignIn(offlineAccess = false)
        assertEquals("openid profile email", Url(flow.authorizeUrl).parameters["scope"])
    }

    @Test
    fun navigationDecisions() {
        val flow = auth(InMemoryTokenStore(), HttpClient(MockEngine { error("no network") })).startSignIn()
        assertIs<NavigationDecision.Allow>(flow.onNavigation("https://sso.tandemdiabetes.com/"))
        assertIs<NavigationDecision.Allow>(flow.onNavigation("https://sso.tandemdiabetes.com/login?ReturnUrl=x"))
        assertIs<NavigationDecision.Allow>(flow.onNavigation("not a url at all"))

        val ours = flow.onNavigation("https://sso.tandemdiabetes.com/auth/callback?code=abc123&state=${flow.state}")
        assertEquals(NavigationDecision.Complete("abc123"), ours)

        val theirs = flow.onNavigation("https://sso.tandemdiabetes.com/auth/callback?code=zzz&state=someone-elses")
        assertEquals(NavigationDecision.Redirect(flow.authorizeUrl), theirs)

        val scope = flow.onNavigation("https://sso.tandemdiabetes.com/auth/callback?error=invalid_scope&error_description=nope")
        assertEquals(NavigationDecision.Failed("invalid_scope", "nope", retryWithoutOfflineAccess = true), scope)

        val denied = flow.onNavigation("https://sso.tandemdiabetes.com/auth/callback?error=access_denied")
        assertEquals(NavigationDecision.Failed("access_denied", null, retryWithoutOfflineAccess = false), denied)
    }

    @Test
    fun invalidScopeWithoutOfflineAccessDoesNotSuggestRetry() {
        val flow = auth(InMemoryTokenStore(), HttpClient(MockEngine { error("no network") })).startSignIn(offlineAccess = false)
        val d = flow.onNavigation("https://sso.tandemdiabetes.com/auth/callback?error=invalid_scope")
        assertEquals(NavigationDecision.Failed("invalid_scope", null, retryWithoutOfflineAccess = false), d)
    }

    @Test
    fun completeSignInExchangesCodeWithVerifierAndStores() = runTest {
        val rec = Recorder()
        val store = InMemoryTokenStore()
        val http = client(rec) { req ->
            assertEquals(region.tokenEndpoint, req.url.toString())
            assertEquals("PumpDash/1.0", req.headers[HttpHeaders.UserAgent])
            val (h, b) = ok(tokenJson(expiresIn = 1800))
            respond(b, HttpStatusCode.OK, h)
        }
        val a = auth(store, http)
        val flow = a.startSignIn()
        val set = a.completeSignIn(flow, "the-code")

        val form = rec.form(0)
        assertEquals("authorization_code", form["grant_type"])
        assertEquals("the-code", form["code"])
        assertEquals(flow.pkce.verifier, form["code_verifier"])
        assertEquals(region.redirectUri, form["redirect_uri"])
        assertEquals(region.clientId, form["client_id"])

        assertEquals("acc", set.accessToken)
        assertEquals("ref", set.refreshToken)
        assertEquals(T0 + 30.minutes, set.expiresAt)
        assertEquals(set, store.load())
    }

    // --- token lifecycle ---------------------------------------------------------

    @Test
    fun freshTokenNeedsNoNetwork() = runTest {
        val rec = Recorder()
        val store = InMemoryTokenStore(stored(1.hours))
        val a = auth(store, client(rec) { error("must not be called") })
        assertEquals("old", a.validAccessToken())
        assertEquals(0, rec.requests.size)
    }

    @Test
    fun nearExpiryRefreshesOnceAndStoresNewSet() = runTest {
        val rec = Recorder()
        val store = InMemoryTokenStore(stored(30.seconds))
        val a = auth(store, client(rec) { val (h, b) = ok(tokenJson(access = "new", refresh = "ref2")); respond(b, HttpStatusCode.OK, h) })
        assertEquals("new", a.validAccessToken())
        assertEquals(1, rec.requests.size)
        val form = rec.form(0)
        assertEquals("refresh_token", form["grant_type"])
        assertEquals("ref", form["refresh_token"])
        assertEquals("ref2", store.load()!!.refreshToken)
        assertEquals("new", a.validAccessToken())
        assertEquals(1, rec.requests.size)
    }

    @Test
    fun refreshWithoutRotatedTokenKeepsTheOldRefreshToken() = runTest {
        val rec = Recorder()
        val store = InMemoryTokenStore(stored(0.seconds))
        val a = auth(store, client(rec) { val (h, b) = ok(tokenJson(access = "new", refresh = null)); respond(b, HttpStatusCode.OK, h) })
        a.validAccessToken()
        assertEquals("ref", store.load()!!.refreshToken)
    }

    @Test
    fun concurrentCallersShareOneRefresh() = runTest {
        val rec = Recorder()
        val store = InMemoryTokenStore(stored(0.seconds))
        val a = auth(store, client(rec) { val (h, b) = ok(tokenJson(access = "new")); respond(b, HttpStatusCode.OK, h) })
        val results = (1..20).map { async { a.validAccessToken() } }.awaitAll()
        assertTrue(results.all { it == "new" })
        assertEquals(1, rec.requests.size)
        assertEquals(1, store.saves)
    }

    @Test
    fun rejectedRefreshClearsTokensAndRequiresSignIn() = runTest {
        val rec = Recorder()
        val store = InMemoryTokenStore(stored(0.seconds))
        val a = auth(store, client(rec) { respond("""{"error":"invalid_grant"}""", HttpStatusCode.BadRequest) })
        assertFailsWith<AuthRequiredException> { a.validAccessToken() }
        assertNull(store.load())
        // And it does not keep hammering the endpoint afterwards.
        assertFailsWith<AuthRequiredException> { a.validAccessToken() }
        assertEquals(1, rec.requests.size)
    }

    @Test
    fun serverErrorDuringRefreshKeepsTokensForALaterTry() = runTest {
        val rec = Recorder()
        val store = InMemoryTokenStore(stored(0.seconds))
        val a = auth(store, client(rec) { respond("boom", HttpStatusCode.BadGateway, headersOf(HttpHeaders.RetryAfter, "120")) })
        val e = assertFailsWith<TandemApiException> { a.validAccessToken() }
        assertEquals(502, e.status)
        assertEquals(120.seconds, e.retryAfter)
        assertNotNull(store.load())
    }

    @Test
    fun noRefreshTokenMeansSignInAgain() = runTest {
        val rec = Recorder()
        val store = InMemoryTokenStore(stored(0.seconds, refresh = null))
        val a = auth(store, client(rec) { error("must not be called") })
        assertFailsWith<AuthRequiredException> { a.validAccessToken() }
        assertNull(store.load())
        assertEquals(0, rec.requests.size)
    }

    @Test
    fun signedOutIsAuthRequired() = runTest {
        val a = auth(InMemoryTokenStore(), HttpClient(MockEngine { error("no network") }))
        assertFailsWith<AuthRequiredException> { a.validAccessToken() }
        assertNull(a.identity())
    }

    // --- identity ---------------------------------------------------------------

    @Test
    fun identityComesFromIdTokenClaims() = runTest {
        val payload = """{"sub":"1","pumperId":"P-42","accountId":"A-7","email":"x@y.z","name":"Pat"}"""
        val jwt = "eyJhbGciOiJSUzI1NiJ9." +
            Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(payload.encodeToByteArray()) +
            ".sig"
        val a = auth(InMemoryTokenStore(stored(1.hours, id = jwt)), HttpClient(MockEngine { error("no network") }))
        val id = a.identity()!!
        assertEquals("P-42", id.pumperId)
        assertEquals("A-7", id.accountId)
        assertEquals("x@y.z", id.email)
        assertEquals("Pat", id.name)
        assertNull(TandemAuth.decodeIdentity("garbage"))
    }
}
