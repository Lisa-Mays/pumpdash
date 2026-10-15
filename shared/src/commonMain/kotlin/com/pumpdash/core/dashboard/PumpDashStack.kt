package com.pumpdash.core.dashboard

import com.pumpdash.core.auth.SecretStore
import com.pumpdash.core.auth.platformSecretStore
import com.pumpdash.core.demo.DemoScenario
import com.pumpdash.core.dexcom.DexcomApiException
import com.pumpdash.core.dexcom.DexcomAuthException
import com.pumpdash.core.dexcom.DexcomShareProvider
import com.pumpdash.core.model.DashboardSnapshot
import com.pumpdash.core.model.DexcomCredentials
import com.pumpdash.core.model.DexcomRegion
import com.pumpdash.core.net.platformHttpClient
import com.pumpdash.core.tandem.AuthRequiredException
import com.pumpdash.core.tandem.PumpInterpretation
import com.pumpdash.core.tandem.TandemApiException
import com.pumpdash.core.tandem.TandemStack
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlinx.datetime.TimeZone
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The one object a phone app holds. Owns the Tandem stack, the Dexcom
 * provider (when credentials exist), the engine and the snapshot file, and
 * hands the UI a [DisplayModel] with everything formatted. Nothing here
 * runs while the app is closed; opening the app is what refreshes it.
 *
 * Swift-safe surface: no default arguments, no Duration, no Instant, no
 * function types except the listener, which is a plain closure.
 */
