package com.pumpdash.app

import android.app.Application
import android.content.pm.ApplicationInfo
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.pumpdash.core.dashboard.DisplayModel
import com.pumpdash.core.dashboard.PumpDashStack
import com.pumpdash.core.tandem.SignInFlow
import com.pumpdash.core.tandem.TandemCredentials
import com.pumpdash.app.ui.eraseSignInWebData
import com.pumpdash.app.ui.clearTandemSessionCookies
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Full screens over the tabs. Dashboard is the tabs themselves. */
enum class Screen { Dashboard, TandemSignIn, DexcomSignIn, Settings, Acknowledgments, HomeEditor, HowUpdatesWork }

/** The four primary destinations, as on the iPhone. */
enum class AppTab { Home, Trends, Pump, History }

data class UiState(
    val display: DisplayModel? = null,
    val refreshing: Boolean = false,
    val problems: List<String> = emptyList(),
    val tandemSignedIn: Boolean = false,
    val tandemNeedsSignIn: Boolean = false,
    val tandemEmail: String? = null,
    /** Dexcom Share is set up on this phone, the username it signs in with, and whether Dexcom refused it. */
    val dexcomConfigured: Boolean = false,
    val dexcomUsername: String? = null,
    val dexcomNeedsSignIn: Boolean = false,
    /** The Connect Dexcom step after the Tandem sign-in was finished (signed in, or Not now). */
    val dexcomStepDone: Boolean = false,
    /** Where the Dexcom sign-in returns: Settings when it was opened there. */
    val dexcomSignInFromSettings: Boolean = false,
    /** The first-run not-for-medical-use notice was agreed on this device. */
    val agreedToNotice: Boolean = false,
    /** The saved Tandem sign-in has been read once, so a signed-in user never sees the sign-in step flash. */
    val accountStateKnown: Boolean = false,
    val screen: Screen = Screen.Dashboard,
    val chartHours: Int = 3,
    val showMmol: Boolean = false,
    /** Demo Mode: every screen shows the shared module's sample data and says DEMO. */
    val demoMode: Boolean = false,
    /** Keep the Tandem sign-in for signing back in by itself; off forgets it. */
    val staySignedIn: Boolean = true,
    /** The sign-in screen is running by itself with the stored sign-in, behind a "Signing back in" cover. */
    val autoSignIn: Boolean = false,
    /** Signing back in with no screen: a WebView runs hidden behind the app with
     *  only a small "Signing back in" note. Tries again on the next open if it fails. */
    val backgroundSignIn: Boolean = false,
    /** The app cannot sign back in by itself (it tried and failed, or has no
     *  stored sign-in), so Home shows the sign-in banner. */
    val autoSignInFailed: Boolean = false,
    /** Days between site changes, and of sensor life, that the countdowns run to. */
    val siteChangeDays: Int = 3,
    val sensorDays: Int = 10,
    /** Site and Sensor show the time until the next change instead of since the last (tapped to switch). */
    val siteShowsDue: Boolean = false,
    val sensorShowsDue: Boolean = false,
    /** The tab showing under any full screen. */
    val tab: AppTab = AppTab.Home,
    /** The detail cards' order and hidden cards, and the board's arrangement, as saved ("" is the default). */
    val cardsLayout: String = "",
    val boardLayout: String = "",
    /** Home is being arranged in place: remove buttons, Add buttons and drag to reorder. */
    val editingHome: Boolean = false,
    /** Debug builds only: the rhythm of the pump events held, after each check. Null in a store build. */
    val debugEvents: String? = null,
)

class AppViewModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {
    val stack: PumpDashStack = StackHolder.get(app)
    private val prefs = Prefs(app)

