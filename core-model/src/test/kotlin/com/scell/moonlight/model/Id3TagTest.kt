package com.scell.moonlight.model

import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class Id3TagTest {
    @TempDir
    lateinit var tempDir: File

    @Test
    fun writesAndReadsCoverSourceUrlAndLoudness() {
        val src = File(tempDir, "src.mp3")
        // Minimal valid MP3 frame payload (fake audio bytes after no ID3 header).
        src.writeBytes(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00) + ByteArray(64))

        val dst = File(tempDir, "dst.mp3")
        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
        Id3Tag.copyWith(
            src = src,
            dst = dst,
            title = "Midnight City",
            cover = fakeJpeg,
            sourceUrl = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            loudness = doubleArrayOf(-14.25, -1.10, 2.0),
        )

        assertContentEquals(fakeJpeg, Id3Tag.readCover(dst))
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", Id3Tag.readSourceUrl(dst))
        val lufs = Id3Tag.readLoudness(dst)
        assertNotNull(lufs)
        assertEquals(-14.25, lufs[0], 0.01)
        assertEquals(-1.10, lufs[1], 0.01)
        assertEquals(2.0, lufs[2], 0.01)
    }
}
