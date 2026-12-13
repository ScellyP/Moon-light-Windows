package com.scell.moonlight.desktop.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scell.moonlight.desktop.theme.AccentPalette
import com.scell.moonlight.desktop.theme.LocalDesktopTint
import java.awt.Color as AwtColor
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * HSV Color Wheel dialog matching Moonlight Android (ColorWheel.kt).
 */
@Composable
fun ColorWheelDialog(
    title: String,
    initialArgb: Int,
    onDone: (Int) -> Unit,
    onCancel: () -> Unit,
) {
    val tint = LocalDesktopTint.current
    val hsv = remember(initialArgb) {
        val r = (initialArgb ushr 16) and 0xFF
        val g = (initialArgb ushr 8) and 0xFF
        val b = initialArgb and 0xFF
        AwtColor.RGBtoHSB(r, g, b, FloatArray(3))
    }
    var hue by remember { mutableFloatStateOf(hsv[0] * 360f) }
    var sat by remember { mutableFloatStateOf(hsv[1]) }
    var value by remember { mutableFloatStateOf(if (initialArgb == 0) 1f else hsv[2]) }
    var hexText by remember { mutableStateOf("") }
    var hexEditing by remember { mutableStateOf(false) }
    var wheelPx by remember { mutableFloatStateOf(1f) }

    val pickedColor = Color.hsv(hue.coerceIn(0f, 360f), sat.coerceIn(0f, 1f), value.coerceIn(0f, 1f))
    val argb = pickedColor.toArgb()
    val hexNow = "#%06X".format(argb and 0xFFFFFF)

    fun pick(p: Offset) {
        val r = wheelPx / 2f
        val dx = p.x - r
        val dy = p.y - r
        hue = ((Math.toDegrees(atan2(dy, dx).toDouble()) + 360.0) % 360.0).toFloat()
        sat = (hypot(dx, dy) / r).coerceIn(0f, 1f)
        hexEditing = false
    }

    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = tint.cardBg,
        titleContentColor = tint.text,
        textContentColor = tint.muted,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, modifier = Modifier.weight(1f))
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(pickedColor)
                        .border(1.dp, Color.White.copy(alpha = 0.5f), CircleShape),
                )
            }
        },
        text = {
            Column(Modifier.width(320.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .onSizeChanged { wheelPx = it.width.toFloat().coerceAtLeast(1f) }
                        .pointerInput(Unit) { detectTapGestures { pick(it) } }
                        .pointerInput(Unit) {
                            detectDragGestures(onDragStart = { pick(it) }) { change, _ ->
                                change.consume()
                                pick(change.position)
                            }
                        },
                ) {
                    Canvas(Modifier.fillMaxWidth().aspectRatio(1f)) {
                        val r = size.width / 2f
                        val centre = Offset(r, r)
                        val hues = (0..12).map { Color.hsv((it * 30f) % 360f, 1f, 1f) }
                        drawCircle(Brush.sweepGradient(hues, centre), r, centre)
                        drawCircle(Brush.radialGradient(listOf(Color.White, Color.Transparent), centre, r), r, centre)
                        drawCircle(Color.Black.copy(alpha = 1f - value), r, centre)
                        val a = Math.toRadians(hue.toDouble())
                        val m = Offset(centre.x + (cos(a) * sat * r).toFloat(), centre.y + (sin(a) * sat * r).toFloat())
                        drawCircle(pickedColor, 12.dp.toPx(), m)
                        drawCircle(Color.White, 12.dp.toPx(), m, style = Stroke(3.dp.toPx()))
                    }
                }
                Text("Saturation", fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                Slider(value = sat, onValueChange = { sat = it; hexEditing = false })
                Text("Brightness", fontSize = 12.sp)
                Slider(value = value, onValueChange = { value = it; hexEditing = false })
                BasicTextField(
                    value = if (hexEditing) hexText else hexNow,
                    onValueChange = {
                        hexEditing = true
                        hexText = it.take(7)
                        AccentPalette.parse(it)?.let { parsed ->
                            val r = (parsed ushr 16) and 0xFF
                            val g = (parsed ushr 8) and 0xFF
                            val b = parsed and 0xFF
                            val f = AwtColor.RGBtoHSB(r, g, b, FloatArray(3))
                            if (f[1] > 0f) hue = f[0] * 360f
                            sat = f[1]
                            value = f[2]
                        }
                    },
                    singleLine = true,
                    textStyle = TextStyle(color = tint.text, fontSize = 15.sp),
                    cursorBrush = SolidColor(tint.accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(tint.hoverBg)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .trackTextInputFocus(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onDone(argb or (0xFF shl 24)) }) {
                Text("Done", color = tint.accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text("Cancel", color = tint.muted)
            }
        },
    )
}
