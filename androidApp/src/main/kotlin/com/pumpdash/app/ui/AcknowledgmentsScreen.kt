package com.pumpdash.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.pumpdash.app.AppViewModel
import com.pumpdash.app.UiState
import com.pumpdash.core.dashboard.Acknowledgments

/**
 * Settings > About PumpDash > Acknowledgments. The text lives in the shared
 * module so iPhone and Android say the same thing.
 */
@Composable
fun AcknowledgmentsScreen(state: UiState, vm: AppViewModel) {
    SettingsPage(state, "Acknowledgments", onBack = { vm.back() }, backLabel = "Settings") {
        item("thanks") {
            ListSection(header = Acknowledgments.TITLE, rows = listOf({
                PlainRow {
                    Column(Modifier.padding(vertical = Spacing.xs), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                        Acknowledgments.paragraphs.forEach { RoleText(it, TextRole.Body) }
                    }
                }
            }))
        }
    }
}
