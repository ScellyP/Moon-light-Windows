package com.scell.moonlight.desktop.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import com.scell.moonlight.model.AppSettings
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

private data class Star(val x: Float, val y: Float, val r: Float, val base: Float, val phase: Float)

/**
 * Optional Moonlight starfield & comet sky (ported from Starfield.kt), toggled in Settings.
 */
@Composable
fun Starfield(
    settings: AppSettings,
    modifier: Modifier = Modifier,
    tint: Color = Color(0xFFDDE6FF),
) {
    if (settings.starPattern == "off" && !settings.animatedSky && !settings.randomComets) return

    val randomPattern = settings.starPattern == "random"
    val stars = remember(randomPattern) {
        val rnd = if (randomPattern) Random(System.nanoTime()) else Random(7)
        List(70) {
            Star(
                x = rnd.nextFloat(),
                y = rnd.nextFloat(),
                r = 0.6f + rnd.nextFloat() * 1.1f,
                base = 0.15f + rnd.nextFloat() * 0.35f,
                phase = rnd.nextFloat(),
            )
        }
    }
    val comet = remember { floatArrayOf(Random.nextFloat() * 0.5f + 0.1f, Random.nextFloat() * 0.35f) }
    val infinite = rememberInfiniteTransition()
    val twinkle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(5200, easing = LinearEasing), RepeatMode.Restart),
    )
    val cometT by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(45_000, easing = LinearEasing), RepeatMode.Restart),
    )

    Canvas(modifier.fillMaxSize().graphicsLayer(alpha = if (settings.lightMode) 0.18f else 0.9f)) {
        val w = size.width
        val h = size.height
        val t = if (settings.animatedSky) twinkle else 0f
        for (s in stars) {
            val a = s.base * (0.55f + 0.45f * sin(((t + s.phase) * 2 * PI).toFloat()))
            drawCircle(tint.copy(alpha = a.coerceIn(0f, 1f)), s.r * density, Offset(s.x * w, s.y * h * 0.85f))
        }
        val ct = if (settings.randomComets) cometT else 1f
        if (ct < 0.055f) {
            val p = ct / 0.055f
            val hx = (comet[0] + p * 0.35f) * w
            val hy = (comet[1] + p * 0.2f) * h
            val fade = sin(p * PI).toFloat()
            for (i in 0..8) {
                val k = i / 8f
                drawCircle(
                    color = tint.copy(alpha = fade * 0.5f * (1f - k)),
                    radius = (1.8f - k) * density,
                    center = Offset(hx - k * 0.09f * w, hy - k * 0.05f * h),
                )
            }
        }
    }
}
