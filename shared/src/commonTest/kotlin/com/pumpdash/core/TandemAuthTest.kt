package com.pumpdash.core

import com.pumpdash.core.auth.InMemorySecretStore
import com.pumpdash.core.auth.InMemoryTokenStore
import com.pumpdash.core.auth.TokenSet
import com.pumpdash.core.tandem.AuthRequiredException
import com.pumpdash.core.tandem.NavigationDecision
import com.pumpdash.core.tandem.SignInFlow
import com.pumpdash.core.tandem.TandemApiException
import com.pumpdash.core.tandem.TandemAuth
import com.pumpdash.core.tandem.TandemRegion
import com.pumpdash.core.tandem.TandemSession
import com.pumpdash.core.tandem.TandemSessionStore
import com.pumpdash.core.tandem.sessionCookieUrls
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
import kotlin.test.assertFalse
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
        assertEquals("openid profile email tandem.devices.assign offline_access", q["scope"])
        assertEquals(region.redirectUri, q["redirect_uri"])
        assertEquals(flow.state, q["state"])
        assertEquals(flow.pkce.challenge, q["code_challenge"])
        assertEquals("S256", q["code_challenge_method"])
    }

    @Test
    fun withoutOfflineAccessScopeIsNarrower() {
        val flow = auth(InMemoryTokenStore(), HttpClient(MockEngine { error("no network") })).startSignIn(offlineAccess = false)
        assertEquals("openid profile email tandem.devices.assign", Url(flow.authorizeUrl).parameters["scope"])
    }

    @Test
    fun navigationDecisions() {
        val flow = auth(InMemoryTokenStore(), HttpClient(MockEngine { error("no network") })).startSignIn()
        assertIs<NavigationDecision.Allow>(flow.onNavigation("https://sso.tandemdiabetes.com/"))
        assertIs<NavigationDecision.Allow>(flow.onNavigation("https://sso.tandemdiabetes.com/login?ReturnUrl=x"))
        assertIs<NavigationDecision.Allow>(flow.onNavigation("not a url at all"))

        val ours = flow.onNavigation("https://source.tandemdiabetes.com/authorize/callback?code=abc123&state=${flow.state}")
        assertEquals(NavigationDecision.Complete("abc123"), ours)

        val theirs = flow.onNavigation("https://source.tandemdiabetes.com/authorize/callback?code=zzz&state=someone-elses")
        assertEquals(NavigationDecision.Redirect(flow.authorizeUrl), theirs)

        val scope = flow.onNavigation("https://source.tandemdiabetes.com/authorize/callback?error=invalid_scope&error_description=nope")
        assertEquals(NavigationDecision.Failed("invalid_scope", "nope", retryWithoutOfflineAccess = true), scope)

        val denied = flow.onNavigation("https://source.tandemdiabetes.com/authorize/callback?error=access_denied")
        assertEquals(NavigationDecision.Failed("access_denied", null, retryWithoutOfflineAccess = false), denied)
    }

    @Test
    fun invalidScopeWithoutOfflineAccessDoesNotSuggestRetry() {
        val flow = auth(InMemoryTokenStore(), HttpClient(MockEngine { error("no network") })).startSignIn(offlineAccess = false)
        val d = flow.onNavigation("https://source.tandemdiabetes.com/authorize/callback?error=invalid_scope")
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

    // --- silent renewal from the sign-in session --------------------------------

    private val idpHost = "tdcservices.tandemdiabetes.com"

    /**
     * A fake identity provider: an authorize request carrying the live session
     * cookie answers with a code (and slides the cookie forward); anything else
     * gets the sign-in page. [mode] switches in an outage or an error redirect.
     */
    private class Idp {
        var liveCookie = "S1"
        var mode = "ok" // ok | expired | login_required | unavailable | down | badcode
        var refreshRejected = true
    }

    private fun idpClient(rec: Recorder, idp: Idp) = client(rec) { req ->
        val path = req.url.encodedPath
        when {
            path.endsWith("/connect/authorize") -> {
                val state = req.url.parameters["state"]!!
                val cookie = req.headers[HttpHeaders.Cookie].orEmpty()
                when {
                    idp.mode == "down" -> respond("busy", HttpStatusCode.ServiceUnavailable, headersOf(HttpHeaders.RetryAfter, "300"))
                    idp.mode == "unavailable" -> respond("", HttpStatusCode.Found,
                        headersOf(HttpHeaders.Location, "${region.redirectUri}?error=temporarily_unavailable&state=$state"))
                    idp.mode == "login_required" -> respond("", HttpStatusCode.Found,
                        headersOf(HttpHeaders.Location, "${region.redirectUri}?error=login_required&state=$state"))
                    idp.mode != "expired" && cookie.contains("idsrv.session=${idp.liveCookie}") -> {
                        val rotated = "S" + (idp.liveCookie.drop(1).toInt() + 1)
                        idp.liveCookie = rotated
                        respond("", HttpStatusCode.Found, io.ktor.http.headers {
                            append(HttpHeaders.Location, "${region.redirectUri}?code=C2&state=$state")
                            append(HttpHeaders.SetCookie, "idsrv.session=$rotated; path=/accounts; secure; httponly")
                        })
                    }
                    else -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "/accounts/login?ReturnUrl=%2Fconnect"))
                }
            }
            path.endsWith("/accounts/login") -> respond("<html>sign in</html>", HttpStatusCode.OK)
            path.endsWith("/connect/token") -> {
                val form = (req.body as FormDataContent).formData
                when {
                    form["grant_type"] == "refresh_token" && idp.refreshRejected ->
                        respond("""{"error":"invalid_grant"}""", HttpStatusCode.BadRequest)
                    idp.mode == "badcode" -> respond("""{"error":"invalid_grant"}""", HttpStatusCode.BadRequest)
                    else -> {
                        val (h, b) = ok(tokenJson(access = "acc2", refresh = null, expiresIn = 1800))
                        respond(b, HttpStatusCode.OK, h)
                    }
                }
            }
            else -> respond("nope", HttpStatusCode.NotFound)
        }
    }

    private fun sessionAuth(store: InMemoryTokenStore, sessions: TandemSessionStore, http: HttpClient) =
        TandemAuth(region, store, http, clock = { now }, sessionStore = sessions)

    private suspend fun savedSession(cookie: String = "S1"): TandemSessionStore {
        val sessions = TandemSessionStore(InMemorySecretStore())
        sessions.save(TandemSession.fromCookieHeaders(
            mapOf(region.authorizeEndpoint to "idsrv.session=$cookie; idsrv=A", region.loginPage to "lang=en"), T0,
        ))
        return sessions
    }

    @Test
    fun anExpiredTokenRenewsFromTheSessionWithoutTheUser() = runTest {
        val rec = Recorder()
        val idp = Idp()
        val store = InMemoryTokenStore(stored(0.seconds, refresh = null))
        val sessions = savedSession()
        val a = sessionAuth(store, sessions, idpClient(rec, idp))

        assertEquals("acc2", a.validAccessToken())
        assertEquals("acc2", store.load()!!.accessToken)

        // One authorize hop carrying the session cookie, then one code exchange. No password anywhere.
        val authorize = rec.requests[0]
        assertEquals(idpHost, authorize.url.host)
        assertEquals("idsrv.session=S1; idsrv=A", authorize.headers[HttpHeaders.Cookie])
        assertEquals("openid profile email tandem.devices.assign", authorize.url.parameters["scope"])
        val form = rec.form(1)
        assertEquals("authorization_code", form["grant_type"])
        assertEquals("C2", form["code"])
        assertNotNull(form["code_verifier"])
        assertEquals(2, rec.requests.size)

        // The provider slid the session forward; the next renewal uses the new cookie.
        assertEquals("idsrv.session=S2; idsrv=A", sessions.load()!!.cookieHeader(idpHost))
        now += 31.minutes
        assertEquals("acc2", a.validAccessToken())
        assertEquals("idsrv.session=S2; idsrv=A", rec.requests[2].headers[HttpHeaders.Cookie])
    }

    @Test
    fun aRejectedRefreshTokenFallsBackToTheSession() = runTest {
        val rec = Recorder()
        val store = InMemoryTokenStore(stored(0.seconds, refresh = "ref"))
        val a = sessionAuth(store, savedSession(), idpClient(rec, Idp()))
        assertEquals("acc2", a.validAccessToken())
        assertEquals("refresh_token", rec.form(0)["grant_type"])
    }

    @Test
    fun aRevokedTokenRenewsFromTheSessionOnForceRefresh() = runTest {
        val rec = Recorder()
        val store = InMemoryTokenStore(stored(1.hours, refresh = null))
        val a = sessionAuth(store, savedSession(), idpClient(rec, Idp()))
        assertEquals("acc2", a.forceRefresh())
    }

    @Test
    fun anEndedSessionMeansSignInAgainAndForgetsEverything() = runTest {
        val rec = Recorder()
        val idp = Idp().apply { mode = "expired" }
        val store = InMemoryTokenStore(stored(0.seconds, refresh = null))
        val sessions = savedSession()
        val a = sessionAuth(store, sessions, idpClient(rec, idp))
        assertFailsWith<AuthRequiredException> { a.validAccessToken() }
        assertNull(store.load())
        assertNull(sessions.load())
        // It followed the redirect to the sign-in page and stopped there: no token request.
        assertTrue(rec.requests.none { it.url.encodedPath.endsWith("/connect/token") })
        assertEquals(listOf("/accounts/api/connect/authorize", "/accounts/login"), rec.requests.map { it.url.encodedPath })
    }

    @Test
    fun loginRequiredMeansSignInAgain() = runTest {
        val store = InMemoryTokenStore(stored(0.seconds, refresh = null))
        val sessions = savedSession()
        val a = sessionAuth(store, sessions, idpClient(Recorder(), Idp().apply { mode = "login_required" }))
        assertFailsWith<AuthRequiredException> { a.validAccessToken() }
        assertNull(store.load())
        assertNull(sessions.load())
    }

    @Test
    fun aCodeTheTokenEndpointRefusesMeansSignInAgain() = runTest {
        val store = InMemoryTokenStore(stored(0.seconds, refresh = null))
        val a = sessionAuth(store, savedSession(), idpClient(Recorder(), Idp().apply { mode = "badcode" }))
        assertFailsWith<AuthRequiredException> { a.validAccessToken() }
        assertNull(store.load())
    }

    @Test
    fun anOutageNeverSignsTheUserOut() = runTest {
        for (mode in listOf("down", "unavailable")) {
            val store = InMemoryTokenStore(stored(0.seconds, refresh = null))
            val sessions = savedSession()
            val a = sessionAuth(store, sessions, idpClient(Recorder(), Idp().apply { this.mode = mode }))
            val e = assertFailsWith<TandemApiException>(mode) { a.validAccessToken() }
            assertEquals(503, e.status, mode)
            assertNotNull(store.load(), mode)
            assertNotNull(sessions.load(), mode)
        }
    }

    @Test
    fun signOutForgetsTheSession() = runTest {
        val store = InMemoryTokenStore(stored(1.hours))
        val sessions = savedSession()
        val a = sessionAuth(store, sessions, HttpClient(MockEngine { error("no network") }))
        assertTrue(a.hasSession())
        a.signOut()
        assertNull(store.load())
        assertNull(sessions.load())
        assertFalse(a.hasSession())
    }

    @Test
    fun rememberSessionKeepsOnlyRealCookiesKeyedByHost() = runTest {
        val sessions = TandemSessionStore(InMemorySecretStore())
        val a = sessionAuth(InMemoryTokenStore(), sessions, HttpClient(MockEngine { error("no network") }))
        a.rememberSession(mapOf(region.authorizeEndpoint to "a=1; b=; junk; c=3", region.loginPage to ""))
        val s = sessions.load()!!
        assertEquals("a=1; c=3", s.cookieHeader(idpHost))
        assertNull(s.cookieHeader("sso.tandemdiabetes.com"))
        assertTrue(!s.toString().contains("=1"), "values must never reach logs: $s")

        // Nothing usable from the web view leaves no session at all.
        a.rememberSession(mapOf(region.authorizeEndpoint to ""))
        assertNull(sessions.load())
    }

    @Test
    fun setCookieUpdatesAndDeletes() {
        val s = TandemSession.fromCookieHeaders(mapOf(region.authorizeEndpoint to "a=1; b=2"), T0)
            .withSetCookies(idpHost, listOf("a=9; Path=/", "b=; Max-Age=0", "c=3; Expires=Thu, 01 Jan 1970 00:00:00 GMT"), T0)
        assertEquals("a=9", s.cookieHeader(idpHost))
    }

    @Test
    fun theSessionComesFromTheAuthorizeAndSignInPages() {
        assertEquals(listOf(region.authorizeEndpoint, region.loginPage), region.sessionCookieUrls)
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

    @Test
    fun navigationDecisionAccessorsForSwift() {
        val allow: NavigationDecision = NavigationDecision.Allow
        assertTrue(allow.isAllow)
        assertNull(allow.redirectUrl)
        assertNull(allow.completionCode)
        assertNull(allow.failureMessage)
        assertFalse(allow.retriesWithoutOfflineAccess)

        assertEquals("https://x/y", NavigationDecision.Redirect("https://x/y").redirectUrl)
        assertEquals("abc", NavigationDecision.Complete("abc").completionCode)
        assertFalse(NavigationDecision.Complete("abc").isAllow)

        val withText = NavigationDecision.Failed("invalid_scope", "offline_access refused", true)
        assertEquals("offline_access refused", withText.failureMessage)
        assertTrue(withText.retriesWithoutOfflineAccess)
        val bare = NavigationDecision.Failed("access_denied", null, false)
        assertEquals("access_denied", bare.failureMessage)
        assertFalse(bare.retriesWithoutOfflineAccess)
    }

    @Test
    fun landingInTheSourceAppRestartsOurAuthorize() {
        val flow = auth(InMemoryTokenStore(), HttpClient(MockEngine { error("no network") })).startSignIn()
        // Tandem's own sign-in finished and sent the user to Source: ask for our code again.
        assertEquals(NavigationDecision.Redirect(flow.authorizeUrl), flow.onNavigation("https://source.tandemdiabetes.com/"))
        assertEquals(NavigationDecision.Redirect(flow.authorizeUrl), flow.onNavigation("https://source.tandemdiabetes.com/dashboard"))
        // A foreign callback counts against the same budget.
        assertEquals(
            NavigationDecision.Redirect(flow.authorizeUrl),
            flow.onNavigation("https://source.tandemdiabetes.com/authorize/callback?code=zzz&state=someone-elses"),
        )
        // Budget spent: the page is left alone rather than looping.
        assertEquals(3, SignInFlow.MAX_RESTARTS)
        assertIs<NavigationDecision.Allow>(flow.onNavigation("https://source.tandemdiabetes.com/"))
        // Our own code still completes.
        assertEquals(
            NavigationDecision.Complete("abc"),
            flow.onNavigation("https://source.tandemdiabetes.com/authorize/callback?code=abc&state=${flow.state}"),
        )
    }

    @Test
    fun euCallbackOnTheSourceHostIsStillTheCallback() {
        val eu = TandemAuth(TandemRegion.EU, InMemoryTokenStore(), HttpClient(MockEngine { error("no network") }))
        val flow = eu.startSignIn()
        assertEquals(
            NavigationDecision.Complete("c1"),
            flow.onNavigation("https://source.eu.tandemdiabetes.com/authorize/callback?code=c1&state=${flow.state}"),
        )
        assertEquals(NavigationDecision.Redirect(flow.authorizeUrl), flow.onNavigation("https://source.eu.tandemdiabetes.com/"))
    }

    @Test
    fun countryCookieMatchesTheRegionDataCentre() {
        assertEquals("td_origin_country", TandemRegion.US.countryCookieName)
        assertEquals("US", TandemRegion.US.countryCookieValue)
        assertEquals("GB", TandemRegion.EU.countryCookieValue)
        assertEquals("tandemdiabetes.com", TandemRegion.US.countryCookieDomain)
        assertEquals(
            "td_origin_country=US; Domain=tandemdiabetes.com; Path=/; Max-Age=31536000; Secure",
            TandemRegion.US.countryCookieHeader,
        )
        // Every sign-in host sits under the cookie's domain.
        for (r in TandemRegion.all) {
            for (u in listOf(r.loginPage, r.authorizeEndpoint, r.redirectUri)) {
                assertTrue(Url(u).host.endsWith("." + r.countryCookieDomain), u)
            }
        }
    }

    @Test
    fun tandemErrorPageIsReadAsAFailure() {
        // Live Tandem answers a refused scope with these two hops, not with our callback.
        val hop = "https://tdcservices.tandemdiabetes.com/accounts/api/authorize/error?errorId=CfDJ8abc"
        val page = "https://sso.tandemdiabetes.com/authorize/error?error=invalid_scope&error_description=Invalid%20scope"

        val wide = auth(InMemoryTokenStore(), HttpClient(MockEngine { error("no network") })).startSignIn(offlineAccess = true)
        assertIs<NavigationDecision.Allow>(wide.onNavigation(hop))
        assertEquals(NavigationDecision.Failed("invalid_scope", "Invalid scope", retryWithoutOfflineAccess = true), wide.onNavigation(page))

        val narrow = auth(InMemoryTokenStore(), HttpClient(MockEngine { error("no network") })).startSignIn(offlineAccess = false)
        assertEquals(NavigationDecision.Failed("invalid_scope", "Invalid scope", retryWithoutOfflineAccess = false), narrow.onNavigation(page))

        // Other pages on the sign-in host are still just pages.
        assertIs<NavigationDecision.Allow>(narrow.onNavigation("https://sso.tandemdiabetes.com/auth/callback"))
        assertIs<NavigationDecision.Allow>(narrow.onNavigation("https://sso.tandemdiabetes.com/error/general"))
    }
}
