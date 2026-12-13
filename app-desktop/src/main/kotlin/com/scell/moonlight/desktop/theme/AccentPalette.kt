package com.scell.moonlight.desktop.theme

/**
 * Accent color swatches matching Moonlight Android (AccentPalette.kt).
 */
object AccentPalette {
    data class Swatch(val name: String, val argb: Int)

    val presets: List<Swatch> = listOf(
        Swatch("Spotify Green", 0xFF1DB954.toInt()),
        Swatch("Violet", 0xFFB06AF0.toInt()),
        Swatch("Blue", 0xFF5B9DF5.toInt()),
        Swatch("Teal", 0xFF2EC4B6.toInt()),
        Swatch("Yellow", 0xFFF2C94C.toInt()),
        Swatch("Orange", 0xFFF2994A.toInt()),
        Swatch("Red", 0xFFEB5757.toInt()),
        Swatch("Pink", 0xFFF06CA8.toInt()),
    )

    fun parse(text: String): Int? {
        val t = text.trim().removePrefix("#")
        if (t.length != 6) return null
        val v = t.toLongOrNull(16) ?: return null
        return (0xFF000000L or v).toInt()
    }
}
