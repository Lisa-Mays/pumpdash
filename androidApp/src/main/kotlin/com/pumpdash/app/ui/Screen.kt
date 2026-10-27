package com.pumpdash.app.ui

import android.app.Activity
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import com.pumpdash.core.presentation.ScreenLayout
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map

/**
 * The fold of a half-open foldable, in window pixels. Null while flat, closed
 * or on a phone without a hinge. Only a half-open fold counts: a fully open
 * screen lays out by its size alone.
 */
@Composable
fun rememberFold(): State<FoldingFeature?> {
    val context = LocalContext.current
    val activity = context as? Activity
    val flow = remember(activity) {
        if (activity == null) emptyFlow() else WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).map { info ->
            info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull { it.state == FoldingFeature.State.HALF_OPENED }
        }
    }
    return flow.collectAsState(initial = null)
}

/**
 * Lays out by the space it is given and the fold, if any, so Home and the tabs
 * can use the same rule the iPhone does (ScreenLayout in the shared module).
 */
@Composable
fun WithScreenLayout(modifier: Modifier = Modifier, content: @Composable BoxWithConstraintsScope.(ScreenLayout) -> Unit) {
    val fold by rememberFold()
    val density = LocalDensity.current
    var origin by remember { mutableStateOf(IntOffset.Zero) }
    BoxWithConstraints(modifier.onGloballyPositioned { c ->
        val p = c.positionInWindow()
        origin = IntOffset(p.x.toInt(), p.y.toInt())
    }) {
        val w = maxWidth.value.toDouble()
        val h = maxHeight.value.toDouble()
        // The fold comes in window pixels; the layout works in dp inside this box.
        val f = fold?.bounds?.let { b ->
            with(density) {
                ScreenLayout.Fold(
                    x = (b.left - origin.x).toDp().value.toDouble(),
                    y = (b.top - origin.y).toDp().value.toDouble(),
                    width = b.width().toDp().value.toDouble(),
                    height = b.height().toDp().value.toDouble(),
                )
            }
        }
        content(ScreenLayout.of(ScreenLayout.Input(w, h, f)))
    }
}
