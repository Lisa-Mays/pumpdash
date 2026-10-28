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
 * The one object a phone app holds. Owns the Tandem stack, the Dexcom Share
 * provider (when the user signed in to it), the engine and the snapshot file,
 * and hands the UI a [DisplayModel] with everything formatted. Glucose comes
 * from Dexcom Share when it is set up and current (a reading within about a
 * minute of the sensor taking it), else from the CGM readings the pump relays
 * with each upload to Tandem Source (several minutes later). Nothing here runs
 * while the app is closed; opening the app is what refreshes it.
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

    private var snapshot: DashboardSnapshot? = null
    private var lastPump: PumpInterpretation? = null
    private var backgroundJob: Job? = null
    private var listener: ((DisplayModel) -> Unit)? = null

    /**
     * When Tandem last answered a check. Recorded for display only and kept in
     * memory: polling, storage and the snapshot are untouched. The snapshot's
     * own time moves on every refresh, answered or not, so it cannot say when
     * data was last actually checked.
     */
    private var pumpCheckedAt: Instant? = null

    /** When Dexcom Share last answered a check; display only, kept in memory. */
    private var cgmCheckedAt: Instant? = null

    /** The Dexcom Share feed, when the user signed in to it. Loaded from the secure store once. */
    private var dexcom: DexcomShareProvider? = null
    private var dexcomCreds: DexcomCredentials? = null
    private var dexcomLoaded = false
    private var dexcomSignInLost = false

    /**
     * Demo Mode: the app shows [DemoScenario]'s sample dashboard instead of
     * the user's. While it is on, nothing talks to Tandem (refreshes, the
     * background loop and chart-window changes all answer from the sample),
     * nothing is written to the snapshot file, and the real account, history
     * and snapshot are kept exactly as they were, so turning it off brings the
     * real dashboard straight back. Every [DisplayModel] made while it is on has
     * [DisplayModel.isDemo] set. Not persisted here: each app stores the
     * setting and sets it before the first [loadCached].
     */
    @Volatile
    var demoMode: Boolean = false

    /**
     * Sugarmate is taken to be linked to the Tandem Source account, so the pump
     * uploads about every 5 minutes: Tandem is polled at least every 5 minutes
     * and every limit expects 5-minute uploads, whatever the app has learned so
     * far. On from the start (see init); the apps have no setting for it. Off
     * only in tests of the learned upload rhythm.
     */
    var fiveMinuteUploadsConfirmed: Boolean
        get() = tandem.policy.fastOverride
        set(value) {
            tandem.policy.fastOverride = value
        }

    init {
        // Setup tells every user to link Sugarmate, so PumpDash checks on the 5-minute schedule from the start.
        tandem.policy.fastOverride = true
    }

    /**
     * Days between infusion site changes, 1 to 3, that the site countdown
     * ([DisplayModel.siteDueText]) runs to. Not persisted here: each app stores
     * the setting and sets it before the first [loadCached].
     */
    @Volatile
    var siteChangeDays: Int = DisplayModelBuilder.DEFAULT_SITE_CHANGE_DAYS
        set(value) {
            field = value.coerceIn(1, 3)
        }

    /**
     * Days of sensor life that the sensor countdown ([DisplayModel.sensorDueText])
     * runs to. Not persisted here: each app stores the setting and sets it
     * before the first [loadCached].
     */
    @Volatile
    var sensorDays: Int = DisplayModelBuilder.DEFAULT_SENSOR_DAYS
        set(value) {
            field = value.coerceIn(1, 30)
        }

    /**
     * Debug builds only: the Tandem Source upload log and the rhythm of the pump events held (see
     * [com.pumpdash.core.tandem.TandemSourceProvider.debugEventSummary]). No request is made.
     */
    suspend fun debugEventSummary(): String =
        if (demoMode) "Demo Mode: sample data, no pump events." else tandem.authLogReport() + "\n\n" + tandem.provider.debugEventSummary()

    /** Debug builds only: the Tandem sign-in log on its own (see [TandemStack.authLogReport]). */
    suspend fun debugAuthLog(): String = tandem.authLogReport()

    /** Debug builds only: record what happens to the Tandem sign-in. Never set in a store build. */
    var debugLogging: Boolean
        get() = tandem.authLogEnabled
        set(value) {
            tandem.authLogEnabled = value
        }

    /** What the app has learned about how often the pump uploads (see [UploadMode]). */
    fun uploadMode(): UploadMode =
        UploadMode.classify(tandem.policy.cadenceGaps, tandem.policy.fastOverride, tandem.policy.openUploadAges)

    /**
     * What the uploads themselves show, ignoring [fiveMinuteUploadsConfirmed]:
     * "around every 5 minutes", "about once an hour" or "not known yet".
     * Settings shows it under Updates, so the user can see whether linking worked.
     */
    fun learnedUploadText(): String =
        when (UploadMode.classify(tandem.policy.cadenceGaps, false, tandem.policy.openUploadAges)) {
            UploadMode.FiveMinute -> "around every 5 minutes"
            UploadMode.Hourly -> "about once an hour"
            UploadMode.Learning -> "not known yet"
        }

    private var lastProblems: List<String> = emptyList()
    private var tandemSignInLost = false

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
        get() = (dexcomSignInLost || dexcom?.rejected == true) && !demoMode

    // --- setup ---------------------------------------------------------------

    /** Restore the last snapshot from disk so the UI has something before any network. */
    suspend fun loadCached(): DisplayModel {
        lock.withLock {
            if (snapshot == null) snapshots.load()?.let { snapshot = it; engine.prime(it) }
            ensureDexcomLoaded()
        }
        return display()
    }

    // --- Dexcom Share ----------------------------------------------------------

    /** A Dexcom Share sign-in is saved on this phone. */
    suspend fun hasDexcom(): Boolean = lock.withLock { ensureDexcomLoaded(); dexcom != null }

    /** The saved Dexcom username, or null. Never the password. */
    suspend fun dexcomUsername(): String? = lock.withLock { ensureDexcomLoaded(); dexcomCreds?.username }

    /**
     * Verify the sign-in with Dexcom, then keep it in the phone's secure store
     * (Keychain or Keystore), from where it is only ever sent to Dexcom. Throws
     * [DexcomAuthException] when Dexcom refuses it, and then nothing is kept.
     * [regionId] is "US", "OUS" or "JP".
     */
    @Throws(Exception::class)
    suspend fun setDexcomCredentials(username: String, password: String, regionId: String) {
        val region = DexcomRegion.entries.firstOrNull { it.name.equals(regionId, ignoreCase = true) } ?: DexcomRegion.US
        val creds = DexcomCredentials(username.trim(), password, region)
        val provider = DexcomShareProvider(creds, http, userAgent = userAgent, clock = clock, scope = scope)
        provider.connect()
        lock.withLock {
            dexcomSecrets.save(DexcomCredentials.encode(creds))
            dexcom?.stop()
            dexcomCreds = creds
            dexcom = provider
            dexcomLoaded = true
            dexcomSignInLost = false
        }
    }

    /** Sign out of Dexcom Share: forget the saved sign-in; glucose comes from the pump again. */
    suspend fun clearDexcom() = lock.withLock {
        runCatching { dexcomSecrets.clear() }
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
     * remove the Dexcom sign-in, forget all in-memory state and glucose history, and delete the saved
     * snapshot file. Leaves the app as if freshly installed. Backs a Settings
     * "Delete all data" control and makes switching accounts safe: nothing
     * from the previous user survives.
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
            cgmCheckedAt = null
            tandemSignInLost = false
            lastPump = null
            pumpCheckedAt = null
            lastProblems = emptyList()
            engine.reset()
            snapshot = null
            runCatching { snapshots.clear() }
        }
    }

    /**
     * A Tandem sign-in just succeeded (the user, or the silent auto sign-in):
     * clear the lost-session state and let the next refresh poll at once, so the
     * "sign-in expired" banner clears immediately instead of only after the next
     * scheduled poll. One poll follows, which is expected on sign-in.
     */
    suspend fun tandemSignInRestored() = lock.withLock {
        tandemSignInLost = false
        tandem.policy.reset()
        tandem.policy.allowNextPollNow()
    }

    // --- refresh -------------------------------------------------------------

    /**
     * Poll whichever sources the polling rules allow right now (both when
     * [force], right after signing in or out), rebuild the snapshot, persist it,
     * notify the listener, and return the display. Never throws: problems land
     * in [problems], a lost sign-in in [tandemNeedsSignIn] or [dexcomNeedsSignIn].
     */
    suspend fun refresh(force: Boolean): DisplayModel = refresh(if (force) Trigger.Forced else Trigger.Scheduled)

    /**
     * The user opened or returned to the app. Polls each source right now
     * unless it was polled within the last [OPEN_FLOOR_SECONDS], so a glance always
     * shows fresh numbers but switching apps back and forth does not turn
     * into a request storm.
     */
    suspend fun refreshOnOpen(): DisplayModel = refresh(Trigger.Opened)

    /** Why a refresh runs: the background schedule, the app opening, or a sign-in change. */
    private enum class Trigger { Scheduled, Opened, Forced }

    private suspend fun refresh(trigger: Trigger): DisplayModel {
        if (demoMode) return demoRefresh()
        val issues = ArrayList<String>()
        lock.withLock {
            // Decided under the lock, so the background loop and an app-open
            // refresh starting together never both reach Tandem.
            val now = clock()
            ensureDexcomLoaded()
            val dex = dexcom
            fun due(last: Instant?) = last == null || (now - last).inWholeSeconds >= OPEN_FLOOR_SECONDS
            val forceDexcom = trigger == Trigger.Forced || (trigger == Trigger.Opened && due(dex?.policy?.lastPolledAt))
            val forceTandem = trigger == Trigger.Forced || (trigger == Trigger.Opened && due(tandem.policy.lastPolledAt))
            // A forced poll never resends a password Dexcom has refused: that
            // waits for the rejected-password schedule or a new sign-in.
            if (dex != null && ((forceDexcom && dex.policy.mayForcePoll(now)) || dex.policy.mayPoll(now))) {
                try {
                    dex.poll()
                    cgmCheckedAt = clock()
                    dexcomSignInLost = false
                } catch (e: DexcomAuthException) {
                    // These messages are fixed constants, safe to show as they are.
                    dexcomSignInLost = true
                    issues += "Dexcom: ${e.message}"
                } catch (e: Exception) {
                    issues += "Dexcom: ${userMessage(e)}"
                }
            }
            var pumpRead = false
            if (!tandem.isSignedIn()) {
                // No token but a stored sign-in: Tandem's session lapsed and the app
                // signs back in. Sign out forgets the stored sign-in, so this is never
                // a user sign-out. Kept on every refresh, so a second refresh right
                // after the failed renewal cannot clear it before the app sees it.
                tandemSignInLost = tandem.hasStoredCredentials()
                // Signed out: drop any pump data so it cannot outlive the account.
                if (!tandemSignInLost) lastPump = null
            } else if ((forceTandem && tandem.policy.mayForcePoll(now)) || tandem.policy.mayPoll(now)) {
                try {
                    val state = if (tandem.provider.cachedState() == null) tandem.provider.connect()!! else tandem.provider.poll()
                    lastPump = tandem.provider.interpretation(state)
                    pumpRead = true
                    pumpCheckedAt = clock()
                    tandemSignInLost = false
                } catch (e: AuthRequiredException) {
                    // No problem line: the app signs back in by itself, and Home's
                    // sign-in banner covers the case where it cannot.
                    tandemSignInLost = true
                    tandem.authLogNote("Home shows sign in needed: ${e.message}")
                } catch (e: TandemApiException) {
                    // A 401/403 that survived the client's one forced renewal
                    // means the session is gone, not a transient error: prompt
                    // for sign-in instead of polling on silently.
                    if (e.status == 401 || e.status == 403) {
                        tandemSignInLost = true
                        tandem.authLogNote("Home shows sign in needed: HTTP ${e.status} after renewing, tokens kept")
                    } else {
                        issues += "Tandem: ${userMessage(e)}"
                    }
                } catch (e: Exception) {
                    issues += "Tandem: ${userMessage(e)}"
                }
            }
            if ((tandem.isSignedIn() || tandemSignInLost) && !pumpRead) {
                // Not polled, or the poll failed: re-read the last state against the
                // clock, so a report that passes 10 minutes old turns into labelled
                // estimates without waiting for Tandem to answer.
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
        pumpCheckedAt = pumpCheckedAt,
        cgmCheckedAt = cgmCheckedAt,
        cgmConfigured = dexcom != null,
        pumpCadence = UploadMode.displayInterval(uploadMode(), tandem.policy.observedCadence),
        pumpUploadMode = uploadMode(),
        siteChangeDays = siteChangeDays,
        sensorDays = sensorDays,
    )

    /** Why a feed stopped, when it is something only the user can fix. */
    private fun alertText(): String = listOfNotNull(
        if (dexcomSignInLost || dexcom?.rejected == true) "Dexcom sign-in rejected" else null,
        if (tandemSignInLost) "Tandem sign-in needed" else null,
    ).joinToString(" · ")

    /** Demo Mode's dashboard over [windowHours], made from the clock alone. */
    private fun demoDisplay(windowHours: Int): DisplayModel =
        DemoScenario.display(clock(), TimeZone.currentSystemDefault(), windowHours, siteChangeDays, sensorDays)

    /** A refresh in Demo Mode: no network and no snapshot write, just the sample as of now. */
    private fun demoRefresh(): DisplayModel = demoDisplay(windowHours = 3).also { listener?.invoke(it) }

    /**
     * Same display over a longer chart window. With Dexcom set up, its history
     * for the window is fetched first; otherwise the pump's own CGM readings
     * already cover the last 24 hours.
     */
    suspend fun displayWindow(hours: Int): DisplayModel {
        if (demoMode) return demoDisplay(hours)
        val dex = dexcom
        if (dex != null && hours > 3) {
            runCatching { dex.historyState(hours) }
            lock.withLock { rebuild(clock()) }
        }
        return display(hours)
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

    /** Poll on each source's own schedule while the app is alive, calling [listener] after each refresh. */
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

    companion object {
        /**
         * Opening the app within this long of the last check shows what is
         * held instead of checking again: uploads come about every 5 minutes,
         * so a sooner check rarely finds anything new.
         */
        const val OPEN_FLOOR_SECONDS = 120L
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

    /** Reads the saved Dexcom sign-in once; the provider is made only when one exists. */
    private suspend fun ensureDexcomLoaded() {
        if (dexcomLoaded) return
        dexcomLoaded = true
        val creds = runCatching { dexcomSecrets.load() }.getOrNull()?.let { DexcomCredentials.decode(it) } ?: return
        dexcomCreds = creds
        dexcom = DexcomShareProvider(creds, http, userAgent = userAgent, clock = clock, scope = scope)
    }

    private suspend fun rebuild(now: Instant) {
        val next = engine.build(
            cgm = dexcom?.state?.value,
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
 * The HTTP client the Tandem stack uses. Every request has a timeout, so a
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
