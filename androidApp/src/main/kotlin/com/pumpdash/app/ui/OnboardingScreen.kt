package com.pumpdash.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material.icons.outlined.SmartDisplay
import androidx.compose.runtime.remember
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pumpdash.app.AppViewModel
import com.pumpdash.app.Links
import com.pumpdash.app.Screen
import com.pumpdash.app.UiState

/**
 * First run: Welcome, the not-for-medical-use notice the user must agree to,
 * how often PumpDash updates (and how Sugarmate makes it faster), then Tandem
 * Source sign-in. Once the notice is agreed it is not shown again (until
 * Delete all data), so signing out later lands on the sign-in step.
 */
@Composable
fun OnboardingScreen(state: UiState, vm: AppViewModel) {
    // The notice's box: already ticked when the notice was agreed before.
    var agreed by rememberSaveable { mutableStateOf(state.agreedToNotice) }
    val agreedNow by rememberUpdatedState(state.agreedToNotice)
    // The steps swipe back and forth, but not past the notice until its box is
    // ticked (or it was agreed before), as on the iPhone. Opens on Welcome, or
    // on the sign-in step once the notice is agreed.
    val pager = rememberPagerState(initialPage = if (state.agreedToNotice) 3 else 0) { if (agreed || agreedNow) 4 else 2 }
    val scope = rememberCoroutineScope()
    fun go(page: Int) {
        scope.launch { pager.animateScrollToPage(page) }
    }
    // Swiping on from the ticked notice agrees to it, as Agree and continue does.
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { if (it >= 2 && !agreedNow) vm.agreeToNotice() }
    }
    // Delete all data clears the agreement: start over at Welcome, unticked.
    // Only on that change, so a font size or theme change keeps the step.
    var wasAgreed by rememberSaveable { mutableStateOf(state.agreedToNotice) }
    LaunchedEffect(state.agreedToNotice) {
        if (wasAgreed && !state.agreedToNotice) {
            pager.scrollToPage(0)
            agreed = false
        }
        wasAgreed = state.agreedToNotice
    }
    val step = pager.currentPage
    val uri = LocalUriHandler.current
    val context = LocalContext.current
    var showDemoAccount by rememberSaveable { mutableStateOf(false) }
    // System Back on the notice returns to Welcome rather than leaving the app.
    BackHandler(enabled = step == 1) { go(0) }
    if (showDemoAccount) DemoAccountDialog(vm, onDismiss = { showDemoAccount = false })

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            // Back, the step dots and Settings stay in place while the steps slide under them.
            OnboardingHeader(
                step = step,
                onBack = if (step == 1) ({ go(0) }) else null,
                onSettings = if (step == 3) ({ vm.show(Screen.Settings) }) else null,
            )
            HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.Top) { page ->
                when (page) {
                    0 -> OnboardingPage(
                        button = "Get started",
                        onButton = { go(1) },
                    ) {
                        WelcomeTitle()
                        Lead("Caring for someone with diabetes means keeping track of a lot. PumpDash brings the pump and glucose information you check most into one place, so you can see how things are going at a glance.")
                        Feature(Icons.Default.Home, "Everything at a glance", "Glucose and its trend, insulin on board, reservoir, battery, and site and sensor age on one screen.")
                        Feature(Icons.Default.DateRange, "The day so far", "Boluses, carbs, basal and site changes on the chart, so it is easy to see what happened when.")
                        Feature(Icons.Default.Lock, "Private by design", "Your data stays on this phone. PumpDash has no servers and no accounts of its own.")
                    }
                    1 -> OnboardingPage(
                        button = "Agree and continue",
                        buttonEnabled = agreed,
                        onButton = {
                            vm.agreeToNotice()
                            go(2)
                        },
                    ) {
                        NoticeTitle()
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
                    // How often PumpDash updates: hourly on the pump's own schedule, about every
                    // 5 minutes once Sugarmate is linked. Informational only; PumpDash learns the
                    // upload rhythm from the uploads themselves.
                    2 -> OnboardingPage(
                        button = "Continue",
                        buttonNote = "Press Continue after you've linked Tandem Source in the Sugarmate app to finish setting up PumpDash.",
                        onButton = { go(3) },
                    ) {
                        UpdatesTitle()
                        Lead("PumpDash shows the data your pump uploads to Tandem Source. On its own, a Tandem pump uploads about once an hour, so PumpDash updates roughly hourly.")
                        RoleText("To get faster updates", TextRole.Label, Modifier.padding(top = 8.dp).semantics { heading() })
                        NumberedStep(1, "Install Sugarmate", "Download Sugarmate by Tandem from Google Play and sign in.")
                        NumberedStep(2, "Link Tandem Source", "In Sugarmate, link your Tandem Source account.")
                        NumberedStep(3, "Updates around every 5 minutes", "Once linked, your pump uploads around every 5 minutes, and PumpDash shows new data just as often. This app doesn't depend on Sugarmate to function. This step is optional if you want faster updates.")
                        // Get Sugarmate opens Sugarmate by Tandem's Google Play listing in the Play Store
                        // app; How to link it opens Sugarmate's help over PumpDash.
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { uri.openUri(Links.SUGARMATE_DOWNLOAD) }) { Text("Get Sugarmate", fontWeight = FontWeight.SemiBold) }
                            TextButton(onClick = { Links.openPage(context, Links.SUGARMATE_HELP) }) { Text("How to link it", fontWeight = FontWeight.SemiBold) }
                        }
                        RoleText(
                            "PumpDash checks for new data around every 5 minutes. Without Sugarmate linked, the pump uploads only about once an hour, so Home will often show the pump data's age in red to reflect the stale data. Settings > Updates has these links too.",
                            TextRole.Caption,
                        )
                    }
                    else -> OnboardingPage(
                        button = "Sign in with Tandem Source™",
                        onButton = { vm.show(Screen.TandemSignIn) },
                    ) {
                        PageTitle("Connect Tandem Source™")
                        Lead("PumpDash reads the data your Tandem pump uploads to your Tandem Source™ account.")
                        Feature(Icons.Default.Lock, "Sign in on Tandem's own page", "Your password goes only to Tandem. With Stay signed in (on by default, Settings), it is kept in this phone's secure storage, on this device only, so PumpDash can sign back in for you when Tandem's session ends.")
                        Feature(Icons.Default.Phone, "Kept on this phone", "PumpDash keeps Tandem's sign-in information on this phone so you stay signed in. It and your pump data are sent only to Tandem, never to us.")
                        Feature(Icons.Default.Refresh, "Updates by itself", "While PumpDash is open it checks Tandem every few minutes for new uploads.")
                        state.problems.firstOrNull()?.let { problem ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .background(Palette.criticalSurface, RoundedCornerShape(Metrics.chipRadius))
                                    .padding(Spacing.s)
                                    .semantics(mergeDescendants = true) {},
                                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Icon(Symbols.of("exclamationmark.circle.fill"), null, Modifier.padding(top = 2.dp).size(16.dp), tint = Palette.critical)
                                RoleText(problem, TextRole.Callout, color = Palette.critical)
                            }
                        }
                        TextButton(onClick = { showDemoAccount = true }, modifier = Modifier.heightIn(min = 44.dp)) {
                            Icon(Icons.Outlined.SmartDisplay, null, Modifier.size(20.dp))
                            Spacer(Modifier.width(Spacing.xs))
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
        }
    }
}

