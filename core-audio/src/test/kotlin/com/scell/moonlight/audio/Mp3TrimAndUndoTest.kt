package com.scell.moonlight.audio

import com.scell.moonlight.model.Id3Tag
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Mp3TrimAndUndoTest {
    @TempDir
    lateinit var tempDir: File

    @Test
    fun parsesAndValidatesTimes() {
        assertEquals(90_500L, Mp3Trim.parseTime("1:30.5"))
        assertEquals(3_723_000L, Mp3Trim.parseTime("1:02:03"))
        assertEquals("1:30", Mp3Trim.formatTime(90_500L))
        assertNull(Mp3Trim.validate(0L, 2000L, 5000L))
        assertNotNull(Mp3Trim.validate(3000L, 2000L, 5000L))
        assertNotNull(Mp3Trim.validate(0L, 500L, 5000L))
    }

    @Test
    fun trimsMp3LosslesslyAndRestoresWithTrimUndo() {
        // MPEG-1 Layer III, 128 kbps (index 9), 44100 Hz (index 0), stereo, no padding:
        // frameLen = 144 * 128000 / 44100 = 417 bytes, ~26.122ms/frame -> 80 frames ~ 2089ms.
        val raw = File(tempDir, "raw.mp3")
        val baos = ByteArrayOutputStream()
        val frame = ByteArray(417)
        frame[0] = 0xFF.toByte()
        frame[1] = 0xFB.toByte()
        frame[2] = 0x90.toByte()
        frame[3] = 0x00.toByte()
        repeat(80) { baos.write(frame) }
        raw.writeBytes(baos.toByteArray())

        val song = File(tempDir, "song.mp3")
        Id3Tag.copyWith(raw, song, title = "Keep Me", cover = null, sourceUrl = "https://youtu.be/dQw4w9WgXcQ")
        val origSize = song.length()
        val origDur = Mp3Trim.durationMs(song)
        assertTrue(origDur in 1900L..2200L)

        val undo = TrimUndo(File(tempDir, ".undo"))
        assertTrue(undo.keep(song, 1000L, 3000L))
        val trimmedDur = Mp3Trim.trimInPlace(song, 0L, 1100L)
        assertTrue(trimmedDur in 1000L..1250L)
        assertEquals("https://youtu.be/dQw4w9WgXcQ", Id3Tag.readSourceUrl(song))

        val restoredInfo = undo.restore(song)
        assertEquals(1000L, restoredInfo.rangeStartMs)
        assertEquals(3000L, restoredInfo.rangeEndMs)
        assertEquals(origSize, song.length())
        assertNull(undo.info(song))
    }
}
