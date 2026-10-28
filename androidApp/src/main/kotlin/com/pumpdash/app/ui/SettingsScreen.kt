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

/** A label with its control on the right where both fit, the control under the label where not. */
@Composable
private fun ControlRow(label: String, control: @Composable () -> Unit) {
    SideBySideOrStacked(
        modifier = Modifier.listRow(),
        gap = Spacing.s,
        stackedGap = Spacing.xs,
        first = { RoleText(label, TextRole.Body) },
        second = control,
    )
}

@Composable
fun SettingsScreen(state: UiState, vm: AppViewModel) {
    var region by remember { mutableStateOf(vm.tandemRegion()) }
    // The region the app was started with: a change applies after a restart.
    val regionInUse = vm.tandemRegionInUse()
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
    // What the uploads themselves show, so the user can see whether linking worked.
    else vm.stack.learnedUploadText().replaceFirstChar { it.uppercase() }
    // Nothing scheduled yet (signed out, or no pump read): the background loop's own 5-minute wait, as on the iPhone.
    val next = vm.nextPollEpochSeconds().takeIf { it > 0L } ?: (System.currentTimeMillis() / 1000 + 5 * 60)
    val nextText = if (state.demoMode) "Paused in Demo Mode" else DateFormatHolder.clock(next)

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = Palette.elevated,
            shape = RoundedCornerShape(16.dp),
            title = { Text("Delete all data?", color = Palette.textPrimary, style = Type.of(Type.body, FontWeight.SemiBold)) },
            text = { RoleText("Signs out of Tandem and Dexcom and erases all stored readings and pump data on this device. This cannot be undone.", TextRole.Callout) },
            confirmButton = {
                TextButton(onClick = { showDeleteConfirm = false; vm.deleteAllData() }) {
                    Text("Delete all data", color = Palette.critical, style = Type.of(Type.body, FontWeight.SemiBold))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel", color = Palette.accent, style = Type.of(Type.body)) }
            },
        )
    }

    SettingsPage(state, "Settings", trailing = { DoneButton { vm.show(Screen.Dashboard) } }) {
        item("tandem") {
            ListSection(header = "Tandem", footer = "PumpDash reads your pump's data from your Tandem Source account. Stay signed in keeps your Tandem sign-in in this phone's secure storage, on this device only, so PumpDash can sign back in by itself when Tandem's session ends. Turning it off forgets it.", rows = buildList {
                if (state.tandemSignedIn) {
                    add { LabeledRow("Signed in as", if (state.demoMode) "Hidden in Demo Mode" else state.tandemEmail ?: "Tandem account", valueRole = TextRole.Callout) }
                    add { LinkRow("Sign out", color = Palette.critical, chevron = false, enabled = !state.demoMode) { vm.signOutTandem() } }
                } else {
                    add { LinkRow("Sign in with Tandem", color = Palette.accent, chevron = false, enabled = !state.demoMode) { vm.show(Screen.TandemSignIn) } }
                }
                add { SwitchRow("Stay signed in", state.staySignedIn, { vm.setStaySignedIn(it) }, enabled = !state.demoMode) }
                add { ControlRow("Region") { SegmentedPicker(regionOptions, region, { region = it; vm.setTandemRegion(it) }, title = "Region") } }
                if (region != regionInUse) {
                    add { PlainRow { RoleText("Region changes apply after PumpDash restarts.", TextRole.Caption) } }
                    add { LinkRow("Restart now", color = Palette.accent, chevron = false) { restartApp(context) } }
                }
            })
        }
        item("dexcom") {
            ListSection(
                header = "Dexcom",
                footer = "Optional: Dexcom Share brings each reading within about a minute instead of about 10, and your sign-in stays on this phone.",
                rows = buildList {
                    if (state.dexcomConfigured) {
                        add { LabeledRow("Signed in as", if (state.demoMode) "Hidden in Demo Mode" else state.dexcomUsername ?: "Dexcom account", valueRole = TextRole.Callout) }
                        if (state.dexcomNeedsSignIn && !state.demoMode) {
                            add { PlainRow { RoleText("Dexcom refused the saved password.", TextRole.Callout, color = Palette.critical) } }
                            add { LinkRow("Sign in again", color = Palette.accent, chevron = false) { vm.showDexcomSignIn(fromSettings = true) } }
                        }
                        add { LinkRow("Sign out of Dexcom", color = Palette.critical, chevron = false, enabled = !state.demoMode) { vm.removeDexcom() } }
                    } else {
                        add { LinkRow("Connect Dexcom", color = Palette.accent, chevron = false, enabled = !state.demoMode) { vm.showDexcomSignIn(fromSettings = true) } }
                    }
                },
            )
        }
        item("display") {
            ListSection(header = "Display", rows = listOf(
                { ControlRow("Units") { SegmentedPicker(unitOptions, state.showMmol, { vm.setShowMmol(it) }, title = "Units") } },
                { LinkRow("Home") { vm.show(Screen.HomeEditor) } },
            ))
        }
        item("consumables") {
            ListSection(
                header = "Consumables",
                footer = "What Home's Site and Sensor count down to; your pump's own reminders are not changed.",
                rows = listOf(
                    { ControlRow("Site change") { SegmentedPicker(Prefs.SITE_DAY_CHOICES.map { SegmentOption(it, Words.days(it)) }, state.siteChangeDays, { vm.setSiteChangeDays(it) }, title = "Site change") } },
                    { ControlRow("Sensor life") { SegmentedPicker(Prefs.SENSOR_DAY_CHOICES.map { SegmentOption(it, Words.days(it)) }, state.sensorDays, { vm.setSensorDays(it) }, title = "Sensor life") } },
                ),
            )
        }
        item("updates") {
            ListSection(
                header = "Updates",
                footer = "With Sugarmate linked, the pump uploads about every 5 minutes and PumpDash checks while it is open.",
                rows = listOf(
                    { LabeledRow("Pump uploads", uploadRhythm) },
                    { LinkRow("Get Sugarmate", color = Palette.accent, trailingSymbol = "arrow.up.right") { uri.openUri(Links.SUGARMATE_DOWNLOAD) } },
                    { LinkRow("How to link Sugarmate to Tandem Source", color = Palette.accent, chevron = false) { Links.openPage(context, Links.SUGARMATE_HELP) } },
                    { LabeledRow("Next check", nextText) },
                    { LinkRow("How updates work") { vm.show(Screen.HowUpdatesWork) } },
                ),
            )
        }
        item("privacy") {
            ListSection(
                header = "Data & privacy",
                footer = "Your sign-ins and data stay on this device and are sent only to Tandem and Dexcom.",
                rows = listOf(
                    { LinkRow("Privacy Policy", color = Palette.accent, chevron = false) { Links.openPage(context, Links.PRIVACY) } },
                    { LinkRow("Delete all data", color = Palette.critical, chevron = false) { showDeleteConfirm = true } },
                ),
            )
        }
        item("about") {
            ListSection(header = "About PumpDash", rows = listOf(
                { LinkRow("Acknowledgments") { vm.show(Screen.Acknowledgments) } },
                { LinkRow("Terms of Use", color = Palette.accent, chevron = false) { Links.openPage(context, Links.TERMS) } },
                { LinkRow("Support", color = Palette.accent, chevron = false) { Links.openPage(context, Links.SUPPORT) } },
                { LabeledRow("Version", version) },
                {
                    PlainRow {
                        RoleText(
                            "PumpDash is an independent project, not affiliated with Tandem Diabetes Care or Dexcom. Not a medical device. Never use it to make treatment decisions.",
                            TextRole.Caption,
                        )
                    }
                },
            ))
        }
        item("demo") {
            ListSection(
                header = "Demo",
                footer = "Shows sample data without contacting Tandem; your sign-in and real data come back when you turn it off.",
                rows = listOf({ SwitchRow("Demo Mode", state.demoMode, { vm.setDemoMode(it) }, tint = Palette.demo) }),
            )
        }
        // Debug (emulator) builds only; a store build has no debugEvents.
        state.debugEvents?.let { events ->
            item("debug") {
                ListSection(
                    header = "Sign-in, pump uploads and events (debug build only)",
                    footer = "Updated after every check. Upload times are the phone's clock; event times are the pump's. Not in store builds.",
                    rows = listOf({
                        LinkRow("Test direct token (password grant)", color = Palette.accent, chevron = false, enabled = !state.demoMode) { vm.debugTestPasswordGrant() }
                    }, {
                        LinkRow("End Tandem session now (test signing back in)", color = Palette.accent, chevron = false, enabled = !state.demoMode && state.tandemSignedIn) { vm.debugEndTandemSession() }
                    }, {
                        PlainRow {
                            Text(
                                events,
                                color = Palette.textSecondary,
                                style = Type.of(Type.caption).copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                            )
                        }
                    }),
                )
            }
        }
        item("end") { Spacer(Modifier.padding(bottom = Spacing.xs)) }
    }
}

