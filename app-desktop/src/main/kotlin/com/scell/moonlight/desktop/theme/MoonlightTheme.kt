package com.scell.moonlight.desktop.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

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
    background = Color(0xFFF6F6F6),
    onBackground = Color(0xFF121212),
    surface = Color.White,
    onSurface = Color(0xFF121212),
)

@Composable
fun MoonlightDesktopTheme(
    darkTheme: Boolean = true,
    accentColor: Color = SpotifyColors.SpotifyGreen,
    content: @Composable () -> Unit,
) {
    val scheme = if (darkTheme) {
        MoonlightDarkScheme.copy(primary = accentColor)
    } else {
        MoonlightLightScheme.copy(primary = accentColor)
    }
    MaterialTheme(
        colorScheme = scheme,
        content = content,
    )
}