/** The demo account: username demo, password demo. It opens Demo Mode's sample data and never contacts Tandem. */
@Composable
private fun DemoAccountDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var failed by rememberSaveable { mutableStateOf(false) }
    val usernameFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    // The username field is ready to type in as soon as the dialog opens, as on the iPhone.
    LaunchedEffect(Unit) { runCatching { usernameFocus.requestFocus() } }
    fun signIn() {
        if (username.isEmpty() || password.isEmpty()) return
        if (vm.signInDemoAccount(username, password)) onDismiss() else failed = true
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Demo account") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Next moves to the password; Go opens the demo. The red note stays until the next try.
                OutlinedTextField(
                    value = username, onValueChange = { username = it },
                    label = { Text("Username") }, singleLine = true,
                    modifier = Modifier.focusRequester(usernameFocus).semantics { contentType = ContentType.Username },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Email,
                        imeAction = ImeAction.Next,
                    ),
                    keyboardActions = KeyboardActions(onNext = { passwordFocus.requestFocus() }),
                )
                OutlinedTextField(
                    value = password, onValueChange = { password = it },
                    label = { Text("Password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.focusRequester(passwordFocus).semantics { contentType = ContentType.Password },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { signIn() }),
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

/**
 * Privacy Policy, Terms of Use and Support links, shown on the first-run steps, in footnote
 * type as on the iPhone. Each opens over PumpDash, with an X to come back to the step.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PolicyLinks() {
    val context = LocalContext.current
    val style = Type.of(Type.footnote, FontWeight.SemiBold)
    val padding = PaddingValues(horizontal = Spacing.xs, vertical = Spacing.xxs)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        TextButton(onClick = { Links.openPage(context, Links.PRIVACY) }, contentPadding = padding) { Text("Privacy Policy", style = style) }
        TextButton(onClick = { Links.openPage(context, Links.TERMS) }, contentPadding = padding) { Text("Terms of Use", style = style) }
        TextButton(onClick = { Links.openPage(context, Links.SUPPORT) }, contentPadding = padding) { Text("Support", style = style) }
    }
}

/** The bar above the steps: Back on the notice, the step dots, and Settings on the sign-in step. */
@Composable
private fun OnboardingHeader(step: Int, onBack: (() -> Unit)?, onSettings: (() -> Unit)?) {
    Row(
        modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp)) {
            if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { StepDots(step, 4) }
        Box(Modifier.size(48.dp)) {
            if (onSettings != null) IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Settings") }
        }
    }
}

/**
 * One step: scrolling content and the main button pinned at the bottom. A [buttonNote] is
 * pinned directly above the button, so it stays in view however far the content scrolls.
 */
@Composable
private fun OnboardingPage(
    button: String,
    buttonEnabled: Boolean = true,
    buttonNote: String? = null,
    onButton: () -> Unit,
    /** A plain button under the main one ("Not now"), or null. */
    secondary: String? = null,
    onSecondary: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        // Content, note and button are at most 560 wide and centred on wide screens, as on the iPhone.
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                content()
            }
        }
        if (buttonNote != null) {
            Text(
                buttonNote,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 24.dp, top = 12.dp),
            )
        }
        Button(
            onClick = onButton,
            enabled = buttonEnabled,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 12.dp)
                .heightIn(min = 52.dp),
        ) {
            Text(button, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        }
        if (secondary != null && onSecondary != null) {
            TextButton(
                onClick = onSecondary,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 24.dp, bottom = 8.dp)
                    .heightIn(min = 44.dp),
            ) {
                Text(secondary, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            }
        }
    }
}

