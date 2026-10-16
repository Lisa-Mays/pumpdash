package com.pumpdash.app.ui

import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sin

/**
 * The Tip Jar's four little characters, drawn on a 64-unit grid: a takeaway
 * cup, a mug, a burger and a heart, each with a face that blinks.
 *
 * The geometry and timing are the same numbers as the iPhone's TipIcons.swift,
 * so both apps draw the same icons. Change one, change both.
 *
 * These are the only things in the app that move on their own, and only on
 * the Tip Jar screen, never beside health data. With animations turned off in
 * the system settings they are drawn still.
 */
object TipArtColors {
    val ink = Color(0xFF3A2418)
    val cheek = Color(0xFFFF8FA3)
    val shine = Color(0xFFFFFFFF)
    val steam = Color(0xFFD7DEE8)
    val cupBody = Color(0xFFF3E6D3)
    val cupSleeve = Color(0xFFC98A55)
    val cupLid = Color(0xFFFFFDF8)
    val mugBody = Color(0xFF9DB8FF)
    val mugRim = Color(0xFFC9D7FF)
    val coffee = Color(0xFF6B4226)
    val bunTop = Color(0xFFF2B45A)
    val bunBottom = Color(0xFFE9A445)
    val seed = Color(0xFFFFF4D6)
    val lettuce = Color(0xFF7ED957)
    val tomato = Color(0xFFFF6F61)
    val cheese = Color(0xFFFFD24D)
    val patty = Color(0xFF7A4A2E)
    val heart = Color(0xFFFF7A9A)
    val heartShine = Color(0xFFFFC2D1)
    val heartCheek = Color(0xFFFF4F7B)
    val sparkle = Color(0xFFFFE27A)
    val ground = Color.White.copy(alpha = 0.07f)
}

/** Whether the system allows animation ("Remove animations" / animator duration scale 0 turns it off). */
@Composable
fun tipArtAnimates(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember(resolver) {
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
    }
}

/** Seconds since the Tip Jar opened, ticking every frame while [animated]. One clock drives every icon. */
@Composable
fun rememberTipClock(animated: Boolean): State<Float> {
    val time = remember { mutableFloatStateOf(0f) }
    if (animated) {
        LaunchedEffect(Unit) {
            val start = withFrameNanos { it }
            while (true) {
                // 3276 s is a whole number of every animation's period, so the wrap is seamless.
                withFrameNanos { now -> time.floatValue = (((now - start) / 1_000_000L) % 3_276_000L) / 1000f }
            }
        }
    }
    return time
}

/** One tip's character. [time] is read only while drawing, so a tick redraws without recomposing. */
@Composable
fun TipIcon(productId: String, time: State<Float>, animated: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val k = size.minDimension / 64f
        val t = time.value
        withTransform({
            translate((size.width - 64f * k) / 2f, (size.height - 64f * k) / 2f)
            scale(k, k, pivot = Offset.Zero)
        }) {
            when (productId) {
                "tip_small" -> smallCoffee(t, animated)
                "tip_coffee" -> coffee(t, animated)
                "tip_lunch" -> lunch(t, animated)
                "tip_big" -> bigThanks(t, animated)
            }
        }
    }
}

private const val TAU = (2 * PI).toFloat()
private const val PIf = PI.toFloat()

private fun pulse(p: Float, start: Float, dur: Float): Float =
    if (p >= start && p <= start + dur) sin(PIf * (p - start) / dur) else 0f

private fun frac(x: Float): Float = x - floor(x)

/** Eye openness, 1 = open. A quick blink every 3.6 s. */
private fun blink(t: Float, offset: Float, animated: Boolean): Float {
    if (!animated) return 1f
    val p = frac((t + offset) / 3.6f)
    return 1f - 0.85f * pulse(p, 0f, 0.05f)
}

private fun DrawScope.oval(color: Color, cx: Float, cy: Float, rx: Float, ry: Float, alpha: Float = 1f) =
    drawOval(color, topLeft = Offset(cx - rx, cy - ry), size = Size(rx * 2, ry * 2), alpha = alpha)

/** An oval turned by [radians] about its own centre. */
private fun DrawScope.tiltedOval(color: Color, cx: Float, cy: Float, rx: Float, ry: Float, radians: Float, alpha: Float = 1f) =
    rotate(radians * 180f / PIf, pivot = Offset(cx, cy)) { oval(color, cx, cy, rx, ry, alpha) }

private fun DrawScope.roundRect(color: Color, x: Float, y: Float, w: Float, h: Float, r: Float) =
    drawRoundRect(color, topLeft = Offset(x, y), size = Size(w, h), cornerRadius = CornerRadius(r, r))

