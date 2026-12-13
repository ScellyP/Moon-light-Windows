package com.scell.moonlight.desktop.theme

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopThemeTest {
    @Test
    fun defaultPaletteMatchesSpotifyDark() {
        assertEquals(Color(0xFF121212), SpotifyColors.PanelDark)
        assertEquals(Color(0xFF1DB954), SpotifyColors.SpotifyGreen)
        assertEquals(Color(0xFF000000), SpotifyColors.FrameBlack)
    }
}