/**
 * After the Tandem sign-in, once: offers Dexcom Share for fresher glucose.
 * Optional. "Not now" goes to the dashboard, and Settings can connect it later.
 */
@Composable
fun ConnectDexcomScreen(vm: AppViewModel) {
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            OnboardingPage(
                button = "Sign in to Dexcom",
                onButton = { vm.showDexcomSignIn(fromSettings = false) },
                secondary = "Not now",
                onSecondary = { vm.finishDexcomStep() },
            ) {
                PageTitle("Connect Dexcom®")
                Lead("With Dexcom Share™ enabled, glucose readings update every 5 minutes. If left disabled, readings from the pump can sometimes be up to 10 minutes old.")
                Feature(Icons.Default.AccountCircle, "The sensor wearer's account", "Sign in with the Dexcom account the sensor is linked to, not a follower account. In the Dexcom app, Share must be on with at least one follower.")
                Feature(Icons.Default.Phone, "Kept on this phone", "Your Dexcom username and password are stored only on this phone and sent only to Dexcom, never to us.")
                Feature(Icons.Default.Refresh, "The pump stays the backup", "If Dexcom is unavailable, PumpDash shows the readings your pump uploads to Tandem Source™.")
                Text(
                    "PumpDash is an independent app. It is not affiliated with, endorsed by or sponsored by Dexcom, Inc.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                PolicyLinks()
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

/** Welcome's title: "Welcome to" over the PumpDash wordmark, which stands in for the word. One heading for TalkBack. */
@Composable
private fun WelcomeTitle() {
    val style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold)
    Column(
        Modifier.clearAndSetSemantics { heading(); contentDescription = "Welcome to PumpDash" },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text("Welcome to", style = style)
        Wordmark(capHeightOf(style.fontSize), contentDescription = null)
    }
}

/**
 * The updates step's title: "How often", then the PumpDash wordmark and
 * "updates" on one line, or on two when they do not fit side by side.
 */
@Composable
private fun UpdatesTitle() {
    val style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold)
    val cap = capHeightOf(style.fontSize)
    val gap = cap * 0.4f
    Column(
        Modifier.clearAndSetSemantics { heading(); contentDescription = "How often PumpDash updates" },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text("How often", style = style, maxLines = 1)
        BoxWithConstraints {
            val measurer = rememberTextMeasurer()
            val wordWidth = measurer.measure("updates", style).size.width
            val markWidth = with(LocalDensity.current) { cap.toPx() / WordmarkMetrics.CAP_FRACTION * WordmarkMetrics.ASPECT_RATIO + gap.toPx() }
            if (markWidth + wordWidth <= constraints.maxWidth) {
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    Wordmark(cap, Modifier.alignByBaseline(), contentDescription = null)
                    Text("updates", style = style, maxLines = 1, modifier = Modifier.alignByBaseline())
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Wordmark(cap, contentDescription = null)
                    Text("updates", style = style)
                }
            }
        }
    }
}