private fun DrawScope.face(cx: Float, cy: Float, spacing: Float, open: Float, cheek: Color) {
    for (s in listOf(-1f, 1f)) oval(cheek, cx + s * (spacing / 2 + 3.6f), cy + 3f, 1.9f, 1.15f, alpha = 0.55f)
    for (s in listOf(-1f, 1f)) oval(TipArtColors.ink, cx + s * spacing / 2, cy, 1.65f, 1.65f * open)
    if (open > 0.6f) {
        for (s in listOf(-1f, 1f)) oval(TipArtColors.shine, cx + s * spacing / 2 + 0.55f, cy - 0.6f, 0.5f, 0.5f)
    }
    val smile = Path().apply {
        moveTo(cx - 2.2f, cy + 2.6f)
        quadraticTo(cx, cy + 5f, cx + 2.2f, cy + 2.6f)
    }
    drawPath(smile, TipArtColors.ink, style = Stroke(width = 1.4f, cap = StrokeCap.Round))
}

/** One curl of steam rising from (x, y). [p] in 0..1 is its progress through a rise. */
private fun DrawScope.steam(x: Float, y: Float, p: Float) {
    val rise = 5f * p
    val sway = 1.0f * sin(TAU * p)
    val alpha = 0.85f * sin(PIf * p)
    if (alpha <= 0.01f) return
    val curl = Path().apply {
        moveTo(x, y)
        cubicTo(x - 3f, y - 2.5f, x + 3f, y - 5.5f, x, y - 8f)
    }
    translate(sway, -rise) {
        drawPath(curl, TipArtColors.steam, alpha = alpha, style = Stroke(width = 2.2f, cap = StrokeCap.Round))
    }
}

private fun DrawScope.smallCoffee(t: Float, animated: Boolean) {
    val bob = if (animated) -1.5f * sin(TAU * t / 2.0f) else 0f
    steam(32f, 14f, if (animated) frac(t / 2.0f) else 0.45f)
    translate(0f, bob) {
        // body: a tapered paper cup
        val body = Path().apply {
            moveTo(19f, 24f); lineTo(45f, 24f); lineTo(41.5f, 50f); quadraticTo(41.2f, 52f, 39.2f, 52f)
            lineTo(24.8f, 52f); quadraticTo(22.8f, 52f, 22.5f, 50f); close()
        }
        drawPath(body, TipArtColors.cupBody)
        // sleeve, following the taper
        fun xl(y: Float) = 19f + (y - 24f) * (3.5f / 26f)
        fun xr(y: Float) = 45f - (y - 24f) * (3.5f / 26f)
        val sleeve = Path().apply {
            moveTo(xl(39f), 39f); lineTo(xr(39f), 39f); lineTo(xr(47f), 47f); lineTo(xl(47f), 47f); close()
        }
        drawPath(sleeve, TipArtColors.cupSleeve)
        // lid
        roundRect(TipArtColors.cupLid, 16f, 19f, 32f, 6f, 3f)
        roundRect(TipArtColors.cupLid, 22f, 15.5f, 20f, 4.5f, 2f)
        face(32f, 30.5f, 8f, blink(t, 0f, animated), TipArtColors.cheek)
    }
}

private fun DrawScope.coffee(t: Float, animated: Boolean) {
    steam(22f, 16f, if (animated) frac(t / 2.4f) else 0.35f)
    steam(31f, 15f, if (animated) frac(t / 2.4f + 0.5f) else 0.7f)
    val degrees = if (animated) 4f * sin(TAU * t / 2.6f) else 0f
    rotate(degrees, pivot = Offset(28f, 50f)) {
        // handle
        drawOval(TipArtColors.mugBody, topLeft = Offset(42f - 7f, 35f - 8f), size = Size(14f, 16f), style = Stroke(width = 4.5f))
        // body
        val body = Path().apply {
            moveTo(12f, 22f); lineTo(42f, 22f); lineTo(42f, 42f); quadraticTo(42f, 50f, 34f, 50f)
            lineTo(20f, 50f); quadraticTo(12f, 50f, 12f, 42f); close()
        }
        drawPath(body, TipArtColors.mugBody)
        // rim and coffee
        oval(TipArtColors.mugRim, 27f, 22f, 15f, 3.6f)
        oval(TipArtColors.coffee, 27f, 22.5f, 12.5f, 2.5f)
        face(27f, 33f, 10f, blink(t, 1.1f, animated), TipArtColors.cheek)
    }
}

