package com.scell.moonlight.desktop.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.scell.moonlight.library.CoverTint
import com.scell.moonlight.model.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Rect

/**
 * Spotify-identical color tokens adapted for Moonlight Desktop,
 * inspired by Gurupreet's ComposeSpotifyDesktop palette structure.
 */
object SpotifyColors {
    val FrameBlack = Color(0xFF000000)
    val PanelDark = Color(0xFF121212)
    val CardDark = Color(0xFF181818)
    val CardElevated = Color(0xFF242424)
    val HoverSurface = Color(0xFF2A2A2A)
    val SpotifyGreen = Color(0xFF1DB954)
    val SpotifyGreenHover = Color(0xFF1ED760)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFFB3B3B3)
    val TextMuted = Color(0xFF727272)
}

@Immutable
data class DesktopTint(
    val frameBg: Color,
    val panelBg: Color,
    val cardBg: Color,
    val hoverBg: Color,
    val text: Color,
    val muted: Color,
    val accent: Color,
    val accentStrong: Color,
    val accentInk: Color,
    val headerWash: Color,
)

val DefaultSpotifyTint = DesktopTint(
    frameBg = SpotifyColors.FrameBlack,
    panelBg = SpotifyColors.PanelDark,
    cardBg = SpotifyColors.CardDark,
    hoverBg = SpotifyColors.HoverSurface,
    text = SpotifyColors.TextPrimary,
    muted = SpotifyColors.TextSecondary,
    accent = SpotifyColors.SpotifyGreen,
    accentStrong = SpotifyColors.SpotifyGreenHover,
    accentInk = Color.Black,
    headerWash = Color(0xFF1B3A2A),
)

val LightSpotifyTint = DesktopTint(
    frameBg = Color(0xFFEBECEF),
    panelBg = Color(0xFFFFFFFF),
    cardBg = Color(0xFFF3F4F6),
    hoverBg = Color(0xFFE5E7EB),
    text = Color(0xFF121212),
    muted = Color(0xFF525866),
    accent = Color(0xFF15883E),
    accentStrong = SpotifyColors.SpotifyGreen,
    accentInk = Color.White,
    headerWash = Color(0xFFDDEEE3),
)

val LocalDesktopTint = compositionLocalOf { DefaultSpotifyTint }

@Composable
fun rememberDesktopTint(
    trackId: String?,
    settings: AppSettings,
    loadCoverBytes: (String) -> ByteArray?,
): DesktopTint {
    val coverPalette by produceState<CoverTint.TintPalette?>(null, trackId, settings.coverTint, settings.lightMode) {
        value = if (!settings.coverTint || settings.lightMode || trackId == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                extractCoverTint(trackId, loadCoverBytes)
            }
        }
    }

    val base = when {
        settings.lightMode -> LightSpotifyTint
        coverPalette != null -> {
            val p = coverPalette!!
            val bg = Color(p.bgArgb)
            val acc = Color(p.accentArgb)
            DesktopTint(
                frameBg = lerp(Color.Black, bg, 0.55f),
                panelBg = bg,
                cardBg = lerp(bg, Color.White, 0.055f),
                hoverBg = lerp(bg, Color.White, 0.11f),
                text = Color(p.textArgb),
                muted = Color(p.mutedArgb),
                accent = acc,
                accentStrong = Color(p.accentStrongArgb),
                accentInk = Color(p.accentInkArgb),
                headerWash = lerp(bg, acc, 0.24f),
            )
        }
        else -> DefaultSpotifyTint
    }

    val target = if (settings.accentColor == 0) {
        base
    } else {
        val c = Color(settings.accentColor)
        val dark = (0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue) < 0.5f
        base.copy(
            accent = c,
            accentStrong = c,
            accentInk = if (dark) Color.White else Color.Black,
        )
    }

    val spec = tween<Color>(450)
    val frameBg by animateColorAsState(target.frameBg, spec)
    val panelBg by animateColorAsState(target.panelBg, spec)
    val cardBg by animateColorAsState(target.cardBg, spec)
    val hoverBg by animateColorAsState(target.hoverBg, spec)
    val text by animateColorAsState(target.text, spec)
    val muted by animateColorAsState(target.muted, spec)
    val accent by animateColorAsState(target.accent, spec)
    val accentStrong by animateColorAsState(target.accentStrong, spec)
    val accentInk by animateColorAsState(target.accentInk, spec)
    val headerWash by animateColorAsState(target.headerWash, spec)

    return DesktopTint(frameBg, panelBg, cardBg, hoverBg, text, muted, accent, accentStrong, accentInk, headerWash)
}

