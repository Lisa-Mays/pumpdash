package com.pumpdash.app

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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import com.pumpdash.app.ui.AboutNumbersScreen
import com.pumpdash.app.ui.BoardEditorScreen
import com.pumpdash.app.ui.CardEditorScreen
import com.pumpdash.app.ui.DateFormatHolder
import com.pumpdash.app.ui.Palette
import com.pumpdash.app.ui.TabsRoot
import com.pumpdash.app.ui.OnboardingScreen
import com.pumpdash.app.ui.PumpDashTheme
import com.pumpdash.app.ui.SettingsScreen
import com.pumpdash.app.ui.TandemSignInScreen
import com.pumpdash.app.ui.TipJarScreen

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    private val tips: TipJarViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        // Always dark, as on the iPhone: light status and navigation bar icons on black.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        DateFormatHolder.is24h = android.text.format.DateFormat.is24HourFormat(this)
        setContent {
            PumpDashTheme {
                Root(vm)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // A tip paid with a method that settles later is finished here once Play reports it.
        tips.reconcileIfPending()
    }
}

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

    if (state.screen != Screen.Dashboard) {
        BackHandler { vm.back() }
    } else if (state.tab != AppTab.Home) {
        // Back from another tab returns Home before leaving the app.
        BackHandler { vm.selectTab(AppTab.Home) }
    }

    // First run: the notice must be agreed, then Tandem connected (or Demo Mode
    // turned on in Settings). Signing out later lands back on the sign-in step.
    val needsTandem = !state.demoMode && state.accountStateKnown && !state.tandemSignedIn
    when {
        state.screen == Screen.TandemSignIn -> TandemSignInScreen(vm)
        state.screen == Screen.Settings -> SettingsScreen(state, vm)
        state.screen == Screen.AboutNumbers -> AboutNumbersScreen(state, vm)
        state.screen == Screen.TipJar -> TipJarScreen(state, vm)
        state.screen == Screen.HomeLayout -> BoardEditorScreen(state, vm)
        state.screen == Screen.DashboardCards -> CardEditorScreen(state, vm)
        !state.agreedToNotice || needsTandem -> OnboardingScreen(state, vm)
        // Reading the saved sign-in: a blank page rather than a flash of the sign-in step.
        !state.demoMode && !state.accountStateKnown ->
            Box(Modifier.fillMaxSize().background(Palette.page))
        else -> TabsRoot(state, vm)
    }
    if (state.showSugarmatePrompt) SugarmatePrompt(vm)
}

/** The pump uploads hourly: suggest Sugarmate, which makes it upload every 5 minutes. */
@Composable
private fun SugarmatePrompt(vm: AppViewModel) {
    val uri = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = { vm.sugarmatePromptDismissed() },
        title = { Text("Get updates every 5 minutes") },
        text = {
            Text("Your pump is uploading to Tandem Source about once an hour, so PumpDash can only show new data hourly. Download Sugarmate and link it to your Tandem Source account, and your pump will upload about every 5 minutes.")
        },
        confirmButton = {
            Column {
                TextButton(onClick = { vm.sugarmatePromptDismissed(); uri.openUri(Links.SUGARMATE_DOWNLOAD) }) { Text("Get Sugarmate") }
                TextButton(onClick = { vm.sugarmatePromptDismissed(); uri.openUri(Links.SUGARMATE_HELP) }) { Text("How to link it") }
                TextButton(onClick = { vm.setFiveMinuteUploadsConfirmed(true) }) { Text("I've linked Sugarmate") }
                TextButton(onClick = { vm.sugarmatePromptDismissed() }) { Text("Not now") }
            }
        },
    )
}