/** The notice's title beside its warning icon: the largest of three title sizes that fits on one line there, else the smallest, wrapping. */
@Composable
private fun NoticeTitle() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Emblem(Icons.Default.Warning, Palette.caution)
        BoxWithConstraints(Modifier.weight(1f)) {
            val text = "Not for medical use"
            val measurer = rememberTextMeasurer()
            val style = listOf(Type.title, Type.title2, Type.title3)
                .map { Type.of(it, FontWeight.Bold) }
                .firstOrNull { measurer.measure(text, it, maxLines = 1).size.width <= constraints.maxWidth }
                ?: Type.of(Type.title3, FontWeight.Bold)
            Text(text, style = style, modifier = Modifier.semantics { heading() })
        }
    }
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
    // One TalkBack stop for the title and its line, as on the iPhone.
    Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** One numbered instruction: the number on a tinted disc, a title and a line under it. */
@Composable
private fun NumberedStep(number: Int, title: String, detail: String) {
    Row(
        Modifier.semantics(mergeDescendants = true) { contentDescription = "Step $number, $title. $detail" },
        verticalAlignment = Alignment.Top,
    ) {
        // 32 dp at the standard text size, larger with the text so the number stays inside it.
        val disc = with(LocalDensity.current) { maxOf(32.dp, Type.subheadline.second.sp.toDp() + 10.dp) }
        Box(
            Modifier
                .size(disc)
                .background(Palette.accentSurface, CircleShape)
                .border(1.dp, Palette.accentEdge, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text("$number", color = Palette.accent, style = Type.of(Type.subheadline, FontWeight.SemiBold, tnum = true))
        }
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
            val width by animateDpAsState(if (i == current) 20.dp else 8.dp, label = "step dot")
            Box(
                Modifier
                    .height(8.dp)
                    .width(width)
                    .background(
                        if (i == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        CircleShape,
                    ),
            )
        }
    }
}