class PumpDashStack internal constructor(
    val tandem: TandemStack,
    private val snapshots: SnapshotStore,
    private val dexcomSecrets: SecretStore,
    private val http: HttpClient,
    private val userAgent: String,
    private val clock: () -> Instant,
) {
    /**
     * @param regionId Tandem region, "US" or "EU".
     * @param keychainGroup iOS Keychain access group; null on other platforms.
     * @param appGroup optional iOS App Group for the snapshot file; null keeps it private.
     * @param pumpZoneId IANA zone of the pump clock, or null for the device zone.
     */
    constructor(
        regionId: String,
        keychainGroup: String?,
        appGroup: String?,
        userAgent: String,
        pumpZoneId: String?,
    ) : this(
        tandem = TandemStack(regionId, keychainGroup, userAgent, pumpZoneId),
        snapshots = platformSnapshotStore(appGroup),
        dexcomSecrets = platformSecretStore("dexcom", keychainGroup),
        http = pumpDashHttpClient(),
        userAgent = userAgent,
        clock = { Clock.System.now() },
    )

    val engine = DashboardEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()

    private var dexcom: DexcomShareProvider? = null
    private var dexcomLoaded = false
    private var snapshot: DashboardSnapshot? = null
    private var lastPump: PumpInterpretation? = null
    private var backgroundJob: Job? = null
    private var listener: ((DisplayModel) -> Unit)? = null

    /**
     * When each source last answered a check. Recorded for display only and
     * kept in memory: polling, storage and the snapshot are untouched. The
     * snapshot's own time moves on every refresh, answered or not, so it
     * cannot say when data was last actually checked.
     */
    private var cgmCheckedAt: Instant? = null
    private var pumpCheckedAt: Instant? = null

    /**
     * Demo Mode: the app shows [DemoScenario]'s sample dashboard instead of
     * the user's. While it is on, nothing talks to Tandem or Dexcom (refreshes,
     * the background loop and chart-window changes all answer from the sample),
     * nothing is written to the snapshot file, and the real accounts, history
     * and snapshot are kept exactly as they were, so turning it off brings the
     * real dashboard straight back. Every [DisplayModel] made while it is on has
     * [DisplayModel.isDemo] set. Not persisted here: each app stores the
     * setting and sets it before the first [loadCached].
     */
    @Volatile
    var demoMode: Boolean = false

    private var lastProblems: List<String> = emptyList()
    private var tandemSignInLost = false
    private var dexcomSignInLost = false

    /**
     * Last refresh problems, one line each, newest first. Empty when all is
     * well, and in Demo Mode, where no real check runs.
     */
    val problems: List<String>
        get() = if (demoMode) emptyList() else lastProblems

    /** Tandem ended the session; false in Demo Mode, which shows no account state. */
    val tandemNeedsSignIn: Boolean
        get() = tandemSignInLost && !demoMode

    /** Dexcom refused the saved password; false in Demo Mode. */
    val dexcomNeedsSignIn: Boolean
        get() = dexcomSignInLost && !demoMode

    // --- setup ---------------------------------------------------------------

    /** Restore the last snapshot from disk so the UI has something before any network. */
    suspend fun loadCached(): DisplayModel {
        lock.withLock {
            if (snapshot == null) snapshots.load()?.let { snapshot = it; engine.prime(it) }
            ensureDexcomLoaded()
        }
        return display()
    }

    suspend fun hasDexcom(): Boolean = lock.withLock { ensureDexcomLoaded(); dexcom != null }

    suspend fun dexcomUsername(): String? = lock.withLock { ensureDexcomLoaded(); dexcomCreds?.username }

    /**
     * Verify the credentials against Dexcom, then store them. Throws
     * [DexcomAuthException] when Dexcom refuses them, in which case nothing is stored.
     */
    @Throws(Exception::class)
    suspend fun setDexcomCredentials(username: String, password: String, regionId: String) {
        val region = DexcomRegion.entries.firstOrNull { it.name.equals(regionId, ignoreCase = true) } ?: DexcomRegion.US
        val creds = DexcomCredentials(username.trim(), password, region)
        val provider = DexcomShareProvider(creds, http, userAgent = userAgent, clock = clock, scope = scope)
        provider.connect()
        lock.withLock {
            dexcomSecrets.save(DexcomCredentials.encode(creds))
            dexcomCreds = creds
            dexcom = provider
            dexcomLoaded = true
            dexcomSignInLost = false
        }
    }

    suspend fun clearDexcom() = lock.withLock {
        dexcomSecrets.clear()
        dexcom?.stop()
        dexcom = null
        dexcomCreds = null
        cgmCheckedAt = null
        dexcomLoaded = true
        dexcomSignInLost = false
        // Rebuild so the removed feed's readings stop being the current value.
        rebuild(clock())
    }

    /**
     * Erase every trace of the current user from the device: stop polling,
     * sign out of Tandem (tokens, session, pump identity and event cache),
     * remove the Dexcom credentials, forget all in-memory state and glucose
     * history, and delete the saved snapshot file. Leaves the app as if
     * freshly installed. Backs a Settings "Delete all data" control and makes
     * switching accounts safe: nothing from the previous user survives.
     */
    suspend fun clearAllData() {
        stopBackground()
        lock.withLock {
            runCatching { tandem.signOut() }
            runCatching { dexcomSecrets.clear() }
            dexcom?.stop()
            dexcom = null
            dexcomCreds = null
            dexcomLoaded = true
            dexcomSignInLost = false
            tandemSignInLost = false
            lastPump = null
            cgmCheckedAt = null
            pumpCheckedAt = null
            lastProblems = emptyList()
            engine.reset()
            snapshot = null
            runCatching { snapshots.clear() }
        }
    }

    // --- refresh -------------------------------------------------------------

    /**
     * Poll whichever sources the polling rules allow right now (all of them
     * when [force], for a user-initiated pull), rebuild the snapshot, persist
     * it, notify the listener, and return the display. Never throws: problems
     * land in [problems], sign-in needs in the two flags.
     */
    suspend fun refresh(force: Boolean): DisplayModel = refresh(force, force)

    /**
     * The user opened or returned to the app. Polls every source right now
     * unless it was polled within the last [OPEN_FLOOR_SECONDS], so a glance
     * always shows fresh numbers but switching apps back and forth does not
     * turn into a request storm.
     */
    suspend fun refreshOnOpen(): DisplayModel {
        if (demoMode) return demoRefresh()
        val now = clock()
        fun due(last: Instant?) = last == null || (now - last).inWholeSeconds >= OPEN_FLOOR_SECONDS
        lock.withLock { ensureDexcomLoaded() }
        val forceDex = due(dexcom?.policy?.lastPolledAt)
        val forceTandem = due(tandem.policy.lastPolledAt)
        return refresh(forceDex, forceTandem)
    }

    private suspend fun refresh(forceDexcom: Boolean, forceTandem: Boolean): DisplayModel {
        if (demoMode) return demoRefresh()
        val now = clock()
        val issues = ArrayList<String>()
        lock.withLock {
            ensureDexcomLoaded()
            val dex = dexcom
            // A forced poll never resends a password Dexcom has refused: that
            // waits for the rejected-password schedule or a new sign-in.
            if (dex != null && ((forceDexcom && dex.policy.mayForcePoll(now)) || dex.policy.mayPoll(now))) {
                try {
                    dex.poll()
                    cgmCheckedAt = clock()
                    dexcomSignInLost = false
                } catch (e: DexcomAuthException) {
                    // These messages are fixed constants, safe to show as-is.
                    dexcomSignInLost = true
                    issues += "Dexcom: ${e.message}"
                } catch (e: Exception) {
                    issues += "Dexcom: ${userMessage(e)}"
                }
            }
            if (!tandem.isSignedIn()) {
                // Signed out: drop any pump data so it cannot outlive the account.
                lastPump = null
                tandemSignInLost = false
            } else if (forceTandem || tandem.policy.mayPoll(now)) {
                try {
                    val state = if (tandem.provider.cachedState() == null) tandem.provider.connect()!! else tandem.provider.poll()
                    lastPump = tandem.provider.interpretation(state)
                    pumpCheckedAt = clock()
                    tandemSignInLost = false
                } catch (e: AuthRequiredException) {
                    tandemSignInLost = true
                    issues += "Tandem: sign in needed"
                } catch (e: TandemApiException) {
                    // A 401/403 that survived the client's one forced renewal
                    // means the session is gone, not a transient error: prompt
                    // for sign-in instead of polling on silently.
                    if (e.status == 401 || e.status == 403) {
                        tandemSignInLost = true
                        issues += "Tandem: sign in needed"
                    } else {
                        issues += "Tandem: ${userMessage(e)}"
                    }
                } catch (e: Exception) {
                    issues += "Tandem: ${userMessage(e)}"
                }
            } else if (lastPump == null) {
                tandem.provider.cachedState()?.let { lastPump = tandem.provider.interpretation(it) }
            }
            rebuild(now)
            lastProblems = issues
        }
        return display().also { listener?.invoke(it) }
    }

    /** Current display without any network; re-formats "x minutes ago" against the clock. */
    fun display(): DisplayModel = display(windowHours = 3)

    /**
     * [display] over the chart window the user picked. No network: only the
     * history already held is drawn, so the minute tick and background
     * refreshes can keep the chosen window instead of snapping back to 3 hours.
     * Swift sees it as `display(windowHours:)`.
     */
    fun display(windowHours: Int): DisplayModel = if (demoMode) demoDisplay(windowHours) else DisplayModelBuilder.build(
        snapshot = snapshot,
        trend = engine.lastTrend,
        now = clock(),
        zone = TimeZone.currentSystemDefault(),
        windowHours = windowHours,
        pumpConfigured = lastPump != null || snapshot?.pump?.lastUploadTime != null,
        alert = alertText(),
        cgmCheckedAt = cgmCheckedAt,
        pumpCheckedAt = pumpCheckedAt,
        cgmConfigured = dexcom != null,
        pumpCadence = tandem.policy.learnedCadence,
    )

    /** Why a feed stopped, when it is something only the user can fix. */
    private fun alertText(): String = listOfNotNull(
        if (dexcomSignInLost || dexcom?.rejected == true) "Dexcom sign-in rejected" else null,
        if (tandemSignInLost) "Tandem sign-in needed" else null,
    ).joinToString(" · ")

    /** Demo Mode's dashboard over [windowHours], made from the clock alone. */
    private fun demoDisplay(windowHours: Int): DisplayModel =
        DemoScenario.display(clock(), TimeZone.currentSystemDefault(), windowHours)

    /** A refresh in Demo Mode: no network and no snapshot write, just the sample as of now. */
    private fun demoRefresh(): DisplayModel = demoDisplay(windowHours = 3).also { listener?.invoke(it) }

    /** Same display over a longer chart window (history is fetched live when the CGM allows). */
    suspend fun displayWindow(hours: Int): DisplayModel {
        if (demoMode) return demoDisplay(hours)
        val dex = dexcom
        if (dex != null && hours > 3) {
            runCatching { dex.historyState(hours) }
            lock.withLock { rebuild(clock()) }
        }
        // Turned on while the history fetch was in flight: never hand back real data.
        if (demoMode) return demoDisplay(hours)
        return DisplayModelBuilder.build(
            snapshot, engine.lastTrend, clock(), TimeZone.currentSystemDefault(), hours, lastPump != null, alertText(),
            cgmCheckedAt = cgmCheckedAt, pumpCheckedAt = pumpCheckedAt, cgmConfigured = dexcom != null,
            pumpCadence = tandem.policy.learnedCadence,
        )
    }

    /** Epoch seconds when the next poll of either source is due, or 0 if nothing is scheduled. */
    fun nextPollEpochSeconds(): Long {
        if (demoMode) return 0L
        val candidates = listOfNotNull(dexcom?.policy?.nextPollAt(), if (lastPump != null) tandem.policy.nextPollAt() else null)
        return candidates.minOrNull()?.epochSeconds ?: 0L
    }

    /** App came to the foreground: close any open circuit breakers. */
    fun resume() {
        tandem.resume()
        dexcom?.resume()
    }

    // --- background --------------------------------------------------------------

    /** Poll on the providers' own schedules while the app is alive, calling [listener] after each refresh. */
    fun startBackground(listener: (DisplayModel) -> Unit) {
        this.listener = listener
        if (backgroundJob?.isActive == true) return
        backgroundJob = scope.launch {
            while (isActive) {
                refresh(force = false)
                val next = nextPollEpochSeconds()
                val wait = if (next == 0L) 5.minutes else (Instant.fromEpochSeconds(next) - clock()).coerceIn(5.seconds, 5.minutes)
                delay(wait)
            }
        }
    }

    fun stopBackground() {
        backgroundJob?.cancel()
        backgroundJob = null
        listener = null
    }

    // --- internals ---------------------------------------------------------------

    private var dexcomCreds: DexcomCredentials? = null

    companion object {
        /** Re-polling a source sooner than this on app open adds nothing: no new data can exist yet. */
        const val OPEN_FLOOR_SECONDS = 45L
    }

    private suspend fun ensureDexcomLoaded() {
        if (dexcomLoaded) return
        dexcomLoaded = true
        val creds = dexcomSecrets.load()?.let { DexcomCredentials.decode(it) } ?: return
        dexcomCreds = creds
        dexcom = DexcomShareProvider(creds, http, userAgent = userAgent, clock = clock, scope = scope)
    }

    /**
     * A short, fixed user-facing line for a failure. Never the server's
     * response body or the request URL (which carries the pumper id): those
     * are what the API exceptions put in [Throwable.message], and they must
     * not reach a banner the user — or VoiceOver — reads.
     */
    private fun userMessage(e: Throwable): String = when (e) {
        is TandemApiException -> if (e.status in 500..599) "service unavailable" else "error ${e.status}"
        is DexcomApiException -> if (e.status in 500..599) "service unavailable" else "error ${e.status}"
        else -> "no connection"
    }

    private suspend fun rebuild(now: Instant) {
        val cgmState = dexcom?.state?.value
        val next = engine.build(
            cgm = cgmState,
            pump = lastPump,
            now = now,
            cgmConfigured = dexcom != null,
            pumpConfigured = lastPump != null,
        )
        snapshot = next
        runCatching { snapshots.save(next) }
    }
}

/**
 * The HTTP client every provider shares. Every request has a timeout, so a
 * socket left hanging after the phone sleeps cannot stall a refresh; the
 * Tandem event pull sets a longer one per request. The platform keeps no
 * copy of any response on disk ([platformHttpClient]).
 */
internal fun pumpDashHttpClient(): HttpClient = platformHttpClient {
    install(HttpTimeout) {
        requestTimeoutMillis = 30_000
        connectTimeoutMillis = 15_000
        socketTimeoutMillis = 30_000
    }
}
