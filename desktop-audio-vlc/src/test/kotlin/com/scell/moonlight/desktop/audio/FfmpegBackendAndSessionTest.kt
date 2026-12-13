package com.scell.moonlight.desktop.audio

import com.scell.moonlight.model.Track
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FfmpegBackendAndSessionTest {

    @Test
    fun ffmpegBackendConstructsAndReleasesCleanly() {
        val backend = FfmpegAudioBackend()
        try {
            assertTrue(backend.isAvailable(), "Built-in FFmpeg audio backend should always be available")
            assertFalse(backend.isPlaying())
            assertTrue(backend.listOutputDevices().size >= 0)
        } finally {
            backend.release()
        }
    }

    @Test
    fun ffmpegDecoderDecodesAndSeeksWavFile() {
        val wav = File.createTempFile("moonlight-test-", ".wav")
        try {
            writeSineWav(wav, sampleRate = 44_100, channels = 2, durationSec = 2.0)

            FfmpegAudioDecoder.open(wav.toURI().toString()).use { dec ->
                assertTrue(dec.durationMs in 1900L..2100L, "Expected ~2000ms duration, got ${dec.durationMs}")

                val buf = FloatArray(960 * 2)
                var totalFrames = 0
                while (!dec.isEof()) {
                    val n = dec.readFrames(buf, 960, speed = 1.0f)
                    if (n == 0 && dec.isEof()) break
                    totalFrames += n
                }
                // Resampled to 48kHz * 2.0s = ~96,000 frames
                assertTrue(totalFrames in 92_000..100_000, "Expected ~96000 resampled frames, got $totalFrames")

                // Seek back to 1000ms and read stretched at 1.5x speed
                dec.seekTo(1000L)
                assertFalse(dec.isEof())
                var afterSeekFrames = 0
                while (!dec.isEof()) {
                    val n = dec.readFrames(buf, 960, speed = 1.5f)
                    if (n == 0 && dec.isEof()) break
                    afterSeekFrames += n
                }
                assertTrue(afterSeekFrames in 20_000..45_000, "Expected ~32000 frames at 1.5x for remaining 1s, got $afterSeekFrames")
            }
        } finally {
            wav.delete()
        }
    }

    @Test
    fun mediaSessionTracksMetadataAndState() {
        val session = WindowsMediaSession()
        val track = Track("1", "file:///a.mp3", "Songs/a.mp3", "Moonlight", "Artist")
        session.updateMetadata(track, byteArrayOf(1, 2, 3))
        session.updatePlaybackState(true, 1000L, 5000L)

        assertEquals("Moonlight", session.currentTrack?.title)
        assertTrue(session.isPlaying)
        session.release()
    }

    private fun writeSineWav(file: File, sampleRate: Int, channels: Int, durationSec: Double) {
        val totalFrames = (sampleRate * durationSec).toInt()
        val dataBytes = totalFrames * channels * 2
        val baos = ByteArrayOutputStream(44 + dataBytes)
        val hdr = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        hdr.put("RIFF".toByteArray(Charsets.US_ASCII))
        hdr.putInt(36 + dataBytes)
        hdr.put("WAVE".toByteArray(Charsets.US_ASCII))
        hdr.put("fmt ".toByteArray(Charsets.US_ASCII))
        hdr.putInt(16)
        hdr.putShort(1)
        hdr.putShort(channels.toShort())
        hdr.putInt(sampleRate)
        hdr.putInt(sampleRate * channels * 2)
        hdr.putShort((channels * 2).toShort())
        hdr.putShort(16)
        hdr.put("data".toByteArray(Charsets.US_ASCII))
        hdr.putInt(dataBytes)
        baos.write(hdr.array())

        val sampleBuf = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until totalFrames) {
            val s = (sin(2.0 * PI * 440.0 * i / sampleRate) * 16000.0).toInt().toShort()
            for (c in 0 until channels) {
                sampleBuf.clear()
                sampleBuf.putShort(s)
                baos.write(sampleBuf.array())
            }
        }
        file.writeBytes(baos.toByteArray())
    }
}
