package com.pumpdash.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Demo Mode's colours: violet, which nothing else in the app uses, so sample
 * data can never be read as a glucose zone or a warning. Same values as the
 * iPhone app's Palette.demo.
 */
object DemoColors {
    val background: Color
        @Composable get() = if (isSystemInDarkTheme()) Color(0xFFC4A8FF) else Color(0xFF5B32C7)
    val content: Color
        @Composable get() = if (isSystemInDarkTheme()) Color.Black else Color.White
}

/**
 * Full-width DEMO bar under the top app bar of every screen while Demo Mode
 * is on. It does not scroll away and cannot be dismissed; only turning Demo
 * Mode off in Settings removes it.
 */
@Composable
fun DemoBar() {
    val fg = DemoColors.content
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(DemoColors.background)
            .heightIn(min = 40.dp)
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clearAndSetSemantics { contentDescription = "Demo Mode. Every value shown is sample data, not a real reading." },
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("DEMO", color = fg, fontSize = 20.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp)
        Text("Sample data · not real readings", color = fg, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** The DEMO chip above the glucose number. */
@Composable
fun DemoChip() {
    Text(
        "DEMO",
        color = DemoColors.content,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Black,
        letterSpacing = 2.sp,
        modifier = Modifier
            .background(DemoColors.background, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 3.dp)
            .clearAndSetSemantics { contentDescription = "Demo, sample data" },
    )
}
