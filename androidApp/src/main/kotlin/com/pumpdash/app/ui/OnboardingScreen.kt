package com.pumpdash.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.pumpdash.app.AppViewModel
import com.pumpdash.app.Links
import com.pumpdash.app.Screen
import com.pumpdash.app.UiState

/**
 * First run: Welcome, the not-for-medical-use notice the user must agree to,
 * then Tandem Source sign-in. Once the notice is agreed it is not shown again
 * (until Delete all data), so signing out later lands on the sign-in step.
 */
@Composable
fun OnboardingScreen(state: UiState, vm: AppViewModel) {
    // -1 until the user moves: then the first step not yet done. Keyed on the
    // agreement, so Delete all data from the sign-in step starts over at Welcome.
    var chosen by rememberSaveable(state.agreedToNotice) { mutableIntStateOf(-1) }
    var agreed by rememberSaveable(state.agreedToNotice) { mutableStateOf(false) }
    val step = if (chosen >= 0) chosen else if (state.agreedToNotice) 2 else 0
    var showDemoAccount by rememberSaveable { mutableStateOf(false) }
    // System Back on the notice returns to Welcome rather than leaving the app.
    BackHandler(enabled = step == 1) { chosen = 0 }
    if (showDemoAccount) DemoAccountDialog(vm, onDismiss = { showDemoAccount = false })

    when (step) {
        0 -> OnboardingPage(
            step = 0,
            button = "Get started",
            onButton = { chosen = 1 },
        ) {
            Emblem(Icons.Default.Favorite, MaterialTheme.colorScheme.primary)
            PageTitle("Welcome to PumpDash")
            Lead("Caring for someone with diabetes means keeping track of a lot. PumpDash brings the pump and glucose information you check most into one place, so you can see how things are going at a glance.")
            Feature(Icons.Default.Home, "Everything at a glance", "Glucose and its trend, insulin on board, reservoir, battery, and site and sensor age on one screen.")
            Feature(Icons.Default.DateRange, "The day so far", "Boluses, carbs, basal and site changes on the chart, so it is easy to see what happened when.")
            Feature(Icons.Default.Lock, "Private by design", "Your data stays on this phone. PumpDash has no servers and no accounts of its own.")
        }
        1 -> OnboardingPage(
            step = 1,
            button = "Agree and continue",
            buttonEnabled = agreed,
            onBack = { chosen = 0 },
            onButton = {
                vm.agreeToNotice()
                chosen = 2
            },
        ) {
            Emblem(Icons.Default.Warning, Palette.caution)
            PageTitle("Not for medical use")
            Lead("PumpDash shows a copy of information from Tandem Source to help you keep an eye on things. It is not a medical device and has not been reviewed or approved by the FDA or by Tandem Diabetes Care.")
            NoticePoint("Values can be delayed, missing or estimated, and may not match the pump.")
            NoticePoint("Never use PumpDash to decide on insulin doses, treatment or any other medical decision.")
            NoticePoint("Always check the pump or CGM itself, and follow the advice of a healthcare professional.")
            NoticePoint("In an emergency, call your local emergency number.")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
                    .toggleable(value = agreed, role = Role.Checkbox, onValueChange = { agreed = it })
                    .padding(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                // The row handles the tap and announces the state; the box only draws it.
                Checkbox(checked = agreed, onCheckedChange = null)
                Spacer(Modifier.width(12.dp))
                Text(
                    "I understand PumpDash is not a medical device, and I agree not to rely on it for medical purposes or treatment decisions.",
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            PolicyLinks()
        }
        else -> OnboardingPage(
            step = 2,
            button = "Sign in with Tandem Source",
            onSettings = { vm.show(Screen.Settings) },
            onButton = { vm.show(Screen.TandemSignIn) },
        ) {
            Emblem(Icons.Default.AccountCircle, MaterialTheme.colorScheme.primary)
            PageTitle("Connect Tandem Source")
            Lead("PumpDash reads the data your Tandem pump uploads to your Tandem Source account.")
            Feature(Icons.Default.Lock, "Sign in on Tandem's own page", "Your password goes only to Tandem. PumpDash never sees or stores it.")
            Feature(Icons.Default.Phone, "Kept on this phone", "PumpDash keeps Tandem's sign-in session on this phone so you stay signed in. It and your pump data are sent only to Tandem, never to us.")
            Feature(Icons.Default.Refresh, "Updates by itself", "While PumpDash is open it checks Tandem every few minutes for new uploads.")
            state.problems.firstOrNull()?.let { problem ->
                Text(
                    problem,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.critical,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Palette.critical.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                        .padding(12.dp),
                )
            }
            TextButton(onClick = { showDemoAccount = true }) {
                Text("Use a demo account", fontWeight = FontWeight.SemiBold)
            }
            Text(
                "PumpDash is an independent app. It is not made by or affiliated with Tandem Diabetes Care.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            PolicyLinks()
        }
    }
}

/** The demo account: username demo, password demo. It opens Demo Mode's sample data and never contacts Tandem. */
@Composable
private fun DemoAccountDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var failed by rememberSaveable { mutableStateOf(false) }
    fun signIn() {
        if (vm.signInDemoAccount(username, password)) onDismiss() else failed = true
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Demo account") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = username, onValueChange = { username = it; failed = false },
                    label = { Text("Username") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                )
                OutlinedTextField(
                    value = password, onValueChange = { password = it; failed = false },
                    label = { Text("Password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                Text(
                    if (failed) "That is not the demo account. The username is demo and the password is demo."
                    else "The demo account shows made-up sample data that updates every 5 minutes, so you can see how PumpDash works without a pump. Username: demo, password: demo. Turn it off any time in Settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (failed) Palette.critical else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = { signIn() }, enabled = username.isNotEmpty() && password.isNotEmpty()) { Text("Open demo") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Privacy Policy, Terms of Use and Support links, shown on the first-run steps. */
@Composable
private fun PolicyLinks() {
    val uri = LocalUriHandler.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { uri.openUri(Links.PRIVACY) }) { Text("Privacy Policy") }
        TextButton(onClick = { uri.openUri(Links.TERMS) }) { Text("Terms of Use") }
        TextButton(onClick = { uri.openUri(Links.SUPPORT) }) { Text("Support") }
    }
}

/** One step: step dots and optional Back and Settings at the top, scrolling content, the main button pinned at the bottom. */
@Composable
private fun OnboardingPage(
    step: Int,
    button: String,
    buttonEnabled: Boolean = true,
    onBack: (() -> Unit)? = null,
    onSettings: (() -> Unit)? = null,
    onButton: () -> Unit,
    content: @Composable () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(
                modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(48.dp)) {
                    if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { StepDots(step, 3) }
                Box(Modifier.size(48.dp)) {
                    if (onSettings != null) IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Settings") }
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                content()
            }
            Button(
                onClick = onButton,
                enabled = buttonEnabled,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .padding(horizontal = 24.dp, vertical = 12.dp)
                    .height(52.dp),
            ) {
                Text(button, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun PageTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.headlineMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun Lead(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A decorative icon on a tinted tile at the top of each step. */
@Composable
private fun Emblem(icon: ImageVector, tint: Color) {
    Box(
        modifier = Modifier
            .size(72.dp)
            .background(tint.copy(alpha = 0.14f), RoundedCornerShape(20.dp))
            .border(BorderStroke(1.dp, tint.copy(alpha = 0.35f)), RoundedCornerShape(20.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(36.dp))
    }
}

@Composable
private fun Feature(icon: ImageVector, title: String, detail: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun NoticePoint(text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Box(
            Modifier
                .padding(top = 8.dp)
                .size(6.dp)
                .background(MaterialTheme.colorScheme.onSurfaceVariant, CircleShape),
        )
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun StepDots(current: Int, count: Int) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = "Step ${current + 1} of $count" },
    ) {
        repeat(count) { i ->
            Box(
                Modifier
                    .height(8.dp)
                    .width(if (i == current) 20.dp else 8.dp)
                    .background(
                        if (i == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        CircleShape,
                    ),
            )
        }
    }
}
