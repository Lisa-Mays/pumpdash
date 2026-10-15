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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.pumpdash.app.AppViewModel
import com.pumpdash.app.Links
import com.pumpdash.app.Prefs
import com.pumpdash.app.Screen
import com.pumpdash.app.UiState
import com.pumpdash.core.tips.TipJar
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(state: UiState, vm: AppViewModel) {
    var region by remember { mutableStateOf(vm.tandemRegion()) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val uri = LocalUriHandler.current
    val context = LocalContext.current
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
    }
    val uploadRhythm = when {
        state.demoMode -> "Every 5 minutes (demo)"
        // What the uploads show, not the switch, so the user can see whether linking worked.
        else -> vm.stack.learnedUploadText().replaceFirstChar { it.uppercase() }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete all data?") },
            text = { Text("Signs out of Tandem and erases all stored readings and pump data on this device. This cannot be undone.") },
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

            Text("Display", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Show mmol/L")
                Switch(checked = state.showMmol, onCheckedChange = { vm.setShowMmol(it) })
            }
            HorizontalDivider()

            Text("Consumables", style = MaterialTheme.typography.titleMedium)
            Text("Site change")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Prefs.SITE_DAY_CHOICES.forEach { days ->
                    FilterChip(selected = state.siteChangeDays == days, onClick = { vm.setSiteChangeDays(days) }, label = { Text(dayText(days)) })
                }
            }
            Text("Sensor life")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Prefs.SENSOR_DAY_CHOICES.forEach { days ->
                    FilterChip(selected = state.sensorDays == days, onClick = { vm.setSensorDays(days) }, label = { Text(dayText(days)) })
                }
            }
            Text(
                "What Site and Sensor count down to. Tap Site or Sensor on the dashboard to switch between the time since the last change and the time until the next. This does not change any reminder on your pump.",
                style = MaterialTheme.typography.bodySmall, color = muted,
            )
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
                "Shows sample data so PumpDash can be explored or shown without a pump. While it is on, DEMO is shown on every screen, PumpDash does not contact Tandem, and account changes are paused. Your sign-in and real data are kept and come back when you turn it off.",
                style = MaterialTheme.typography.bodySmall, color = muted,
            )
            HorizontalDivider()

            Text("Updates", style = MaterialTheme.typography.titleMedium)
            Text("Pump uploads: $uploadRhythm")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Tandem Source is linked with Sugarmate", Modifier.weight(1f).padding(end = 12.dp))
                Switch(
                    checked = state.fiveMinuteUploadsConfirmed,
                    onCheckedChange = { vm.setFiveMinuteUploadsConfirmed(it) },
                    enabled = !state.demoMode,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { uri.openUri(Links.SUGARMATE_DOWNLOAD) }) { Text("Get Sugarmate") }
                TextButton(onClick = { uri.openUri(Links.SUGARMATE_HELP) }) { Text("How to link it") }
            }
            val next = vm.nextPollEpochSeconds()
            Text("Next check: " + if (state.demoMode) "paused in Demo Mode" else if (next == 0L) "when the app is opened" else DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(next * 1000)))
            Text(
                "On its own a Tandem pump uploads to Tandem Source about once an hour. With Sugarmate linked to your Tandem Source account it uploads about every 5 minutes. PumpDash learns which from the first few uploads; turn this on once Sugarmate is linked and PumpDash checks every 5 minutes straight away. PumpDash refreshes each time you open it and, while it is open, checks Tandem in time for each expected upload. Nothing runs while the app is closed.",
                style = MaterialTheme.typography.bodySmall, color = muted,
            )
            HorizontalDivider()

            Text("Data & privacy", style = MaterialTheme.typography.titleMedium)
            Text(
                "Your Tandem sign-in and all glucose, insulin and pump data stay on this device and are sent only to Tandem. Deleting signs you out, erases everything stored here and returns PumpDash to its first-run screens.",
                style = MaterialTheme.typography.bodySmall, color = muted,
            )
            TextButton(onClick = { uri.openUri(Links.PRIVACY) }) { Text("Privacy Policy") }
            OutlinedButton(onClick = { showDeleteConfirm = true }) { Text("Delete all data") }
            HorizontalDivider()

            Text("Support PumpDash", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { vm.show(Screen.TipJar) }) { Text(TipJar.title) }
            Text(TipJar.settingsFooter, style = MaterialTheme.typography.bodySmall, color = muted)
            HorizontalDivider()

            Text("About", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { vm.show(Screen.AboutNumbers) }) { Text("About the numbers") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { uri.openUri(Links.TERMS) }) { Text("Terms of Use") }
                TextButton(onClick = { uri.openUri(Links.SUPPORT) }) { Text("Support") }
            }
            Text("Version $version", style = MaterialTheme.typography.bodySmall, color = muted)
            Text(
                "PumpDash is an independent project, not affiliated with Tandem Diabetes Care. Not a medical device. Never use it to make treatment decisions.",
                style = MaterialTheme.typography.bodySmall, color = muted,
            )
        }
    }
}

/** "1 day", "3 days". */
private fun dayText(days: Int): String = if (days == 1) "1 day" else "$days days"
