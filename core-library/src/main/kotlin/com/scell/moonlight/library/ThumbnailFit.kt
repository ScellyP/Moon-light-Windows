package com.scell.moonlight.library

import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Smart letterbox-stripping & detail-centered cover art fitting + manual square cropping
 * (ported from ThumbnailFit.kt and CoverCrop.kt using pure JVM ImageIO).
 */
class ThumbnailFit(cacheRootDir: File) {

    companion object {
        private const val MAX_PX = 512
        private const val SMALL = 96
        private const val RULES = 1

        fun cropSquare(picture: ByteArray?, x: Float, y: Float, size: Float, maxSide: Int = 720): ByteArray? {
            if (picture == null || picture.isEmpty()) return null
            val src = decode(picture) ?: return null
            val shorter = min(src.width, src.height)
            val side = (shorter * size.coerceIn(0.05f, 1f)).toInt().coerceIn(16, shorter)
            val left = (x * src.width).toInt().coerceIn(0, src.width - side)
            val top = (y * src.height).toInt().coerceIn(0, src.height - side)
            val cropped = src.getSubimage(left, top, side, side)
            val out = if (side > maxSide) scale(cropped, maxSide, maxSide) else toRgb(cropped)
            return encodeJpeg(out)
        }

        fun shrink(picture: ByteArray?, maxSide: Int = 720): ByteArray? {
            if (picture == null || picture.isEmpty()) return null
            val src = decode(picture) ?: return null
            val longer = max(src.width, src.height)
            val out = if (longer > maxSide) {
                val s = maxSide.toFloat() / longer
                scale(src, (src.width * s).toInt().coerceAtLeast(1), (src.height * s).toInt().coerceAtLeast(1))
            } else {
                toRgb(src)
            }
            return encodeJpeg(out)
        }

        private fun decode(bytes: ByteArray): BufferedImage? = try {
            ImageIO.read(ByteArrayInputStream(bytes))
        } catch (_: Exception) {
            null
        }

        private fun scale(src: BufferedImage, w: Int, h: Int): BufferedImage {
            val dst = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
            val g = dst.createGraphics()
            try {
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                g.drawImage(src, 0, 0, w, h, null)
            } finally {
                g.dispose()
            }
            return dst
        }

        private fun toRgb(src: BufferedImage): BufferedImage {
            if (src.type == BufferedImage.TYPE_INT_RGB) return src
            val dst = BufferedImage(src.width, src.height, BufferedImage.TYPE_INT_RGB)
            val g = dst.createGraphics()
            try {
                g.drawImage(src, 0, 0, null)
            } finally {
                g.dispose()
            }
            return dst
        }

        private fun encodeJpeg(img: BufferedImage): ByteArray {
            val out = ByteArrayOutputStream()
            ImageIO.write(toRgb(img), "jpg", out)
            return out.toByteArray()
        }
    }

    private val cacheDir = File(cacheRootDir, "thumbs-v$RULES").apply { mkdirs() }

    fun fitBytes(bytes: ByteArray): ByteArray {
        val src = decode(bytes) ?: return bytes
        val fitted = fit(src) ?: return bytes
        return encodeJpeg(fitted)
    }

    fun fit(src: BufferedImage): BufferedImage? = try {
        fitOrThrow(src)
    } catch (_: Throwable) {
        centreOnly(src)
    }

    private fun fitOrThrow(src: BufferedImage): BufferedImage? {
        val w = src.width
        val h = src.height
        if (w < 8 || h < 8) return null
        val k = max(w, h).toFloat() / SMALL
        val sw = max(8, (w / max(k, 1f)).roundToInt())
        val sh = max(8, (h / max(k, 1f)).roundToInt())
        val small = scale(src, sw, sh)
        val lum = IntArray(sw * sh)
        for (y in 0 until sh) {
            for (x in 0 until sw) {
                val c = small.getRGB(x, y)
                val a = (c ushr 24) and 0xFF
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                val luma = (299 * r + 587 * g + 114 * b) / 1000
                lum[y * sw + x] = if (a < 255) (luma * a + 255 * (255 - a)) / 255 else luma
            }
        }
        val box = ThumbnailMath.stripBars(lum, sw, sh)
        val side = min(box.width, box.height)
        var x0 = box.left
        var y0 = box.top
        val tall = box.height > box.width
        if (abs(box.width - box.height) > max(1, (0.03f * max(box.width, box.height)).roundToInt())) {
            val detail = ThumbnailMath.detail(lum, sw, box, alongX = !tall)
            val start = ThumbnailMath.bestStart(detail, side)
            if (tall) y0 = box.top + start else x0 = box.left + start
        }
        val whole = box.left == 0 && box.top == 0 && box.right == sw && box.bottom == sh
        val nearSquare = abs(sw - sh) <= max(1, (0.03f * max(sw, sh)).roundToInt())
        if (whole && nearSquare) return null

        val fx = w.toFloat() / sw
        val fy = h.toFloat() / sh
        val s = max(1, min((side * fx).roundToInt(), (side * fy).roundToInt()))
        val rx = (x0 * fx).roundToInt().coerceIn(0, w - s)
        val ry = (y0 * fy).roundToInt().coerceIn(0, h - s)
        val cropped = src.getSubimage(rx, ry, s, s)
        return if (s > MAX_PX) scale(cropped, MAX_PX, MAX_PX) else toRgb(cropped)
    }

    private fun centreOnly(src: BufferedImage): BufferedImage? {
        val w = src.width
        val h = src.height
        if (w == h || w < 2 || h < 2) return null
        val s = min(w, h)
        return toRgb(src.getSubimage((w - s) / 2, (h - s) / 2, s, s))
    }

    private fun cacheFile(source: File): File {
        val key = Integer.toHexString(source.absolutePath.hashCode()) + "-" + source.length() + "-" + source.lastModified()
        return File(cacheDir, "$key.jpg")
    }

    fun cached(source: File): ByteArray? = try {
        cacheFile(source).takeIf { it.isFile && it.length() > 0 }?.readBytes()
    } catch (_: Exception) {
        null
    }

    fun checked(source: File): Boolean = try {
        val f = cacheFile(source)
        f.isFile || File(f.parentFile, f.name.removeSuffix(".jpg") + ".ok").isFile
    } catch (_: Exception) {
        false
    }

    fun rememberFits(source: File) {
        try {
            val f = cacheFile(source)
            File(f.parentFile, f.name.removeSuffix(".jpg") + ".ok").writeBytes(ByteArray(0))
        } catch (_: Exception) {
        }
    }

    fun remember(source: File, jpeg: ByteArray) {
        try {
            val f = cacheFile(source)
            val prefix = Integer.toHexString(source.absolutePath.hashCode()) + "-"
            f.parentFile?.listFiles { x -> x.name.startsWith(prefix) }?.forEach { it.delete() }
            f.writeBytes(jpeg)
        } catch (_: Exception) {
        }
    }
}
