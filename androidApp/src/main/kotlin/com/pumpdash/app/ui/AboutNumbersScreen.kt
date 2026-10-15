package com.pumpdash.app.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.pumpdash.app.AppViewModel
import com.pumpdash.app.UiState
import com.pumpdash.core.dashboard.AboutTheNumbers

/**
 * Settings > About the numbers: where each number comes from, how current it
 * is and what is calculated. The text lives in the shared module so iPhone
 * and Android say the same thing.
 */
@Composable
fun AboutNumbersScreen(state: UiState, vm: AppViewModel) {
    SettingsPage(state, "About the numbers", onBack = { vm.back() }, backLabel = "Settings") {
        AboutTheNumbers.sections.forEachIndexed { n, section ->
            item(n) {
                ListSection(header = section.title, rows = listOf({
                    PlainRow { RoleText(section.body, TextRole.Body, Modifier.padding(vertical = Spacing.xs)) }
                }))
            }
        }
    }
}