    /** A debug (emulator) build: the pump event log is on. Never true in a store build. */
    private val debuggable = (app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    private val _state = MutableStateFlow(
        UiState(
            showMmol = prefs.showMmol,
            demoMode = prefs.demoMode,
            staySignedIn = prefs.staySignedIn,
            agreedToNotice = prefs.hasAgreedToNotice,
            dexcomStepDone = prefs.dexcomStepDone,
            siteChangeDays = prefs.siteChangeDays,
            sensorDays = prefs.sensorDays,
            siteShowsDue = prefs.siteShowsDue,
            sensorShowsDue = prefs.sensorShowsDue,
            cardsLayout = prefs.cardsLayout,
            boardLayout = prefs.boardLayout,
            // The tab the user was on when the system closed the app, as the iPhone restores it.
            tab = saved.get<String>(TAB_KEY)?.let { name -> AppTab.entries.firstOrNull { it.name == name } } ?: AppTab.Home,
        ),
    )
    val state: StateFlow<UiState> = _state

    private var minuteJob: Job? = null
    private var refreshJob: Job? = null

    init {
        // Before anything is shown or fetched, so a demo never flashes real data.
        stack.demoMode = prefs.demoMode
        // Sign-in log for tracing dropped Tandem sign-ins; debug builds only.
        stack.debugLogging = debuggable
        stack.siteChangeDays = prefs.siteChangeDays
        stack.sensorDays = prefs.sensorDays
        viewModelScope.launch {
            val cached = runCatching { stack.loadCached() }.getOrNull()
            _state.update { it.copy(display = cached) }
            refreshAccounts()
            stack.startBackground { model -> viewModelScope.launch { apply(model) } }
            refreshOnOpen()
        }
        startMinuteTicks()
    }

    /**
     * Redraws as each whole-minute age on screen changes, while the app is in
     * front. Stopped in the background, as the iPhone's timer is.
     */
    private fun startMinuteTicks() {
        if (minuteJob?.isActive == true) return
        minuteJob = viewModelScope.launch {
            // Caught up at once on return, then on each minute boundary.
            _state.update { it.copy(display = stack.display(it.chartHours)) }
            while (isActive) {
                delay(msUntilCheckMinuteChanges(_state.value.display))
                // Keep the window the user picked; stack.display() would snap back to 3 h.
                _state.update { it.copy(display = stack.display(it.chartHours)) }
            }
        }
    }

    /** App came to the foreground: resume background polling (idempotent) and the minute redraws. */
    fun resumeBackground() {
        stack.startBackground { model -> viewModelScope.launch { apply(model) } }
        startMinuteTicks()
    }

    /** App went to the background: stop polling so nothing runs while it is away. */
    fun pauseBackground() {
        stack.stopBackground()
        minuteJob?.cancel()
        minuteJob = null
    }

    override fun onCleared() {
        stack.stopBackground()
    }

    /**
     * Erase the Tandem sign-in and all on-device data, then return the app to
     * its first-run state, notice included.
     */
    fun deleteAllData() {
        viewModelScope.launch {
            runCatching { stack.clearAllData() }
            // Anything Tandem's sign-in page left in the WebView, too.
            eraseSignInWebData()
            prefs.clearNoticeAgreement()
            prefs.dexcomStepDone = false
            // Back to a new install's settings: no demo, uploads learned afresh.
            prefs.demoMode = false
            stack.demoMode = false
            prefs.clearStaySignedIn()
            prefs.clearRetiredSettings()
            prefs.clearConsumables()
            // Home's own arrangement too: deleting erases everything stored on the phone.
            prefs.clearLayouts()
            stack.siteChangeDays = prefs.siteChangeDays
            stack.sensorDays = prefs.sensorDays
            // Clearing stops polling; restart it so a new sign-in in this session is checked.
            resumeBackground()
            refreshAccounts()
            // Settings stays open over the first-run screens; Done reveals Welcome, as on the iPhone.
            _state.update {
                it.copy(
                    display = stack.display(it.chartHours), problems = emptyList(), agreedToNotice = false,
                    demoMode = false, dexcomStepDone = false, staySignedIn = true,
                    siteChangeDays = prefs.siteChangeDays, sensorDays = prefs.sensorDays,
                    siteShowsDue = false, sensorShowsDue = false,
                    cardsLayout = "", boardLayout = "",
                )
            }
        }
    }

    /** The user agreed to the not-for-medical-use notice. Kept with its version and date; only Delete all data forgets it. */
    fun agreeToNotice() {
        prefs.recordNoticeAgreement()
        _state.update { it.copy(agreedToNotice = true) }
    }

    fun becameActive() {
        // Each open gets one fresh try at signing back in by itself.
        autoSignInAttempted = false
        stack.resume()
        viewModelScope.launch {
            refreshAccounts()
            refreshOnOpen()
        }
    }

    /** Opening the app polls everything unless it was polled seconds ago. */
    fun refreshOnOpen() {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch { runRefresh { stack.refreshOnOpen() } }
    }

    /** Starts a refresh, or returns null when one is already running. */
    fun refresh(force: Boolean): Job? {
        if (refreshJob?.isActive == true) return null
        val job = viewModelScope.launch { runRefresh { stack.refresh(force) } }
        refreshJob = job
        return job
    }

    /** A failure is shown as a problem, never thrown, as on the iPhone. */
    private suspend fun runRefresh(fetch: suspend () -> DisplayModel) {
        _state.update { it.copy(refreshing = true) }
        try {
            apply(fetch())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(problems = listOf(e.message ?: "Refresh failed")) }
        } finally {
            _state.update { it.copy(refreshing = false) }
        }
    }