internal fun extractCoverTint(trackId: String, loadCoverBytes: (String) -> ByteArray?): CoverTint.TintPalette? {
    val bytes = loadCoverBytes(trackId) ?: return null
    return try {
        val img = Image.makeFromEncoded(bytes)
        val bmp = Bitmap()
        bmp.allocPixels(ImageInfo(32, 32, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL))
        val canvas = Canvas(bmp)
        canvas.drawImageRect(img, Rect.makeWH(32f, 32f))
        val raw = bmp.readPixels() ?: return null
        val argb = IntArray(32 * 32)
        for (i in argb.indices) {
            val o = i * 4
            val b = raw[o].toInt() and 0xFF
            val g = raw[o + 1].toInt() and 0xFF
            val r = raw[o + 2].toInt() and 0xFF
            val a = raw[o + 3].toInt() and 0xFF
            argb[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        val rgb = CoverTint.dominantRgb(argb) ?: return null
        CoverTint.computeTint(rgb[0], rgb[1], rgb[2])
    } catch (_: Throwable) {
        null
    }
}

private val MoonlightDarkScheme = darkColorScheme(
    primary = SpotifyColors.SpotifyGreen,
    onPrimary = Color.Black,
    secondary = SpotifyColors.HoverSurface,
    onSecondary = SpotifyColors.TextSecondary,
    background = SpotifyColors.FrameBlack,
    onBackground = SpotifyColors.TextPrimary,
    surface = SpotifyColors.PanelDark,
    onSurface = SpotifyColors.TextPrimary,
    surfaceVariant = SpotifyColors.CardDark,
    onSurfaceVariant = SpotifyColors.TextSecondary,
)

private val MoonlightLightScheme = lightColorScheme(
    primary = SpotifyColors.SpotifyGreen,
    onPrimary = Color.White,
    secondary = Color(0xFFE5E5E5),
    onSecondary = Color(0xFF2A2A2A),
    background = Color(0xFFEBECEF),
    onBackground = Color(0xFF121212),
    surface = Color.White,
    onSurface = Color(0xFF121212),
)

@Composable
fun MoonlightDesktopTheme(
    darkTheme: Boolean = true,
    tint: DesktopTint = if (darkTheme) DefaultSpotifyTint else LightSpotifyTint,
    content: @Composable () -> Unit,
) {
    val scheme = if (darkTheme) {
        MoonlightDarkScheme.copy(
            primary = tint.accent,
            onPrimary = tint.accentInk,
            background = tint.frameBg,
            onBackground = tint.text,
            surface = tint.panelBg,
            onSurface = tint.text,
            surfaceVariant = tint.cardBg,
            onSurfaceVariant = tint.muted,
            secondary = tint.hoverBg,
        )
    } else {
        MoonlightLightScheme.copy(
            primary = tint.accent,
            onPrimary = tint.accentInk,
            background = tint.frameBg,
            onBackground = tint.text,
            surface = tint.panelBg,
            onSurface = tint.text,
            surfaceVariant = tint.cardBg,
            onSurfaceVariant = tint.muted,
            secondary = tint.hoverBg,
        )
    }
    CompositionLocalProvider(LocalDesktopTint provides tint) {
        MaterialTheme(
            colorScheme = scheme,
            content = content,
        )
    }
}
