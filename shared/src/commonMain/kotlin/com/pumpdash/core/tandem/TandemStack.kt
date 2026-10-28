package com.pumpdash.core.tandem

import com.pumpdash.core.auth.InMemorySecretStore
import com.pumpdash.core.auth.TokenStore
import com.pumpdash.core.auth.platformSecretStore
import kotlin.time.Instant
import com.pumpdash.core.auth.platformTokenStore
import com.pumpdash.core.net.PollingPolicy
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Clock

/**
 * Everything the phone apps need, wired with defaults, behind a surface that
 * survives the trip into Swift: no default arguments, no Duration, no
 * function types, no Instant. Strings and numbers only.
 *
 * Both platforms construct exactly one of these and keep it for the life of
 * the process.
 */
class TandemStack internal constructor(
    val region: TandemRegion,
    store: TokenStore,
    private val http: HttpClient,
    userAgent: String,
    zone: TimeZone,
    private val clock: () -> Instant,
    sessionStore: TandemSessionStore = TandemSessionStore(InMemorySecretStore()),
    authLog: TandemAuthLog = TandemAuthLog(null, clock),
    val credentials: TandemCredentialStore = TandemCredentialStore(InMemorySecretStore()),
    private val prefStore: com.pumpdash.core.auth.SecretStore = InMemorySecretStore(),
) {
    /**
     * @param regionId "US" or "EU".
     * @param keychainGroup iOS Keychain access group, or null.
     * @param pumpZoneId IANA zone the pump clock is set to, or null for the device zone.
     */
    constructor(regionId: String, keychainGroup: String?, userAgent: String, pumpZoneId: String?) : this(
        region = TandemRegion.byId(regionId),
        store = platformTokenStore("tandem-${TandemRegion.byId(regionId).id.lowercase()}", keychainGroup),
        http = com.pumpdash.core.dashboard.pumpDashHttpClient(),
        userAgent = userAgent,
        zone = pumpZoneId?.let { runCatching { TimeZone.of(it) }.getOrNull() } ?: TimeZone.currentSystemDefault(),
        clock = { Clock.System.now() },
        sessionStore = TandemSessionStore(
            platformSecretStore("tandem-session-${TandemRegion.byId(regionId).id.lowercase()}", keychainGroup),
        ),
        authLog = TandemAuthLog(platformSecretStore("tandem-authlog-${TandemRegion.byId(regionId).id.lowercase()}", keychainGroup)),
        credentials = TandemCredentialStore(
            platformSecretStore("tandem-credentials-${TandemRegion.byId(regionId).id.lowercase()}", keychainGroup, whenUnlockedOnly = true),
        ),
        prefStore = platformSecretStore("tandem-prefs-${TandemRegion.byId(regionId).id.lowercase()}", keychainGroup),
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val auth: TandemAuth = TandemAuth(region, store, http, userAgent, clock, sessionStore = sessionStore, log = authLog)
    val client: TandemSourceClient = TandemSourceClient(auth, http, userAgent)
    val policy: PollingPolicy = PollingPolicy(TandemSourceProvider.PUMP_POLICY)
    val provider: TandemSourceProvider = TandemSourceProvider(
        client = client,
        policy = policy,
        zone = zone,
        cache = platformTandemStateCache(null),
        clock = clock,
        scope = scope,
    )

    // --- sign-in -------------------------------------------------------------

    fun startSignIn(offlineAccess: Boolean): SignInFlow = auth.startSignIn(offlineAccess)

    @Throws(Exception::class)
    suspend fun completeSignIn(flow: SignInFlow, code: String) {
        auth.completeSignIn(flow, code)
        policy.reset()
    }

    /**
     * Sign-in that also keeps Tandem's session, so the 30-minute token renews
     * in the background instead of asking the user to sign in again.
     * [sessionCookies] maps each of [sessionCookieUrls] to the Cookie header
     * the sign-in web view holds for it, read the moment the code arrives.
     */
    @Throws(Exception::class)
    suspend fun completeSignIn(flow: SignInFlow, code: String, sessionCookies: Map<String, String>) {
        auth.completeSignIn(flow, code)
        auth.rememberSession(sessionCookies)
        policy.reset()
    }

    /** Pages whose cookies the sign-in web view should hand to [completeSignIn]. */
    fun sessionCookieUrls(): List<String> = region.sessionCookieUrls

    /** Whether the token can renew without the user (a sign-in session is held). */
    suspend fun keepsSession(): Boolean = auth.hasSession()

    suspend fun isSignedIn(): Boolean = auth.isSignedIn()

    /** Signed in, or the session lapsed and the stored sign-in can sign back in. */
    suspend fun hasAccount(): Boolean = auth.isSignedIn() || credentials.has()

    /**
     * Sign out and erase everything held for the account: tokens, the sign-in
     * session, and the provider's identity, cached state and event cache. A
     * bare sign-out must leave no pump data behind for the next account.
     */
    suspend fun signOut() {
        auth.signOut()
        credentials.clear()
        provider.reset()
    }

    // --- stay signed in ------------------------------------------------------

    /**
     * Store the user's Tandem sign-in so the app can sign back in on its own
     * when the 1-hour session lapses. "Stay signed in" only. The password is
     * never written to the log.
     */
    suspend fun saveCredentials(username: String, password: String) {
        credentials.save(TandemCredentials(username, password))
        auth.log.add("Stored sign-in for auto sign-in")
    }

    suspend fun hasStoredCredentials(): Boolean = credentials.has()

    /**
     * Remember what the user chose on Tandem's sign-in screens the first time
     * (country, data centre, cookie consent), as a JSON map of cookie name to
     * value. The web view starts clean each time, so without this it shows the
     * "Select your country" screen on every sign-in; restoring these skips it
     * so the automatic sign-in lands on the email step. Not secret; no password.
     */
    suspend fun saveSignInPrefs(json: String) = prefStore.save(json)

    suspend fun loadSignInPrefs(): String? = prefStore.load()

    suspend fun loadCredentials(): TandemCredentials? = credentials.load()

    /** Turn "Stay signed in" off, or wipe on sign-out: forget the stored sign-in. */
    suspend fun clearCredentials() {
        credentials.clear()
        auth.log.add("Cleared stored sign-in")
    }

    /** Forget the remembered sign-in-screen choices (for Delete all data). */
    suspend fun clearSignInPrefs() = prefStore.clear()

    suspend fun identity(): TandemIdentity? = auth.identity()

    // --- data ----------------------------------------------------------------

    /**
     * One polite refresh. Throws [AuthRequiredException] when the user must
     * sign in again and [TandemApiException] for anything Tandem refused;
     * either way the policy has already been told.
     */
    @Throws(Exception::class)
    suspend fun refresh(): PumpSummary {
        val state = if (provider.cachedState() == null) provider.connect()!! else provider.poll()
        return summarize(state)
    }

    /** Last known state without touching the network, or null before the first refresh. */
    fun cached(): PumpSummary? = provider.cachedState()?.let { summarize(it) }

    /** Whether [refresh] would be allowed right now under the polling rules. */
    fun mayRefreshNow(): Boolean = policy.mayPoll(clock())

    /** App came to the foreground. */
    fun resume() {
        provider.resume()
        if (auth.log.enabled) scope.launch { runCatching { auth.log.add("App opened. " + auth.debugStatus().replace("\n", ". ")) } }
    }

    /** Debug builds only: turns the sign-in log on. Off in store builds, where it records nothing. */
    var authLogEnabled: Boolean
        get() = auth.log.enabled
        set(value) {
            auth.log.enabled = value
        }

    /** Bumped on every sign-in change so the debug log shows which build is running. */
    val signInBuild: String get() = SIGNIN_BUILD

    /** Debug builds only: the sign-in log with the token and session as they stand. Makes no request. */
    suspend fun authLogReport(): String = "Auto sign-in build: $SIGNIN_BUILD\n" + auth.log.report(auth.debugStatus())

    /** Debug builds only: a note from the app layer into the sign-in log. */
    suspend fun authLogNote(text: String) = auth.log.add(text)

    /**
     * Debug builds only: try signing in with the stored username and password
     * directly (OAuth password grant), no web page. If it works we can drop the
     * whole web-view replay. Returns the result for the debug log.
     */
    suspend fun debugTryPasswordGrant(): String {
        val creds = credentials.load() ?: return "No stored sign-in yet; sign in once first."
        val result = auth.tryPasswordGrant(creds.username, creds.password)
        if (result.startsWith("SUCCESS")) policy.reset()
        return result
    }

    /** Debug builds only: end the Tandem session by hand to test signing back in (see [TandemAuth.debugEndSession]). */
    suspend fun debugEndSession() {
        auth.debugEndSession()
        // So the very next check actually runs instead of waiting out the force floor.
        policy.allowNextPollNow()
    }

    private fun summarize(state: kotlinx.serialization.json.JsonObject): PumpSummary {
        val device = state["device"] as? kotlinx.serialization.json.JsonObject
        val status = provider.estimate(state)
        fun str(o: kotlinx.serialization.json.JsonObject?, k: String) =
            o?.get(k)?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
        return PumpSummary(
            serialNumber = str(device, "serialNumber"),
            modelNumber = str(device, "modelNumber"),
            lastUploadIso = status.lastUploadTime?.toString(),
            lastUploadEpochSeconds = status.lastUploadTime?.epochSeconds ?: 0L,
            fetchedAtIso = str(state, "fetchedAt"),
            eventCount = str(state, "eventCount")?.toIntOrNull() ?: 0,
            policyState = policy.state.name,
            nextPollIso = policy.nextPollAt()?.toString(),
            cadenceSeconds = policy.learnedCadence?.inWholeSeconds ?: 0L,
        )
    }
}

/** Swift-friendly view of the pump state. */
data class PumpSummary(
    val serialNumber: String?,
    val modelNumber: String?,
    val lastUploadIso: String?,
    val lastUploadEpochSeconds: Long,
    val fetchedAtIso: String?,
    val eventCount: Int,
    val policyState: String,
    val nextPollIso: String?,
    val cadenceSeconds: Long,
)

private const val SIGNIN_BUILD = "A17 (banner clears on sign-in)"