private fun DrawScope.lunch(t: Float, animated: Boolean) {
    var hop = 0f
    var sx = 1f
    var sy = 1f
    if (animated) {
        val p = frac(t / 1.4f)
        hop = 5f * pulse(p, 0f, 0.45f)
        val land = pulse(p, 0.45f, 0.15f)
        val wind = pulse(p, 0.88f, 0.12f)
        sy = 1f - 0.08f * land - 0.04f * wind
        sx = 1f + 0.06f * land + 0.03f * wind
    }
    // ground shadow shrinks as it rises
    oval(TipArtColors.ground, 32f, 52f, 17f * (1f - 0.04f * hop), 2.2f)
    withTransform({
        translate(0f, -hop)
        scale(sx, sy, pivot = Offset(32f, 50f))
    }) {
        roundRect(TipArtColors.bunBottom, 14f, 42f, 36f, 7.5f, 3.5f)
        roundRect(TipArtColors.patty, 13f, 36.5f, 38f, 6f, 3f)
        val cheese = Path().apply {
            moveTo(13f, 34.5f); lineTo(51f, 34.5f); lineTo(51f, 37f); lineTo(44f, 37f); lineTo(41f, 40.5f)
            lineTo(38f, 37f); lineTo(24f, 37f); lineTo(21f, 40f); lineTo(18f, 37f); lineTo(13f, 37f); close()
        }
        drawPath(cheese, TipArtColors.cheese)
        roundRect(TipArtColors.tomato, 14f, 31.5f, 36f, 3.5f, 1.5f)
        // lettuce: straight top, scalloped bottom
        val lettuce = Path().apply {
            moveTo(12.5f, 28.5f); lineTo(51.5f, 28.5f); lineTo(51.5f, 31f)
            var x = 51.5f
            while (x > 12.6f) {
                quadraticTo(x - 2.4375f, 34f, x - 4.875f, 31f)
                x -= 4.875f
            }
            close()
        }
        drawPath(lettuce, TipArtColors.lettuce)
        // top bun
        val bun = Path().apply {
            moveTo(14f, 30f); cubicTo(14f, 12f, 50f, 12f, 50f, 30f); close()
        }
        drawPath(bun, TipArtColors.bunTop)
        tiltedOval(TipArtColors.seed, 25f, 20.5f, 1.3f, 0.8f, -0.35f)
        tiltedOval(TipArtColors.seed, 32f, 18.6f, 1.3f, 0.8f, 0f)
        tiltedOval(TipArtColors.seed, 39f, 20.5f, 1.3f, 0.8f, 0.35f)
        face(32f, 24f, 8f, blink(t, 2.2f, animated), TipArtColors.cheek)
    }
}

private fun DrawScope.sparkle(cx: Float, cy: Float, s: Float) {
    if (s <= 0.01f) return
    val star = Path().apply {
        moveTo(cx, cy - s)
        quadraticTo(cx, cy, cx + s, cy); quadraticTo(cx, cy, cx, cy + s)
        quadraticTo(cx, cy, cx - s, cy); quadraticTo(cx, cy, cx, cy - s)
        close()
    }
    drawPath(star, TipArtColors.sparkle)
}

private val SPARKLES = listOf(
    floatArrayOf(11f, 18f, 5f, 0f),
    floatArrayOf(53f, 14f, 4f, 0.33f),
    floatArrayOf(53f, 46f, 3.5f, 0.66f),
    floatArrayOf(10f, 45f, 3f, 0.5f),
)

private fun DrawScope.bigThanks(t: Float, animated: Boolean) {
    for ((x, y, radius, off) in SPARKLES.map { it.toList() }) {
        val s = if (animated) pulse(frac(t / 1.8f + off), 0f, 0.55f) else 0.8f
        sparkle(x, y, radius * s)
    }
    var beat = 1f
    if (animated) {
        val p = frac(t / 1.3f)
        beat = 1f + 0.09f * pulse(p, 0f, 0.16f) + 0.05f * pulse(p, 0.2f, 0.14f)
    }
    scale(beat, beat, pivot = Offset(32f, 34f)) {
        val heart = Path().apply {
            moveTo(32f, 50f)
            cubicTo(14f, 38f, 10f, 26f, 18f, 20f)
            cubicTo(24f, 15.5f, 30f, 18f, 32f, 22.5f)
            cubicTo(34f, 18f, 40f, 15.5f, 46f, 20f)
            cubicTo(54f, 26f, 50f, 38f, 32f, 50f)
            close()
        }
        drawPath(heart, TipArtColors.heart)
        tiltedOval(TipArtColors.heartShine, 21.5f, 24.5f, 3f, 1.9f, -0.6f, alpha = 0.8f)
        face(32f, 31.5f, 9f, blink(t, 0.6f, animated), TipArtColors.heartCheek)
    }
}