    fun changeWindow(hours: Int) {
        _state.update { it.copy(chartHours = hours) }
        viewModelScope.launch {
            val model = runCatching { stack.displayWindow(hours) }.getOrNull() ?: return@launch
            // Dropped when the window or Demo Mode changed while it was fetched.
            _state.update { if (it.chartHours == hours && model.isDemo == it.demoMode) it.copy(display = model) else it }
        }
    }

    /**
     * Milliseconds until the next whole-minute age on screen changes ("just
     * now" to "1 minute ago", "1 minute ago" to "2 minutes ago"): the pump
     * data's, which the top line shows, or the last check's. Plus a quarter
     * second so the rebuild is past the boundary. A plain minute timer started
     * at some other moment would leave "just now" up for almost two minutes.
     * New data realigns the redraws by itself. A minute when there is neither.
     */
    private fun msUntilCheckMinuteChanges(d: DisplayModel?): Long {
        val now = System.currentTimeMillis()
        // The pump data's age is the top line; the last check's is in the sync card.
        return listOf(d?.pumpDataEpochMillis ?: 0L, d?.checkedEpochMillis ?: 0L)
            .filter { it > 0L && now - it >= 0L }
            .minOfOrNull { MINUTE_MS - (now - it) % MINUTE_MS + 250L } ?: MINUTE_MS
    }

    private fun apply(model: DisplayModel) {
        _state.update {
            // A refresh that finished across a Demo Mode switch is from the other mode: drop it.
            if (model.isDemo != it.demoMode) return@update it
            // Refreshes hand back the 3-hour view; keep the window the user picked.
            it.copy(
                display = if (it.chartHours == 3) model else stack.display(it.chartHours),
                problems = stack.problems,
                tandemNeedsSignIn = stack.tandemNeedsSignIn,
                dexcomNeedsSignIn = stack.dexcomNeedsSignIn,
            )
        }
        if (stack.tandemNeedsSignIn) maybeAutoSignIn() else autoSignInAttempted = false
        if (debuggable) logPumpEvents()
    }

    /**
     * A debug (emulator) build only, never a store build: after each check,
     * the rhythm of the pump events held, shown at the bottom of Settings and
     * written to Logcat under "PumpDashEvents". Makes no request.
     */
    private fun logPumpEvents() {
        viewModelScope.launch {
            val text = runCatching { stack.debugEventSummary() }.getOrElse { "Event summary failed: ${it.message}" }
            Log.d(EVENTS_TAG, text)
            runCatching { stack.debugAuthLog() }.onSuccess { Log.d(AUTH_TAG, it) }
            _state.update { it.copy(debugEvents = text) }
        }
    }

    /** The demo account (App Review's sign-in): opens Demo Mode. False when it is not the demo account. */
    fun signInDemoAccount(username: String, password: String): Boolean {
        if (!Prefs.isDemoAccount(username, password)) return false
        setDemoMode(true)
        show(Screen.Dashboard)
        return true
    }

    private suspend fun refreshAccounts() {
        // A lapsed session with a stored sign-in still counts as signed in, so the
        // dashboard stays up while the app signs back in. Unreadable counts as
        // signed out, as on the iPhone.
        val signedIn = runCatching { stack.tandem.hasAccount() }.getOrDefault(false)
        val email = if (signedIn) runCatching { stack.tandem.identity()?.email }.getOrNull() else null
        val dexcom = runCatching { stack.hasDexcom() }.getOrDefault(false)
        val dexcomUser = if (dexcom) runCatching { stack.dexcomUsername() }.getOrNull() else null
        _state.update {
            it.copy(
                tandemSignedIn = signedIn, tandemEmail = email,
                dexcomConfigured = dexcom, dexcomUsername = dexcomUser,
                accountStateKnown = true,
            )
        }
    }

