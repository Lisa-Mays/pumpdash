package com.pumpdash.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.platform.LocalDensity
import com.pumpdash.app.R
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The PumpDash wordmark (res/drawable/wordmark.xml, a vector), standing in for
 * the word PumpDash in a title or bar, as on the iPhone. It is sized by its
 * capital letters, so it matches text of a given size, and it reports its
 * baseline, so a Row lines it up with text through alignByBaseline(). It is
 * never wider than the space it is given and keeps its shape as it narrows.
 * TalkBack reads it as "PumpDash".
 */
@Composable
fun Wordmark(capHeight: Dp, modifier: Modifier = Modifier, contentDescription: String? = "PumpDash") {
    Layout(
        content = {
            Image(
                painterResource(R.drawable.wordmark),
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val wanted = capHeight.toPx() / WordmarkMetrics.CAP_FRACTION * WordmarkMetrics.ASPECT_RATIO
        val width = if (constraints.hasBoundedWidth) min(wanted, constraints.maxWidth.toFloat()) else wanted
        val w = width.roundToInt()
        val h = (width / WordmarkMetrics.ASPECT_RATIO).roundToInt()
        val image = measurables.first().measure(Constraints.fixed(w, h))
        val baseline = (h * WordmarkMetrics.BASELINE_FRACTION).roundToInt()
        layout(w, h, mapOf(FirstBaseline to baseline, LastBaseline to baseline)) { image.place(0, 0) }
    }
}

object WordmarkMetrics {
    /** Measured from the artwork: the capitals are 0.77 of its height. */
    const val CAP_FRACTION = 0.77f

    /** The baseline is 0.774 of the way down; the tail of the p hangs below. */
    const val BASELINE_FRACTION = 0.774f
    const val ASPECT_RATIO = 2115f / 429f

    /** The cap height of the system font (Roboto: 0.711 of the size). */
    const val SYSTEM_CAP_FRACTION = 0.711f
}

/** The cap height of text at [fontSize], following the phone's font scale as the text does. */
@Composable
fun capHeightOf(fontSize: TextUnit): Dp = with(LocalDensity.current) { (fontSize * WordmarkMetrics.SYSTEM_CAP_FRACTION).toDp() }
