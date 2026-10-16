package com.pumpdash.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.pumpdash.app.AppViewModel
import com.pumpdash.app.UiState

/** Where the Dexcom account was made: one row each, so every size of phone and text fits them. */
private val regions = listOf("US" to "United States", "OUS" to "Outside the US", "JP" to "Japan")

/**
 * The Dexcom Share sign-in. Dexcom Share has no sign-in page of its own for
 * other apps, so this is the one place PumpDash asks for a password: it is
 * sent to Dexcom once to verify, kept in the Keystore on this phone only,
 * sent only to Dexcom, and never shown or logged.
 */
@Composable
fun DexcomSignInScreen(state: UiState, vm: AppViewModel) {
    var username by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var region by rememberSaveable { mutableStateOf("US") }
    var busy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val usernameFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { usernameFocus.requestFocus() } }

    fun signIn() {
        if (busy || username.isBlank() || password.isEmpty()) return
        busy = true
        error = null
        vm.saveDexcom(username, password, region) { message ->
            busy = false
            error = message
        }
    }

    SettingsPage(
        state, "Dexcom",
        onBack = { vm.back() },
        backLabel = if (state.dexcomSignInFromSettings) "Settings" else null,
    ) {
        item("form") {
            ListSection(
                header = "Dexcom Share",
                footer = "Use the Dexcom account the sensor is linked to, not a follower account. In the Dexcom app, Share must be on with at least one follower. Your username and password are kept only on this phone and sent only to Dexcom. PumpDash is not affiliated with, endorsed by or sponsored by Dexcom, Inc.",
                rows = listOf(
                    {
                        Column(Modifier.fillMaxWidth().padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                            OutlinedTextField(
                                value = username, onValueChange = { username = it },
                                label = { Text("Dexcom username or email") }, singleLine = true,
                                modifier = Modifier.fillMaxWidth().focusRequester(usernameFocus)
                                    .semantics { contentType = ContentType.Username },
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
                                modifier = Modifier.fillMaxWidth().focusRequester(passwordFocus)
                                    .semantics { contentType = ContentType.Password },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                                keyboardActions = KeyboardActions(onGo = { signIn() }),
                            )
                        }
                    },
                ),
            )
        }
        item("region") {
            ListSection(
                header = "Account region",
                footer = "Where the Dexcom account was made.",
                rows = regions.map { (id, label) ->
                    {
                        Row(
                            Modifier
                                .selectable(selected = region == id, role = Role.RadioButton) { region = id }
                                .listRow(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RoleText(label, TextRole.Body, Modifier.weight(1f))
                            if (region == id) Icon(Symbols.of("checkmark.circle.fill"), null, Modifier.size(20.dp), tint = Palette.accent)
                        }
                    }
                },
            )
        }
        error?.let { message ->
            item("error") {
                ListSection(rows = listOf({
                    PlainRow { RoleText(message, TextRole.Callout, color = Palette.critical) }
                }))
            }
        }
        item("signIn") {
            Button(
                onClick = { signIn() },
                enabled = !busy && username.isNotBlank() && password.isNotEmpty(),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) {
                if (busy) CircularProgressIndicator(Modifier.padding(end = Spacing.xs).size(20.dp), strokeWidth = 2.dp)
                Text("Sign in", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