    // --- navigation ----------------------------------------------------------

    fun show(screen: Screen) = _state.update { it.copy(screen = screen) }

    fun selectTab(tab: AppTab) {
        saved[TAB_KEY] = tab.name
        _state.update { it.copy(tab = tab, editingHome = false) }
    }

    fun setEditingHome(on: Boolean) = _state.update { it.copy(editingHome = on) }

    /** Where Back goes from a full screen. */
    fun back() {
        val s = _state.value
        show(
            when (s.screen) {
                Screen.Acknowledgments, Screen.HomeEditor, Screen.HowUpdatesWork -> Screen.Settings
                Screen.DexcomSignIn -> if (s.dexcomSignInFromSettings) Screen.Settings else Screen.Dashboard
                else -> Screen.Dashboard
            },
        )
    }

    // --- Home's arrangement --------------------------------------------------

    fun setCardsLayout(stored: String) {
        prefs.cardsLayout = stored
        _state.update { it.copy(cardsLayout = stored) }
    }

    fun setBoardLayout(stored: String) {
        prefs.boardLayout = stored
        _state.update { it.copy(boardLayout = stored) }
    }

    // --- accounts ------------------------------------------------------------

    fun startTandemSignIn(offlineAccess: Boolean): SignInFlow = stack.tandem.startSignIn(offlineAccess)

    /** Pages whose cookies the sign-in WebView hands over as the Tandem session. */
    fun tandemSessionCookieUrls(): List<String> = stack.tandem.sessionCookieUrls()