/**
 * How updates work: the longer story behind the Updates section, where the
 * footer has room for one line.
 */
@Composable
fun HowUpdatesWorkScreen(state: UiState, vm: AppViewModel) {
    SettingsPage(state, "How updates work", onBack = { vm.back() }, backLabel = "Settings") {
        item("text") {
            Column(Modifier.padding(horizontal = Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                UpdatesHelp.paragraphs.forEach { RoleText(it, TextRole.Body) }
            }
        }
    }
}

/** The text of How updates work, the same on both phones. */
object UpdatesHelp {
    val paragraphs = listOf(
        "Your pump sends its data to Tandem Source. With Sugarmate linked to your Tandem Source account, the pump uploads around every 5 minutes; on its own, about once an hour.",
        "PumpDash checks Tandem each time you open it and around every 5 minutes while it is open. Nothing runs while the app is closed.",
        "Pump uploads in Settings shows how often the uploads have actually been arriving, so you can see whether linking Sugarmate worked.",
        "Through Tandem Source alone, glucose can be about 10 minutes behind. Connecting Dexcom brings each reading within about a minute, and the pump's readings stay the backup.",
    )
}

/**
 * Starts PumpDash again, so a new Tandem region takes effect. The stack is
 * built once per process with its region, so the process itself restarts.
 */
private fun restartApp(context: android.content.Context) {
    val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component ?: return
    context.startActivity(android.content.Intent.makeRestartActivityTask(launch))
    Runtime.getRuntime().exit(0)
}
