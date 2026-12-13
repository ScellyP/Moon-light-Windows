package com.scell.moonlight.library

import org.junit.jupiter.api.io.TempDir
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThumbnailAndPlaylistCoversTest {
    @TempDir
    lateinit var tempDir: File

    @Test
    fun thumbnailMathStripsLetterboxAndCentersDetail() {
        val w = 32
        val h = 24
        val lum = IntArray(w * h) { idx ->
            val y = idx / w
            if (y < 4 || y >= 20) 5 else 150
        }
        val box = ThumbnailMath.stripBars(lum, w, h)
        assertEquals(4, box.top)
        assertEquals(20, box.bottom)
        assertEquals(16, box.height)
    }

    @Test
    fun thumbnailFitCropsLetterboxAndCachesResult() {
        val img = BufferedImage(160, 90, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.color = Color.BLACK
        g.fillRect(0, 0, 160, 90)
        g.color = Color(40, 180, 110)
        g.fillRect(0, 15, 160, 60)
        g.color = Color.WHITE
        g.fillRect(90, 25, 30, 30)
        g.dispose()

        val baos = ByteArrayOutputStream()
        ImageIO.write(img, "jpg", baos)
        val inputBytes = baos.toByteArray()

        val fit = ThumbnailFit(tempDir)
        val fittedBytes = fit.fitBytes(inputBytes)
        val outImg = ImageIO.read(ByteArrayInputStream(fittedBytes))
        assertNotNull(outImg)
        assertEquals(outImg.width, outImg.height)

        val dummySong = File(tempDir, "track.mp3").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        fit.remember(dummySong, fittedBytes)
        assertTrue(fit.checked(dummySong))
        assertContentEquals(fittedBytes, fit.cached(dummySong))

        val cropped = ThumbnailFit.cropSquare(inputBytes, 0.25f, 0.1f, 0.8f)
        assertNotNull(cropped)
        val cropImg = ImageIO.read(ByteArrayInputStream(cropped))
        assertEquals(cropImg.width, cropImg.height)
    }

    @Test
    fun playlistCoversSavesAndClears() {
        val covers = PlaylistCovers(File(tempDir, "playlist-covers"))
        val data = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
        assertTrue(covers.save("pl-chill", data))
        assertContentEquals(data, covers.get("pl-chill"))
        assertTrue(covers.clear("pl-chill"))
        assertNull(covers.get("pl-chill"))
    }
}
