package com.pumpdash.app

import android.app.UiModeManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.draw.alpha
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.Modifier
import com.pumpdash.app.ui.AcknowledgmentsScreen
import com.pumpdash.app.ui.HomeEditorScreen
import com.pumpdash.app.ui.HowUpdatesWorkScreen
import com.pumpdash.app.ui.DateFormatHolder
import com.pumpdash.app.ui.Palette
import com.pumpdash.app.ui.TabsRoot
import com.pumpdash.app.ui.TandemSilentSignIn
import com.pumpdash.app.ui.SigningBackInNote
import com.pumpdash.app.ui.ConnectDexcomScreen
import com.pumpdash.app.ui.DexcomSignInScreen
import com.pumpdash.app.ui.OnboardingScreen
import com.pumpdash.app.ui.PumpDashTheme
import com.pumpdash.app.ui.SettingsScreen
import com.pumpdash.app.ui.TandemSignInScreen

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        // The launch theme only shows the wordmark while the app starts.
        setTheme(R.style.Theme_PumpDash)
        // Always dark, as on the iPhone: light status and navigation bar icons on black.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        readDisplaySettings()
        setContent {
            PumpDashTheme {
                Root(vm)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // The clock format and contrast may have changed in the phone's settings while away.
        readDisplaySettings()
    }

    /**
     * The phone's 24-hour setting and short time format, which every clock time
     * follows, and its contrast setting: raised (Android 14 and later) uses the
     * iPhone's Increase Contrast colours.
     */
    private fun readDisplaySettings() {
        DateFormatHolder.is24h = android.text.format.DateFormat.is24HourFormat(this)
        DateFormatHolder.time = android.text.format.DateFormat.getTimeFormat(this)
        Palette.highContrast = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            (getSystemService(UiModeManager::class.java)?.contrast ?: 0f) >= 0.5f
        } else {
            false
        }
    }
}

/** What sits under any full screen. */
private enum class Base { Onboarding, Blank, ConnectDexcom, Tabs }

@Composable
private fun Root(vm: AppViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> vm.becameActive()
                // Stop polling when the app leaves the foreground, and resume it
                // on return, so nothing talks to Tandem while away.
                Lifecycle.Event.ON_START -> vm.resumeBackground()
                Lifecycle.Event.ON_STOP -> vm.pauseBackground()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // First run: the notice must be agreed, then Tandem connected (or Demo Mode
    // turned on in Settings). Signing out later lands back on the sign-in step.
    val needsTandem = !state.demoMode && state.accountStateKnown && !state.tandemSignedIn
    val base = when {
        !state.agreedToNotice || needsTandem -> Base.Onboarding
        // Reading the saved sign-in: a blank page rather than a flash of the sign-in step.
        !state.demoMode && !state.accountStateKnown -> Base.Blank
        // Once, after the Tandem sign-in: the optional Connect Dexcom step.
        !state.demoMode && !state.dexcomConfigured && !state.dexcomStepDone -> Base.ConnectDexcom
        else -> Base.Tabs
    }
    val overScreen = state.screen != Screen.Dashboard

    Box(Modifier.fillMaxSize().background(Palette.page)) {
        // Silent sign-in: the WebView runs here, full size but behind the app and
        // all but invisible, so Tandem's page lays out and its script runs while
        // the user only sees the note below.
        if (state.backgroundSignIn) {
            Box(Modifier.fillMaxSize().alpha(0.02f)) { TandemSilentSignIn(vm) }
        }
        // The page under a full screen stays composed, as under the iPhone's sheets, so
        // Home keeps its scroll position and open cards while Settings or an editor is up.
        // Hidden from TalkBack while covered.
        Box(Modifier.fillMaxSize().then(if (overScreen) Modifier.clearAndSetSemantics { } else Modifier)) {
            // A short crossfade between the first-run screens and the tabs, as on the iPhone.
            Crossfade(targetState = base, animationSpec = tween(300), label = "root") { shown ->
                when (shown) {
                    Base.Onboarding -> OnboardingScreen(state, vm)
                    Base.Blank -> Box(Modifier.fillMaxSize().background(Palette.page))
                    Base.ConnectDexcom -> ConnectDexcomScreen(vm)
                    Base.Tabs -> TabsRoot(state, vm)
                }
            }
        }
        if (overScreen) {
            // Opaque and holding every touch, so nothing underneath can be reached.
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Palette.page)
                    .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } },
            ) {
                when (state.screen) {
                    Screen.TandemSignIn -> TandemSignInScreen(vm)
                    Screen.DexcomSignIn -> DexcomSignInScreen(state, vm)
                    Screen.Settings -> SettingsScreen(state, vm)
                    Screen.Acknowledgments -> AcknowledgmentsScreen(state, vm)
                    Screen.HomeEditor -> HomeEditorScreen(state, vm)
                    Screen.HowUpdatesWork -> HowUpdatesWorkScreen(state, vm)
                    Screen.Dashboard -> Unit
                }
            }
        }
        if (state.backgroundSignIn) SigningBackInNote()
    }

    // After the screens, so these take Back before anything underneath.
    if (overScreen) {
        BackHandler { vm.back() }
    } else if (base == Base.Tabs && state.tab != AppTab.Home) {
        // Back from another tab returns Home before leaving the app.
        BackHandler { vm.selectTab(AppTab.Home) }
    }
}

