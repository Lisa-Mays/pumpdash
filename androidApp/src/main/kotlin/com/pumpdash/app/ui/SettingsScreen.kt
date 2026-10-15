package com.pumpdash.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pumpdash.app.AppViewModel
import com.pumpdash.app.Links
import com.pumpdash.app.Prefs
import com.pumpdash.app.Screen
import com.pumpdash.app.UiState
import com.pumpdash.core.presentation.Words
import com.pumpdash.core.tips.TipJar
import java.text.DateFormat
import java.util.Date

private val unitOptions = listOf(
    SegmentOption(false, "mg/dL", "milligrams per deciliter"),
    SegmentOption(true, "mmol/L", "millimoles per liter"),
)
private val regionOptions = listOf(SegmentOption("US", "United States"), SegmentOption("EU", "Europe"))

/** A full screen over the tabs: the compact top bar, the DEMO bar while on, and grouped sections on the page colour. */
@Composable
fun SettingsPage(
    state: UiState,
    title: String,
    onBack: (() -> Unit)? = null,
    backLabel: String? = null,
    trailing: @Composable () -> Unit = {},
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    Scaffold(
        containerColor = Palette.page,
        topBar = {
            Column {
                PageTopBar(title = { BarTitle(title) }, onBack = onBack, backLabel = backLabel, trailing = trailing)
                if (state.demoMode) DemoBanner()
            }
        },
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize().background(Palette.page),
            contentPadding = PaddingValues(start = Metrics.pageInset, end = Metrics.pageInset, top = Spacing.l, bottom = Spacing.xxl),
            verticalArrangement = Arrangement.spacedBy(Metrics.sectionSpacing + Spacing.xs),
            content = content,
        )
    }
}

