package com.pumpdash.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.DisposableEffect
import com.pumpdash.app.ui.DashboardScreen
import com.pumpdash.app.ui.DexcomSignInScreen
import com.pumpdash.app.ui.PumpDashTheme
import com.pumpdash.app.ui.SettingsScreen
import com.pumpdash.app.ui.TandemSignInScreen

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PumpDashTheme {
                Root(vm)
            }
        }
    }
}

@Composable
private fun Root(vm: AppViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) vm.becameActive()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (state.screen != Screen.Dashboard) {
        BackHandler { vm.show(Screen.Dashboard) }
    }

    when (state.screen) {
        Screen.Dashboard -> DashboardScreen(state, vm)
        Screen.TandemSignIn -> TandemSignInScreen(vm)
        Screen.DexcomSignIn -> DexcomSignInScreen(vm)
        Screen.Settings -> SettingsScreen(state, vm)
    }
}
