package com.scell.moonlight.library

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure-Kotlin cover-art dominant color and adaptive palette math (ported from CoverTint.kt).
 * Uses 32-bit ARGB integers so it stays UI-toolkit independent.
 */
object CoverTint {

    data class TintPalette(
        val bgArgb: Int,
        val textArgb: Int,
        val mutedArgb: Int,
        val accentArgb: Int,
        val accentStrongArgb: Int,
        val accentInkArgb: Int,
    )

    private fun argb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

    private fun luminance(r: Int, g: Int, b: Int): Double {
        fun lin(v: Int): Double {
            val c = v / 255.0
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)
    }

    private fun rgbToHsl(r0: Double, g0: Double, b0: Double): DoubleArray {
        val r = r0 / 255
        val g = g0 / 255
        val b = b0 / 255
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        val delta = mx - mn
        val l = (mx + mn) / 2
        var h = 0.0
        var s = 0.0
        if (delta != 0.0) {
            s = if (l > 0.5) delta / (2 - mx - mn) else delta / (mx + mn)
            h = when (mx) {
                r -> (g - b) / delta + (if (g < b) 6 else 0)
                g -> (b - r) / delta + 2
                else -> (r - g) / delta + 4
            }
            h /= 6
        }
        return doubleArrayOf(h, s, l)
    }

    private fun hslToRgb(h: Double, s: Double, l: Double): IntArray {
        fun channel(p: Double, q: Double, t0: Double): Double {
            var t = t0
            if (t < 0) t += 1
            if (t > 1) t -= 1
            return when {
                t < 1.0 / 6 -> p + (q - p) * 6 * t
                t < 1.0 / 2 -> q
                t < 2.0 / 3 -> p + (q - p) * (2.0 / 3 - t) * 6
                else -> p
            }
        }
        val q = if (l < 0.5) l * (1 + s) else l + s - l * s
        val p = 2 * l - q
        return intArrayOf(
            (channel(p, q, h + 1.0 / 3) * 255).roundToInt(),
            (channel(p, q, h) * 255).roundToInt(),
            (channel(p, q, h - 1.0 / 3) * 255).roundToInt(),
        )
    }

    fun dominantRgb(argbPixels: IntArray): DoubleArray? {
        var chromR = 0.0
        var chromG = 0.0
        var chromB = 0.0
        var chromWeight = 0.0
        var chromCount = 0
        var chromSat = 0.0
        var neutR = 0.0
        var neutG = 0.0
        var neutB = 0.0
        var neutCount = 0
        var genR = 0.0
        var genG = 0.0
        var genB = 0.0
        var genCount = 0

        for (p in argbPixels) {
            if ((p ushr 24) < 128) continue
            val r = ((p shr 16) and 255).toDouble()
            val g = ((p shr 8) and 255).toDouble()
            val b = (p and 255).toDouble()
            val hsl = rgbToHsl(r, g, b)
            val sat = hsl[1]
            val light = hsl[2]
            genR += r; genG += g; genB += b; genCount++

            if (sat >= 0.10 && light in 0.05..0.98) {
                chromCount++
                chromSat += sat
                val lightFactor = max(0.0, 1 - (abs(light - 0.5) * 1.85).pow(4))
                val weight = lightFactor * sqrt(sat)
                if (weight > 0) {
                    chromR += r * weight
                    chromG += g * weight
                    chromB += b * weight
                    chromWeight += weight
                }
            } else {
                neutR += r; neutG += g; neutB += b; neutCount++
            }
        }
        if (genCount == 0) return null

        val chromFraction = chromCount.toDouble() / genCount
        val chromAvgSat = if (chromCount > 0) chromSat / chromCount else 0.0
        val colourDominates = chromFraction >= 0.5 || (chromFraction >= 0.2 && chromAvgSat >= 0.5)

        if (chromWeight >= 0.4 && (colourDominates || neutCount == 0)) {
            return doubleArrayOf(chromR / chromWeight, chromG / chromWeight, chromB / chromWeight)
        }
        if (neutCount > 0) return doubleArrayOf(neutR / neutCount, neutG / neutCount, neutB / neutCount)
        return doubleArrayOf(genR / genCount, genG / genCount, genB / genCount)
    }

    fun computeTint(r: Double, g: Double, b: Double): TintPalette {
        val hsl = rgbToHsl(r, g, b)
        val hue = hsl[0]
        val rawSat = hsl[1]
        val light = hsl[2]

        val background: IntArray
        val text: IntArray
        val muted: IntArray
        val accent: IntArray
        val accentStrong: IntArray
        val accentInk: IntArray

        if (rawSat < 0.12) {
            background = hslToRgb(215.0 / 360, 0.06, 0.085)
            text = hslToRgb(215.0 / 360, 0.03, 0.94)
            muted = hslToRgb(215.0 / 360, 0.05, 0.68)
            val accLight = if (light < 0.35) 0.76 else 0.82
            accent = hslToRgb(215.0 / 360, 0.06, accLight)
            accentStrong = hslToRgb(215.0 / 360, 0.06, (accLight + 0.08).coerceIn(0.1, 0.95))
            accentInk = hslToRgb(215.0 / 360, 0.06, 0.085)
        } else {
            val warmHighLum = hue in 0.10..0.42
            var accentLight: Double
            if (light > 0.60) {
                accentLight = 0.54 + (light - 0.60) * 0.14
                if (warmHighLum) accentLight -= 0.05
            } else {
                accentLight = light.coerceIn(0.50, 0.65)
                if (warmHighLum && accentLight > 0.56) accentLight = 0.54
            }
            val accentSat = (rawSat * 1.35).coerceIn(0.55, 0.92)
            accent = hslToRgb(hue, accentSat, accentLight)
            accentStrong = hslToRgb(hue, accentSat, (accentLight + 0.08).coerceIn(0.1, 0.78))
            background = hslToRgb(hue, (rawSat * 0.45).coerceIn(0.12, 0.40), 0.085)
            val textSat = (rawSat * 0.15).coerceIn(0.03, 0.12)
            text = hslToRgb(hue, textSat, 0.94)
            muted = hslToRgb(hue, textSat, 0.68)
            val accLum = luminance(accent[0], accent[1], accent[2])
            accentInk = if (accLum >= 0.28) background else intArrayOf(255, 255, 255)
        }
        return TintPalette(
            bgArgb = argb(background[0], background[1], background[2]),
            textArgb = argb(text[0], text[1], text[2]),
            mutedArgb = argb(muted[0], muted[1], muted[2]),
            accentArgb = argb(accent[0], accent[1], accent[2]),
            accentStrongArgb = argb(accentStrong[0], accentStrong[1], accentStrong[2]),
            accentInkArgb = argb(accentInk[0], accentInk[1], accentInk[2]),
        )
    }
}
