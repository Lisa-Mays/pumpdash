package com.pumpdash.core.tandem

import com.pumpdash.core.auth.TokenStore
import kotlin.time.Instant
import com.pumpdash.core.auth.platformTokenStore
import com.pumpdash.core.net.PollingPolicy
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
) {
    /**
     * @param regionId "US" or "EU".
     * @param keychainGroup iOS Keychain access group, or null.
     * @param pumpZoneId IANA zone the pump clock is set to, or null for the device zone.
     */
    constructor(regionId: String, keychainGroup: String?, userAgent: String, pumpZoneId: String?) : this(
        region = TandemRegion.byId(regionId),
        store = platformTokenStore("tandem-${TandemRegion.byId(regionId).id.lowercase()}", keychainGroup),
        http = HttpClient(),
        userAgent = userAgent,
        zone = pumpZoneId?.let { runCatching { TimeZone.of(it) }.getOrNull() } ?: TimeZone.currentSystemDefault(),
        clock = { Clock.System.now() },
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val auth: TandemAuth = TandemAuth(region, store, http, userAgent, clock)
    val client: TandemSourceClient = TandemSourceClient(auth, http, userAgent)
    val policy: PollingPolicy = PollingPolicy()
    val provider: TandemSourceProvider = TandemSourceProvider(
        client = client,
        policy = policy,
        zone = zone,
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

    suspend fun isSignedIn(): Boolean = auth.isSignedIn()

    suspend fun signOut() = auth.signOut()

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
    fun resume() = provider.resume()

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