    /** [sessionCookies]: Cookie header per [tandemSessionCookieUrls] entry, kept in the Keystore. */
    fun completeTandemSignIn(flow: SignInFlow, code: String, sessionCookies: Map<String, String>, typed: Map<String, String> = emptyMap()) {
        viewModelScope.launch {
            try {
                stack.tandem.completeSignIn(flow, code, sessionCookies)
                // Stay signed in: keep what was typed, so the app can sign back
                // in by itself after Tandem's hour-long session lapses.
                val user = typed["username"].orEmpty()
                val pass = typed["password"].orEmpty()
                if (prefs.staySignedIn && user.isNotEmpty() && pass.isNotEmpty()) {
                    runCatching { stack.tandem.saveCredentials(user, pass) }
                }
                autoSignInCredentials = null
                // Clear the lost-session state and allow an immediate poll, so the
                // "expired" banner clears now instead of only after the next poll.
                runCatching { stack.tandemSignInRestored() }
                // Keep autoSignInAttempted set until apply() confirms signed in,
                // so a second auto sign-in cannot fire on top of this one.
                _state.update { it.copy(problems = emptyList(), autoSignIn = false, backgroundSignIn = false, autoSignInFailed = false, tandemNeedsSignIn = false) }
                // Signed in first, so the sign-in step does not flash on the way to the dashboard.
                refreshAccounts()
                show(Screen.Dashboard)
                refresh(force = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                tandemSignInFailed("Tandem did not accept the sign-in: ${e.message}")
            }
        }
    }

    /** Sign-in failed: close it and show why where it started (the Connect step or Home), as on the iPhone. */
    fun tandemSignInFailed(message: String) {
        autoSignInCredentials = null
        _state.update { it.copy(screen = Screen.Dashboard, problems = listOf(message), autoSignIn = false, backgroundSignIn = false) }
    }

    /**
     * The silent attempt stalled or was refused: no sign-in screen pops up. Home
     * shows the sign-in banner and the next open tries again by itself.
     */
    fun backgroundSignInFailed(reason: String) {
        if (!_state.value.backgroundSignIn) return
        viewModelScope.launch { runCatching { stack.tandem.authLogNote("Silent sign-in failed, trying again next open: $reason") } }
        // autoSignIn and the stored sign-in stay set, so the banner's screen fills itself.
        _state.update { it.copy(backgroundSignIn = false, autoSignInFailed = true) }
    }

    // --- stay signed in --------------------------------------------------------

    /** One automatic attempt per open, so a failed one waits for the next open instead of looping. */
    private var autoSignInAttempted = false
    private var autoSignInCredentials: TandemCredentials? = null

    /** What the automatic sign-in types; the sign-in screen reads it once. Never logged. */
    fun autoSignInCredentials(): TandemCredentials? = autoSignInCredentials

    /** Settings' "Stay signed in". Off forgets the stored sign-in at once. */
    fun setStaySignedIn(on: Boolean) {
        if (on == _state.value.staySignedIn) return
        prefs.staySignedIn = on
        _state.update { it.copy(staySignedIn = on) }
        if (!on) viewModelScope.launch { runCatching { stack.tandem.clearCredentials() } }
    }

    /** Debug builds only: try the direct password-grant sign-in; show the result in the log. */
    fun debugTestPasswordGrant() {
        viewModelScope.launch {
            val result = runCatching { stack.tandem.debugTryPasswordGrant() }.getOrElse { "failed: ${it.message}" }
            runCatching { stack.tandem.authLogNote("Direct token test: $result") }
            refreshAccounts()
            refresh(force = true)
        }
    }

    /**
     * Debug builds only: end the Tandem session as its hour would, then check,
     * so "Signing back in" can be seen without waiting. Sends nothing to Tandem.
     */
    fun debugEndTandemSession() {
        // Drop the WebView's live session, keeping the remembered country/consent,
        // so the automatic sign-in exercises the real login path.
        clearTandemSessionCookies()
        viewModelScope.launch {
            runCatching { stack.tandem.debugEndSession() }
            refresh(force = true)
        }
    }

    /** Debug builds only: a note from the sign-in web view's auto-fill into the sign-in log. */
    fun noteSignInProgress(message: String) {
        viewModelScope.launch { runCatching { stack.tandem.authLogNote(message) } }
    }

    /** Remember the country/consent choices (cookie name to value) for the next sign-in. */
    fun saveSignInPrefs(prefs: Map<String, String>) {
        if (prefs.isEmpty()) return
        val json = org.json.JSONObject(prefs as Map<*, *>).toString()
        viewModelScope.launch { runCatching { stack.tandem.saveSignInPrefs(json) } }
    }

    /** The remembered country/consent cookies, or empty if none kept yet. */
    suspend fun loadSignInPrefsMap(): Map<String, String> {
        val json = runCatching { stack.tandem.loadSignInPrefs() }.getOrNull() ?: return emptyMap()
        return runCatching {
            val obj = org.json.JSONObject(json)
            buildMap { obj.keys().forEach { k -> put(k, obj.getString(k)) } }
        }.getOrElse { emptyMap() }
    }

    /** The sign-in screen went away (done, failed or cancelled). */
    fun tandemSignInDismissed() {
        autoSignInCredentials = null
        _state.update { it.copy(autoSignIn = false) }
    }

    /**
     * Tandem's session ended and the user kept their sign-in: sign back in by
     * itself, once per open, behind a "Signing back in" note. Not in Demo Mode,
     * not while a sign-in is already running, and not again until the next open.
     */
    private fun maybeAutoSignIn() {
        val s = _state.value
        val skip = when {
            !prefs.staySignedIn -> "stay signed in is off"
            s.demoMode -> "demo mode"
            s.screen == Screen.TandemSignIn -> "sign-in already open"
            s.backgroundSignIn -> "already signing back in"
            autoSignInAttempted -> "already tried this open"
            else -> null
        }
        if (skip != null) {
            if (!prefs.staySignedIn) _state.update { it.copy(autoSignInFailed = true) }
            viewModelScope.launch {
                runCatching { stack.tandem.authLogNote("Auto sign-in skipped: $skip") }
                // Nothing to sign back in with: go to the sign-in step.
                if (!prefs.staySignedIn) refreshAccounts()
            }
            return
        }
        autoSignInAttempted = true
        viewModelScope.launch {
            val saved = runCatching { stack.tandem.loadCredentials() }.getOrNull()
            if (saved == null) {
                runCatching { stack.tandem.authLogNote("Auto sign-in: no stored sign-in found") }
                _state.update { it.copy(autoSignInFailed = true) }
                refreshAccounts()
                return@launch
            }
            autoSignInCredentials = saved
            runCatching { stack.tandem.authLogNote("Auto sign-in: signing back in silently") }
            _state.update { it.copy(autoSignIn = true, backgroundSignIn = true, autoSignInFailed = false) }
        }
    }

    /** The Dexcom sign-in, from the Connect Dexcom step or Home ([fromSettings] false) or from Settings. */
    fun showDexcomSignIn(fromSettings: Boolean) =
        _state.update { it.copy(screen = Screen.DexcomSignIn, dexcomSignInFromSettings = fromSettings) }

    /**
     * Verify the Dexcom sign-in, keep it on this phone (Keystore) and check Dexcom at once.
     * [onResult] gets null on success, else the message for the form.
     */
    fun saveDexcom(username: String, password: String, region: String, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            try {
                stack.setDexcomCredentials(username, password, region)
                finishDexcomStep()
                refreshAccounts()
                onResult(null)
                back()
                refresh(force = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onResult(e.message ?: "Dexcom did not accept the sign-in.")
            }
        }
    }

    /** Sign out of Dexcom: glucose comes from the pump's uploads again. */
    fun removeDexcom() {
        viewModelScope.launch {
            runCatching { stack.clearDexcom() }
            refreshAccounts()
            refresh(force = true)
        }
    }

    /** The Connect Dexcom step is done: signed in, or "Not now". Settings can connect it later. */
    fun finishDexcomStep() {
        prefs.dexcomStepDone = true
        _state.update { it.copy(dexcomStepDone = true) }
    }

    fun signOutTandem() {
        eraseSignInWebData()
        _state.update { it.copy(backgroundSignIn = false) }
        viewModelScope.launch {
            runCatching { stack.tandem.signOut() }
            refreshAccounts()
            refresh(force = true)
        }
    }

    fun setShowMmol(on: Boolean) {
        prefs.showMmol = on
        _state.update { it.copy(showMmol = on) }
    }

    /**
     * Turns Demo Mode on or off and redraws at once. Real accounts and data are
     * kept as they are while it is on; turning it off fetches fresh real data.
     */
    fun setDemoMode(on: Boolean) {
        if (on == _state.value.demoMode) return
        prefs.demoMode = on
        stack.demoMode = on
        _state.update {
            it.copy(
                demoMode = on,
                display = stack.display(it.chartHours),
                problems = stack.problems,
                tandemNeedsSignIn = stack.tandemNeedsSignIn,
                dexcomNeedsSignIn = stack.dexcomNeedsSignIn,
            )
        }
        // The usual open-the-app rule: polls now, unless polled seconds ago.
        if (!on) refreshOnOpen()
    }

    // --- consumables ---------------------------------------------------------

    /** Settings' site-change interval (1 to 3 days): the Site countdown follows at once. */
    fun setSiteChangeDays(days: Int) {
        if (days == _state.value.siteChangeDays) return
        prefs.siteChangeDays = days
        stack.siteChangeDays = days
        _state.update { it.copy(siteChangeDays = days, display = stack.display(it.chartHours)) }
    }

    /** Settings' sensor life (10 or 15 days): the Sensor countdown follows at once. */
    fun setSensorDays(days: Int) {
        if (days == _state.value.sensorDays) return
        prefs.sensorDays = days
        stack.sensorDays = days
        _state.update { it.copy(sensorDays = days, display = stack.display(it.chartHours)) }
    }

    /** Site: switch between the time since the last change and the time until the next. */
    fun toggleSiteShowsDue() {
        val on = !_state.value.siteShowsDue
        prefs.siteShowsDue = on
        _state.update { it.copy(siteShowsDue = on) }
    }

    /** Sensor: switch between the time since it started and the time until it is due. */
    fun toggleSensorShowsDue() {
        val on = !_state.value.sensorShowsDue
        prefs.sensorShowsDue = on
        _state.update { it.copy(sensorShowsDue = on) }
    }

    fun setTandemRegion(region: String) {
        prefs.tandemRegion = region
    }

    fun tandemRegion(): String = prefs.tandemRegion

    /** The region the running app was started with; a change in Settings applies after a restart. */
    fun tandemRegionInUse(): String = StackHolder.regionInUse ?: prefs.tandemRegion

    fun nextPollEpochSeconds(): Long = stack.nextPollEpochSeconds()

    private companion object {
        const val TAB_KEY = "selectedTab"
        const val EVENTS_TAG = "PumpDashEvents"
        const val AUTH_TAG = "PumpDashAuth"
        const val MINUTE_MS = 60_000L
    }
}
