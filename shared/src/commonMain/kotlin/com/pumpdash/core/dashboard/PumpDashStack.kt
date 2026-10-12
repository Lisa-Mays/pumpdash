package com.pumpdash.core.dashboard

import com.pumpdash.core.auth.SecretStore
import com.pumpdash.core.auth.platformSecretStore
import com.pumpdash.core.dexcom.DexcomAuthException
import com.pumpdash.core.dexcom.DexcomShareProvider
import com.pumpdash.core.model.DashboardSnapshot
import com.pumpdash.core.model.DexcomCredentials
import com.pumpdash.core.model.DexcomRegion
import com.pumpdash.core.tandem.AuthRequiredException
import com.pumpdash.core.tandem.PumpInterpretation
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

    /** Last refresh problems, one line each, newest first. Empty when all is well. */
    var problems: List<String> = emptyList()
        private set

    var tandemNeedsSignIn: Boolean = false
        private set

    var dexcomNeedsSignIn: Boolean = false
        private set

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
            dexcomNeedsSignIn = false
        }
    }

    suspend fun clearDexcom() = lock.withLock {
        dexcomSecrets.clear()
        dexcom?.stop()
        dexcom = null
        dexcomCreds = null
        cgmCheckedAt = null
        dexcomLoaded = true
        dexcomNeedsSignIn = false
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
        val now = clock()
        fun due(last: Instant?) = last == null || (now - last).inWholeSeconds >= OPEN_FLOOR_SECONDS
        lock.withLock { ensureDexcomLoaded() }
        val forceDex = due(dexcom?.policy?.lastPolledAt)
        val forceTandem = due(tandem.policy.lastPolledAt)
        return refresh(forceDex, forceTandem)
    }

    private suspend fun refresh(forceDexcom: Boolean, forceTandem: Boolean): DisplayModel {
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
                    dexcomNeedsSignIn = false
                } catch (e: DexcomAuthException) {
                    dexcomNeedsSignIn = true
                    issues += "Dexcom: ${e.message}"
                } catch (e: Exception) {
                    issues += "Dexcom: ${e.message ?: e::class.simpleName}"
                }
            }
            if (tandem.isSignedIn() && (forceTandem || tandem.policy.mayPoll(now))) {
                try {
                    val state = if (tandem.provider.cachedState() == null) tandem.provider.connect()!! else tandem.provider.poll()
                    lastPump = tandem.provider.interpretation(state)
                    pumpCheckedAt = clock()
                    tandemNeedsSignIn = false
                } catch (e: AuthRequiredException) {
                    tandemNeedsSignIn = true
                    issues += "Tandem: ${e.message}"
                } catch (e: Exception) {
                    issues += "Tandem: ${e.message ?: e::class.simpleName}"
                }
            } else if (tandem.isSignedIn() && lastPump == null) {
                tandem.provider.cachedState()?.let { lastPump = tandem.provider.interpretation(it) }
            }
            rebuild(now)
            problems = issues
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
    fun display(windowHours: Int): DisplayModel = DisplayModelBuilder.build(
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
    )

    /** Why a feed stopped, when it is something only the user can fix. */
    private fun alertText(): String = listOfNotNull(
        if (dexcomNeedsSignIn || dexcom?.rejected == true) "Dexcom sign-in rejected" else null,
        if (tandemNeedsSignIn) "Tandem sign-in needed" else null,
    ).joinToString(" · ")

    /** Same display over a longer chart window (history is fetched live when the CGM allows). */
    suspend fun displayWindow(hours: Int): DisplayModel {
        val dex = dexcom
        if (dex != null && hours > 3) {
            runCatching { dex.historyState(hours) }
            lock.withLock { rebuild(clock()) }
        }
        return DisplayModelBuilder.build(
            snapshot, engine.lastTrend, clock(), TimeZone.currentSystemDefault(), hours, lastPump != null, alertText(),
            cgmCheckedAt = cgmCheckedAt, pumpCheckedAt = pumpCheckedAt, cgmConfigured = dexcom != null,
        )
    }

    /** Epoch seconds when the next poll of either source is due, or 0 if nothing is scheduled. */
    fun nextPollEpochSeconds(): Long {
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
 * Tandem event pull sets a longer one per request.
 */
internal fun pumpDashHttpClient(): HttpClient = HttpClient {
    install(HttpTimeout) {
        requestTimeoutMillis = 30_000
        connectTimeoutMillis = 15_000
        socketTimeoutMillis = 30_000
    }
}
