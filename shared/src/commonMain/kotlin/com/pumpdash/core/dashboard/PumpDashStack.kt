package com.pumpdash.core.dashboard

import com.pumpdash.core.demo.DemoScenario
import com.pumpdash.core.model.DashboardSnapshot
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
 * The one object a phone app holds. Owns the Tandem stack, the engine and the
 * snapshot file, and hands the UI a [DisplayModel] with everything formatted.
 * Tandem Source is the only data source: glucose comes from the CGM readings
 * the pump relays with each upload. Nothing here runs while the app is
 * closed; opening the app is what refreshes it.
 *
 * Swift-safe surface: no default arguments, no Duration, no Instant, no
 * function types except the listener, which is a plain closure.
 */
class PumpDashStack internal constructor(
    val tandem: TandemStack,
    private val snapshots: SnapshotStore,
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
     * The user says Sugarmate is linked to their Tandem Source account, so the
     * pump uploads about every 5 minutes: Tandem is polled at least every 5
     * minutes and every limit expects 5-minute uploads, whatever the app has
     * learned so far. Not persisted here: each app stores the setting and sets
     * it before the first [loadCached].
     */
    var fiveMinuteUploadsConfirmed: Boolean
        get() = tandem.policy.fastOverride
        set(value) {
            tandem.policy.fastOverride = value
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

    /** What the app has learned about how often the pump uploads (see [UploadMode]). */
    fun uploadMode(): UploadMode =
        UploadMode.classify(tandem.policy.cadenceGaps, tandem.policy.fastOverride, tandem.policy.openUploadAges)

    /**
     * What the uploads themselves show, ignoring [fiveMinuteUploadsConfirmed]:
     * "about every 5 minutes", "about once an hour" or "not known yet". Settings
     * shows it beside the switch, so the user can see whether linking worked.
     */
    fun learnedUploadText(): String =
        when (UploadMode.classify(tandem.policy.cadenceGaps, false, tandem.policy.openUploadAges)) {
            UploadMode.FiveMinute -> "about every 5 minutes"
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

    // --- setup ---------------------------------------------------------------

    /** Restore the last snapshot from disk so the UI has something before any network. */
    suspend fun loadCached(): DisplayModel {
        lock.withLock {
            if (snapshot == null) snapshots.load()?.let { snapshot = it; engine.prime(it) }
        }
        return display()
    }

    /**
     * Erase every trace of the current user from the device: stop polling,
     * sign out of Tandem (tokens, session, pump identity and event cache),
     * forget all in-memory state and glucose history, and delete the saved
     * snapshot file. Leaves the app as if freshly installed. Backs a Settings
     * "Delete all data" control and makes switching accounts safe: nothing
     * from the previous user survives.
     */
    suspend fun clearAllData() {
        stopBackground()
        lock.withLock {
            runCatching { tandem.signOut() }
            tandemSignInLost = false
            lastPump = null
            pumpCheckedAt = null
            lastProblems = emptyList()
            engine.reset()
            snapshot = null
            runCatching { snapshots.clear() }
        }
    }

    // --- refresh -------------------------------------------------------------

    /**
     * Poll Tandem if the polling rules allow it right now (always when
     * [force], for a user-initiated pull), rebuild the snapshot, persist it,
     * notify the listener, and return the display. Never throws: problems land
     * in [problems], a lost sign-in in [tandemNeedsSignIn].
     */
    suspend fun refresh(force: Boolean): DisplayModel = refreshTandem(force)

    /**
     * The user opened or returned to the app. Polls Tandem right now unless
     * it was polled within the last [OPEN_FLOOR_SECONDS], so a glance always
     * shows fresh numbers but switching apps back and forth does not turn
     * into a request storm.
     */
    suspend fun refreshOnOpen(): DisplayModel {
        if (demoMode) return demoRefresh()
        val now = clock()
        val last = tandem.policy.lastPolledAt
        return refreshTandem(last == null || (now - last).inWholeSeconds >= OPEN_FLOOR_SECONDS)
    }

    private suspend fun refreshTandem(force: Boolean): DisplayModel {
        if (demoMode) return demoRefresh()
        val now = clock()
        val issues = ArrayList<String>()
        lock.withLock {
            var pumpRead = false
            if (!tandem.isSignedIn()) {
                // Signed out: drop any pump data so it cannot outlive the account.
                lastPump = null
                tandemSignInLost = false
            } else if (force || tandem.policy.mayPoll(now)) {
                try {
                    val state = if (tandem.provider.cachedState() == null) tandem.provider.connect()!! else tandem.provider.poll()
                    lastPump = tandem.provider.interpretation(state)
                    pumpRead = true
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
            }
            if (tandem.isSignedIn() && !pumpRead) {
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
        pumpCadence = UploadMode.displayInterval(uploadMode(), tandem.policy.observedCadence),
        pumpUploadMode = uploadMode(),
        siteChangeDays = siteChangeDays,
        sensorDays = sensorDays,
    )

    /** Why the feed stopped, when it is something only the user can fix. */
    private fun alertText(): String = if (tandemSignInLost) "Tandem sign-in needed" else ""

    /** Demo Mode's dashboard over [windowHours], made from the clock alone. */
    private fun demoDisplay(windowHours: Int): DisplayModel =
        DemoScenario.display(clock(), TimeZone.currentSystemDefault(), windowHours, siteChangeDays, sensorDays)

    /** A refresh in Demo Mode: no network and no snapshot write, just the sample as of now. */
    private fun demoRefresh(): DisplayModel = demoDisplay(windowHours = 3).also { listener?.invoke(it) }

    /**
     * Same display over a longer chart window. The pump's own CGM readings
     * cover the last 24 hours, so no extra fetch is needed.
     */
    suspend fun displayWindow(hours: Int): DisplayModel = display(hours)

    /** Epoch seconds when the next Tandem poll is due, or 0 if nothing is scheduled. */
    fun nextPollEpochSeconds(): Long {
        if (demoMode || lastPump == null) return 0L
        return tandem.policy.nextPollAt()?.epochSeconds ?: 0L
    }

    /** App came to the foreground: close any open circuit breaker. */
    fun resume() {
        tandem.resume()
    }

    // --- background --------------------------------------------------------------

    /** Poll on Tandem's own schedule while the app is alive, calling [listener] after each refresh. */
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
        /** Re-polling Tandem sooner than this on app open adds nothing: no new data can exist yet. */
        const val OPEN_FLOOR_SECONDS = 45L
    }

    /**
     * A short, fixed user-facing line for a failure. Never the server's
     * response body or the request URL (which carries the pumper id): those
     * are what the API exceptions put in [Throwable.message], and they must
     * not reach a banner the user — or VoiceOver — reads.
     */
    private fun userMessage(e: Throwable): String = when (e) {
        is TandemApiException -> if (e.status in 500..599) "service unavailable" else "error ${e.status}"
        else -> "no connection"
    }

    private suspend fun rebuild(now: Instant) {
        val next = engine.build(
            cgm = null,
            pump = lastPump,
            now = now,
            cgmConfigured = false,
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
