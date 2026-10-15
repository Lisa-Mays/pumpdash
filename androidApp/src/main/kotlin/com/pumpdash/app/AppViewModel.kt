package com.pumpdash.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pumpdash.core.dashboard.DisplayModel
import com.pumpdash.core.dashboard.PumpDashStack
import com.pumpdash.core.tandem.SignInFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Full screens over the tabs. Dashboard is the tabs themselves. */
enum class Screen { Dashboard, TandemSignIn, Settings, AboutNumbers, TipJar, HomeLayout, DashboardCards }

/** The four primary destinations, as on the iPhone. */
enum class AppTab { Home, Trends, Pump, History }

data class UiState(
    val display: DisplayModel? = null,
    val refreshing: Boolean = false,
    val problems: List<String> = emptyList(),
    val tandemSignedIn: Boolean = false,
    val tandemNeedsSignIn: Boolean = false,
    val tandemEmail: String? = null,
    /** The first-run not-for-medical-use notice was agreed on this device. */
    val agreedToNotice: Boolean = false,
    /** The saved Tandem sign-in has been read once, so a signed-in user never sees the sign-in step flash. */
    val accountStateKnown: Boolean = false,
    val screen: Screen = Screen.Dashboard,
    val chartHours: Int = 3,
    val showMmol: Boolean = false,
    /** Demo Mode: every screen shows the shared module's sample data and says DEMO. */
    val demoMode: Boolean = false,
    /** The user says Sugarmate is linked, so uploads come about every 5 minutes. */
    val fiveMinuteUploadsConfirmed: Boolean = false,
    /** The pump uploads hourly: suggest linking Sugarmate (see considerSugarmatePrompt). */
    val showSugarmatePrompt: Boolean = false,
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
    /** Dashboard cards was opened from Home's Edit, so Back returns to Home rather than Settings. */
    val cardEditorFromHome: Boolean = false,
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val stack: PumpDashStack = StackHolder.get(app)
    private val prefs = Prefs(app)

    private val _state = MutableStateFlow(
        UiState(
            showMmol = prefs.showMmol,
            demoMode = prefs.demoMode,
            agreedToNotice = prefs.hasAgreedToNotice,
            fiveMinuteUploadsConfirmed = prefs.fiveMinuteUploadsConfirmed,
            siteChangeDays = prefs.siteChangeDays,
            sensorDays = prefs.sensorDays,
            siteShowsDue = prefs.siteShowsDue,
            sensorShowsDue = prefs.sensorShowsDue,
            cardsLayout = prefs.cardsLayout,
            boardLayout = prefs.boardLayout,
        ),
    )
    val state: StateFlow<UiState> = _state

    private var minuteJob: Job? = null
    private var refreshJob: Job? = null
    private var sugarmatePromptShownThisLaunch = false

    init {
        // Before anything is shown or fetched, so a demo never flashes real data.
        stack.demoMode = prefs.demoMode
        stack.fiveMinuteUploadsConfirmed = prefs.fiveMinuteUploadsConfirmed
        stack.siteChangeDays = prefs.siteChangeDays
        stack.sensorDays = prefs.sensorDays
        viewModelScope.launch {
            val cached = stack.loadCached()
            _state.update { it.copy(display = cached) }
            refreshAccounts()
            stack.startBackground { model -> viewModelScope.launch { apply(model) } }
            refreshOnOpen()
        }
        minuteJob = viewModelScope.launch {
            while (isActive) {
                delay(msUntilCheckMinuteChanges(_state.value.display))
                // Keep the window the user picked; stack.display() would snap back to 3 h.
                _state.update { it.copy(display = stack.display(it.chartHours)) }
            }
        }
    }

    /** App came to the foreground: resume background polling (idempotent). */
    fun resumeBackground() {
        stack.startBackground { model -> viewModelScope.launch { apply(model) } }
    }

    /** App went to the background: stop polling so nothing runs while it is away. */
    fun pauseBackground() {
        stack.stopBackground()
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
            stack.clearAllData()
            prefs.clearNoticeAgreement()
            // Back to a new install's settings: no demo, uploads learned afresh.
            prefs.demoMode = false
            stack.demoMode = false
            prefs.fiveMinuteUploadsConfirmed = false
            prefs.sugarmatePromptDismissedAt = 0L
            stack.fiveMinuteUploadsConfirmed = false
            prefs.clearConsumables()
            // Home's own arrangement too: deleting erases everything stored on the phone.
            prefs.clearLayouts()
            stack.siteChangeDays = prefs.siteChangeDays
            stack.sensorDays = prefs.sensorDays
            sugarmatePromptShownThisLaunch = false
            // Clearing stops polling; restart it so a new sign-in in this session is checked.
            resumeBackground()
            refreshAccounts()
            _state.update {
                it.copy(
                    display = stack.display(it.chartHours), problems = emptyList(), agreedToNotice = false, screen = Screen.Dashboard,
                    demoMode = false, fiveMinuteUploadsConfirmed = false, showSugarmatePrompt = false,
                    siteChangeDays = prefs.siteChangeDays, sensorDays = prefs.sensorDays,
                    siteShowsDue = false, sensorShowsDue = false,
                    cardsLayout = "", boardLayout = "", tab = AppTab.Home,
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
        stack.resume()
        viewModelScope.launch {
            refreshAccounts()
            refreshOnOpen()
        }
    }

    /** Opening the app polls everything unless it was polled seconds ago. */
    fun refreshOnOpen() {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            _state.update { it.copy(refreshing = true) }
            try {
                apply(stack.refreshOnOpen())
            } finally {
                _state.update { it.copy(refreshing = false) }
            }
        }
    }

    fun refresh(force: Boolean) {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            _state.update { it.copy(refreshing = true) }
            try {
                apply(stack.refresh(force))
            } finally {
                _state.update { it.copy(refreshing = false) }
            }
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
     * Milliseconds until the check line's whole minute next changes ("just now"
     * to "1 minute ago", "1 minute ago" to "2 minutes ago"), plus a quarter
     * second so the rebuild is past the boundary. A plain minute timer started
     * at some other moment would leave "just now" up for almost two minutes.
     * After a new check the next wait is measured from it, so the redraws
     * realign by themselves. A minute when nothing has been checked yet.
     */
    private fun msUntilCheckMinuteChanges(d: DisplayModel?): Long {
        val checked = d?.checkedEpochMillis ?: 0L
        val age = System.currentTimeMillis() - checked
        if (checked <= 0L || age < 0L) return MINUTE_MS
        return MINUTE_MS - age % MINUTE_MS + 250L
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
            )
        }
        considerSugarmatePrompt()
    }

    // --- upload rhythm -------------------------------------------------------

    /**
     * Suggests linking Sugarmate once the app has learned that the pump
     * uploads hourly: at most once a launch, a week after "Not now", never in
     * Demo Mode, never once the user says it is linked, and only on the dashboard.
     */
    private fun considerSugarmatePrompt() {
        val s = _state.value
        if (s.demoMode || s.fiveMinuteUploadsConfirmed || sugarmatePromptShownThisLaunch) return
        if (!s.agreedToNotice || !s.tandemSignedIn || s.screen != Screen.Dashboard) return
        if (s.display?.pumpUploadsHourly != true) return
        val last = prefs.sugarmatePromptDismissedAt
        if (last > 0 && System.currentTimeMillis() - last < WEEK_MS) return
        sugarmatePromptShownThisLaunch = true
        _state.update { it.copy(showSugarmatePrompt = true) }
    }

    /** The user put the suggestion away, or went to get Sugarmate: not again for a week. */
    fun sugarmatePromptDismissed() {
        prefs.sugarmatePromptDismissedAt = System.currentTimeMillis()
        _state.update { it.copy(showSugarmatePrompt = false) }
    }

    /** The user says Sugarmate is linked to Tandem Source (Settings or the suggestion): poll every 5 minutes. */
    fun setFiveMinuteUploadsConfirmed(on: Boolean) {
        _state.update { it.copy(showSugarmatePrompt = false) }
        if (on == _state.value.fiveMinuteUploadsConfirmed) return
        prefs.fiveMinuteUploadsConfirmed = on
        stack.fiveMinuteUploadsConfirmed = on
        _state.update { it.copy(fiveMinuteUploadsConfirmed = on, display = stack.display(it.chartHours)) }
        // Polls now unless polled seconds ago, so the new schedule starts at once.
        if (on && !_state.value.demoMode) refreshOnOpen()
    }

    /** The demo account (App Review's sign-in): opens Demo Mode. False when it is not the demo account. */
    fun signInDemoAccount(username: String, password: String): Boolean {
        if (!Prefs.isDemoAccount(username, password)) return false
        setDemoMode(true)
        show(Screen.Dashboard)
        return true
    }

    private suspend fun refreshAccounts() {
        val signedIn = stack.tandem.isSignedIn()
        val email = if (signedIn) stack.tandem.identity()?.email else null
        _state.update { it.copy(tandemSignedIn = signedIn, tandemEmail = email, accountStateKnown = true) }
    }

    // --- navigation ----------------------------------------------------------

    fun show(screen: Screen) = _state.update { it.copy(screen = screen) }

    fun selectTab(tab: AppTab) = _state.update { it.copy(tab = tab) }

    /** Dashboard cards, from Home's Edit (Back returns Home) or from Settings. */
    fun showCardEditor(fromHome: Boolean) = _state.update { it.copy(screen = Screen.DashboardCards, cardEditorFromHome = fromHome) }

    /** Where Back goes from a full screen. */
    fun back() {
        val s = _state.value
        show(
            when (s.screen) {
                Screen.AboutNumbers, Screen.TipJar, Screen.HomeLayout -> Screen.Settings
                Screen.DashboardCards -> if (s.cardEditorFromHome) Screen.Dashboard else Screen.Settings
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
    fun completeTandemSignIn(flow: SignInFlow, code: String, sessionCookies: Map<String, String>, onError: (String) -> Unit) {
        viewModelScope.launch {
            try {
                stack.tandem.completeSignIn(flow, code, sessionCookies)
                _state.update { it.copy(problems = emptyList()) }
                // Signed in first, so the sign-in step does not flash on the way to the dashboard.
                refreshAccounts()
                show(Screen.Dashboard)
                refresh(force = true)
            } catch (e: Exception) {
                onError("Tandem did not accept the sign-in: ${e.message}")
            }
        }
    }

    fun signOutTandem() {
        viewModelScope.launch {
            stack.tandem.signOut()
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

    fun nextPollEpochSeconds(): Long = stack.nextPollEpochSeconds()

    private companion object {
        const val WEEK_MS = 7L * 24 * 60 * 60 * 1000
        const val MINUTE_MS = 60_000L
    }
}
