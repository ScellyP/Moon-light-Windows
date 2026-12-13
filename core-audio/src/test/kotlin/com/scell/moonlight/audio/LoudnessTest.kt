package com.scell.moonlight.audio

import com.scell.moonlight.model.Track
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LoudnessTest {

    private fun pcm1kHzStereo(sampleRate: Int, durationSec: Double, amplitude: Double): ByteArray {
        val frames = (sampleRate * durationSec).toInt()
        val out = ByteArrayOutputStream(frames * 4)
        for (i in 0 until frames) {
            val s = (sin(2.0 * PI * 1000.0 * i / sampleRate) * amplitude * 32767.0)
                .roundToInt()
                .coerceIn(-32768, 32767)
            val lo = (s and 0xFF).toByte()
            val hi = ((s shr 8) and 0xFF).toByte()
            out.write(lo.toInt()); out.write(hi.toInt())
            out.write(lo.toInt()); out.write(hi.toInt())
        }
        return out.toByteArray()
    }

    @Test
    fun loudnessMeterMeasuresKWeightedSineAndTruePeakAccurately() {
        val quietPcm = pcm1kHzStereo(48000, 1.2, amplitude = 0.1)
        val louderPcm = pcm1kHzStereo(48000, 1.2, amplitude = 0.2)

        val r1 = LoudnessMeter.measurePcm16Le(48000, 2, ByteArrayInputStream(quietPcm))
        val r2 = LoudnessMeter.measurePcm16Le(48000, 2, ByteArrayInputStream(louderPcm))

        // Doubling amplitude (+6.02 dB) must increase both LUFS and Peak by ~6.02 dB
        assertTrue(abs((r2.lufs - r1.lufs) - 6.02) < 0.2, "Expected +6.02 LU diff, got ${r2.lufs - r1.lufs}")
        assertTrue(abs((r2.peakDb - r1.peakDb) - 6.02) < 0.2, "Expected +6.02 dBTP diff, got ${r2.peakDb - r1.peakDb}")
        assertEquals(-14.0, LoudnessMeter.targetLufsFor("normal"))
        assertEquals(-19.0, LoudnessMeter.targetLufsFor("quiet"))
        assertEquals(-11.0, LoudnessMeter.targetLufsFor("loud"))
    }

    @Test
    fun loudnessStorePersistsTsvAndComputesAlbumEnergyMean() {
        val dir = Files.createTempDirectory("moonlight-loud").toFile()
        try {
            val f1 = File(dir, "t1.mp3").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val f2 = File(dir, "t2.mp3").apply { writeBytes(byteArrayOf(4, 5, 6)) }
            val fFail = File(dir, "bad.mp3").apply { writeBytes(byteArrayOf(7, 8, 9)) }
            val tsv = File(dir, "loudness.tsv")

            val store = LoudnessStore(tsv)
            store.put(f1, LoudnessMeter.Result(-10.0, -0.5))
            store.put(f2, LoudnessMeter.Result(-16.0, -2.0))
            store.putFailed(fFail)

            val reloaded = LoudnessStore(tsv)
            assertNotNull(reloaded.get(f1))
            assertTrue(reloaded.hasAttempted(fFail))
            assertNull(reloaded.get(fFail))

            val t1 = Track(id = f1.absolutePath, uri = "", ref = "Songs/t1.mp3", title = "T1", artist = "Luna", album = "Orbit")
            val t2 = Track(id = f2.absolutePath, uri = "", ref = "Songs/t2.mp3", title = "T2", artist = "Luna", album = "Orbit")
            val album = reloaded.albumLoudness(t1, listOf(t1, t2))
            assertNotNull(album)
            // Energy mean of -10 dB and -16 dB is ~ -12.04 dB, max peak is -0.5 dBTP
            assertTrue(album.lufs in -12.3..-11.8)
            assertEquals(-0.5, album.peakDb, 0.05)
        } finally {
            dir.deleteRecursively()
        }
    }
}
