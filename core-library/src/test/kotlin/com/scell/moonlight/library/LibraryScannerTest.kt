package com.scell.moonlight.library

import com.scell.moonlight.model.Id3Tag
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LibraryScannerTest {
    @TempDir
    lateinit var root: File

    @Test
    fun scansSongsAndAudioAppliesEditsAndSkipsDotFolders() {
        val songs = File(root, "Songs").apply { mkdirs() }
        val staging = File(songs, ".staging").apply { mkdirs() }
        val chill = File(root, "Audio/Chill").apply { mkdirs() }

        val rawMp3 = File(root, "raw.mp3").apply {
            writeBytes(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00) + ByteArray(2048))
        }
        val song1 = File(songs, "Aurora.mp3")
        Id3Tag.copyWith(rawMp3, song1, title = "Aurora", cover = null, sourceUrl = "https://youtu.be/dQw4w9WgXcQ")
        File(staging, "hidden.mp3").writeBytes(rawMp3.readBytes())
        val song2 = File(chill, "Night.mp3").apply { writeBytes(rawMp3.readBytes()) }

        // Apply non-destructive edit to song2
        SongEdits(File(root, "song-edits.json")).set(song2, "Night Edited", "Artist A; Artist B; artist a", "")

        val cacheFile = File(root, "cache/library-cache.json")
        val tracks = LibraryScanner(root, cacheFile).scan()

        assertEquals(2, tracks.size)
        assertFalse(tracks.any { it.ref.contains(".staging") })

        val t1 = tracks.first { it.ref == "Songs/Aurora.mp3" }
        assertEquals("Aurora", t1.title)
        assertEquals("https://youtu.be/dQw4w9WgXcQ", LibraryScanner.readSourceUrl(song1))

        val t2 = tracks.first { it.ref == "Audio/Chill/Night.mp3" }
        assertEquals("Night Edited", t2.title)
        assertEquals("Chill", t2.album)
        assertEquals(listOf("Artist A", "Artist B"), t2.artists)
        assertTrue(cacheFile.isFile)
    }
}