/** A label with a control on the right. */
@Composable
private fun ControlRow(label: String, control: @Composable () -> Unit) {
    Row(Modifier.listRow(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        RoleText(label, TextRole.Body, Modifier.weight(1f))
        control()
    }
}

@Composable
fun SettingsScreen(state: UiState, vm: AppViewModel) {
    var region by remember { mutableStateOf(vm.tandemRegion()) }
    // The region the app is running on: a change applies after a restart.
    val regionInUse = remember { vm.tandemRegion() }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val uri = LocalUriHandler.current
    val context = LocalContext.current
    val version = remember {
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            "${info.versionName} (${androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(info)})"
        }.getOrNull() ?: "?"
    }
    val uploadRhythm = if (state.demoMode) "Every 5 minutes (demo)"
    // What the uploads show, not the switch, so the user can see whether linking worked.
    else vm.stack.learnedUploadText().replaceFirstChar { it.uppercase() }
    val next = vm.nextPollEpochSeconds()
    val nextText = when {
        state.demoMode -> "Paused in Demo Mode"
        next == 0L -> "When the app is opened"
        else -> DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(next * 1000))
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = Palette.elevated,
            shape = RoundedCornerShape(16.dp),
            title = { Text("Delete all data?", color = Palette.textPrimary, style = Type.of(Type.body, FontWeight.SemiBold)) },
            text = { RoleText("Signs out of Tandem and erases all stored readings and pump data on this device. This cannot be undone.", TextRole.Callout) },
            confirmButton = {
                TextButton(onClick = { showDeleteConfirm = false; vm.deleteAllData() }) {
                    Text("Delete everything", color = Palette.critical, style = Type.of(Type.body, FontWeight.SemiBold))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel", color = Palette.accent, style = Type.of(Type.body)) }
            },
        )
    }

    SettingsPage(state, "Settings", trailing = { DoneButton { vm.show(Screen.Dashboard) } }) {
        item("tandem") {
            ListSection(header = "Tandem", rows = buildList {
                if (state.tandemSignedIn) {
                    add { LabeledRow("Signed in as", if (state.demoMode) "Hidden in Demo Mode" else state.tandemEmail ?: "Tandem account", valueRole = TextRole.Callout) }
                    add { LinkRow("Sign out", color = Palette.critical, chevron = false, enabled = !state.demoMode) { vm.signOutTandem() } }
                } else {
                    add { LinkRow("Sign in with Tandem", color = Palette.accent, chevron = false, enabled = !state.demoMode) { vm.show(Screen.TandemSignIn) } }
                }
                add { ControlRow("Region") { SegmentedPicker(regionOptions, region, { region = it; vm.setTandemRegion(it) }) } }
                if (region != regionInUse) add { PlainRow { RoleText("Region changes apply after the app restarts.", TextRole.Caption) } }
            })
        }
        item("display") {
            ListSection(header = "Display", rows = listOf(
                { ControlRow("Units") { SegmentedPicker(unitOptions, state.showMmol, { vm.setShowMmol(it) }) } },
                { LinkRow("Home layout") { vm.show(Screen.HomeLayout) } },
                { LinkRow("Dashboard cards") { vm.showCardEditor(fromHome = false) } },
            ))
        }
        item("consumables") {
            ListSection(
                header = "Consumables",
                footer = "What Home's Site and Sensor count down to. Tap Site or Sensor on Home to switch between the time since the last change and the time until the next. This does not change any reminder on your pump.",
                rows = listOf(
                    { ControlRow("Site change") { SegmentedPicker(Prefs.SITE_DAY_CHOICES.map { SegmentOption(it, Words.days(it)) }, state.siteChangeDays, { vm.setSiteChangeDays(it) }) } },
                    { ControlRow("Sensor life") { SegmentedPicker(Prefs.SENSOR_DAY_CHOICES.map { SegmentOption(it, Words.days(it)) }, state.sensorDays, { vm.setSensorDays(it) }) } },
                ),
            )
        }
        item("demo") {
            ListSection(
                header = "Demo",
                footer = "Shows sample data so PumpDash can be explored or shown without a pump. While it is on, DEMO is shown on every screen, PumpDash does not contact Tandem, and account changes are paused. Your sign-in and real data are kept and come back when you turn it off.",
                rows = listOf({ SwitchRow("Demo Mode", state.demoMode, { vm.setDemoMode(it) }, tint = Palette.demo) }),
            )
        }
        item("updates") {
            ListSection(
                header = "Updates",
                footer = "On its own a Tandem pump uploads to Tandem Source about once an hour. With Sugarmate linked to your Tandem Source account it uploads about every 5 minutes. PumpDash learns which from the first few uploads; turn this on once Sugarmate is linked and PumpDash checks every 5 minutes straight away. PumpDash refreshes each time you open it and, while it is open, checks Tandem in time for each expected upload. Nothing runs while the app is closed.",
                rows = listOf(
                    { LabeledRow("Pump uploads", uploadRhythm) },
                    { SwitchRow("Tandem Source is linked with Sugarmate", state.fiveMinuteUploadsConfirmed, { vm.setFiveMinuteUploadsConfirmed(it) }, enabled = !state.demoMode) },
                    { LinkRow("Get Sugarmate", color = Palette.accent, chevron = false) { uri.openUri(Links.SUGARMATE_DOWNLOAD) } },
                    { LinkRow("How to link Sugarmate to Tandem Source", color = Palette.accent, chevron = false) { uri.openUri(Links.SUGARMATE_HELP) } },
                    { LabeledRow("Next check", nextText) },
                ),
            )
        }
        item("privacy") {
            ListSection(
                header = "Data & privacy",
                footer = "Your Tandem sign-in and all glucose, insulin and pump data stay on this device and are sent only to Tandem. Deleting signs you out, erases everything stored here and returns PumpDash to its first-run screens.",
                rows = listOf(
                    { LinkRow("Privacy Policy", color = Palette.accent, chevron = false) { uri.openUri(Links.PRIVACY) } },
                    { LinkRow("Delete all data", color = Palette.critical, chevron = false) { showDeleteConfirm = true } },
                ),
            )
        }
        item("tips") {
            ListSection(header = "Support PumpDash", footer = TipJar.settingsFooter, rows = listOf({ LinkRow(TipJar.title) { vm.show(Screen.TipJar) } }))
        }
        item("about") {
            ListSection(header = "About", rows = listOf(
                { LinkRow("About the numbers") { vm.show(Screen.AboutNumbers) } },
                { LinkRow("Terms of Use", color = Palette.accent, chevron = false) { uri.openUri(Links.TERMS) } },
                { LinkRow("Support", color = Palette.accent, chevron = false) { uri.openUri(Links.SUPPORT) } },
                { LabeledRow("Version", version) },
                {
                    PlainRow {
                        RoleText(
                            "PumpDash is an independent project, not affiliated with Tandem Diabetes Care. Not a medical device. Never use it to make treatment decisions.",
                            TextRole.Caption,
                        )
                    }
                },
            ))
        }
        item("end") { Spacer(Modifier.padding(bottom = Spacing.xs)) }
    }
}
