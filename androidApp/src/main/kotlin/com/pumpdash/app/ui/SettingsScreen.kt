package com.pumpdash.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pumpdash.app.AppViewModel
import com.pumpdash.app.Screen
import com.pumpdash.app.UiState
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(state: UiState, vm: AppViewModel) {
    var region by remember { mutableStateOf(vm.tandemRegion()) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete all data?") },
            text = { Text("Signs out of Tandem and Dexcom and erases all stored readings and pump data on this device. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = { showDeleteConfirm = false; vm.deleteAllData() }) { Text("Delete everything") }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") } },
        )
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("Settings") },
                    navigationIcon = { IconButton(onClick = { vm.show(Screen.Dashboard) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                )
                if (state.demoMode) DemoBar()
            }
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Tandem", style = MaterialTheme.typography.titleMedium)
            if (state.tandemSignedIn) {
                Text("Signed in as ${if (state.demoMode) "(hidden in Demo Mode)" else state.tandemEmail ?: "Tandem account"}")
                OutlinedButton(onClick = { vm.signOutTandem() }, enabled = !state.demoMode) { Text("Sign out") }
            } else {
                Button(onClick = { vm.show(Screen.TandemSignIn) }, enabled = !state.demoMode) { Text("Sign in with Tandem") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("US" to "United States", "EU" to "Europe").forEach { (id, label) ->
                    FilterChip(selected = region == id, onClick = { region = id; vm.setTandemRegion(id) }, label = { Text(label) })
                }
            }
            Text("Region changes apply after the app restarts.", style = MaterialTheme.typography.bodySmall, color = muted)
            HorizontalDivider()

            Text("Dexcom", style = MaterialTheme.typography.titleMedium)
            if (state.dexcomConfigured) {
                Text("Account: ${if (state.demoMode) "(hidden in Demo Mode)" else state.dexcomUsername ?: "Dexcom Share"}")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.show(Screen.DexcomSignIn) }, enabled = !state.demoMode) { Text("Update password") }
                    OutlinedButton(onClick = { vm.removeDexcom() }, enabled = !state.demoMode) { Text("Remove") }
                }
            } else {
                Button(onClick = { vm.show(Screen.DexcomSignIn) }, enabled = !state.demoMode) { Text("Add Dexcom Share") }
            }
            HorizontalDivider()

            Text("Display", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Show mmol/L")
                Switch(checked = state.showMmol, onCheckedChange = { vm.setShowMmol(it) })
            }
            HorizontalDivider()

            Text("Demo", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Demo Mode")
                Switch(
                    checked = state.demoMode,
                    onCheckedChange = { vm.setDemoMode(it) },
                    colors = SwitchDefaults.colors(checkedTrackColor = DemoColors.background, checkedThumbColor = DemoColors.content),
                )
            }
            Text(
                "Shows sample data so PumpDash can be explored or shown without a pump or CGM. While it is on, DEMO is shown on every screen, PumpDash does not contact Tandem or Dexcom, and account changes are paused. Your sign-ins and real data are kept and come back when you turn it off.",
                style = MaterialTheme.typography.bodySmall, color = muted,
            )
            HorizontalDivider()

            Text("Polling", style = MaterialTheme.typography.titleMedium)
            val next = vm.nextPollEpochSeconds()
            Text("Next check: " + if (state.demoMode) "paused in Demo Mode" else if (next == 0L) "when the app is opened" else DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(next * 1000)))
            Text(
                "PumpDash refreshes every time you open it, and while it is open asks Tandem for the small status record every 15 minutes (downloading the event log only when a new upload appears) and reads Dexcom once per five-minute reading. Nothing runs while the app is closed. Failures slow it down, never speed it up.",
                style = MaterialTheme.typography.bodySmall, color = muted,
            )
            HorizontalDivider()

            Text("Data & privacy", style = MaterialTheme.typography.titleMedium)
            Text(
                "Your sign-ins and all glucose, insulin and pump data stay on this device and are sent only to Tandem and Dexcom. Deleting signs you out of both and erases everything stored here.",
                style = MaterialTheme.typography.bodySmall, color = muted,
            )
            OutlinedButton(onClick = { showDeleteConfirm = true }) { Text("Delete all data") }
            HorizontalDivider()

            Text("About", style = MaterialTheme.typography.titleMedium)
            Text(
                "PumpDash is an independent project, not affiliated with Tandem Diabetes Care or Dexcom. Not a medical device. Never use it to make treatment decisions.",
                style = MaterialTheme.typography.bodySmall, color = muted,
            )
        }
    }
}
