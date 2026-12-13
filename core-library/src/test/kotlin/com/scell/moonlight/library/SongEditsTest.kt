package com.scell.moonlight.library

import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SongEditsTest {
    @TempDir
    lateinit var root: File

    @Test
    fun persistsEditsAndFallsBackToBackup() {
        val song = File(root, "Songs/2AM.mp3").apply {
            parentFile.mkdirs()
            writeBytes(ByteArray(400))
        }
        val editsFile = File(root, "song-edits.json")
        val edits = SongEdits(editsFile)
        assertTrue(edits.set(song, "2 AM (Edit)", "Artist X", "Moon Album"))
        assertTrue(edits.set(song, "2 AM (Final)", "Artist X", ""))

        val reload = SongEdits(editsFile)
        val e = reload.get(song)
        assertNotNull(e)
        assertEquals("2 AM (Final)", e.title)
        assertEquals("Artist X", e.artist)
        assertEquals("", e.album)

        // Corrupt main file -> falls back to .bak
        editsFile.writeText("{broken json")
        val fromBak = SongEdits(editsFile).get(song)
        assertNotNull(fromBak)
        assertEquals("2 AM (Edit)", fromBak.title)

        assertTrue(SongEdits(editsFile).clear(song))
        assertNull(SongEdits(editsFile).get(song))
    }
}
