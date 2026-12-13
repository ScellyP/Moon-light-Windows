package com.scell.moonlight.library

import com.scell.moonlight.model.Track
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DuplicateFinderTest {
    @TempDir
    lateinit var root: File

    @Test
    fun detectsDuplicatesSkipsDistinctChaptersAndMergesDrop() {
        val songs = File(root, "Songs").apply { mkdirs() }
        val f1 = File(songs, "a.mp3").apply { writeBytes(byteArrayOf(1, 2, 3)); setLastModified(1000L) }
        val f2 = File(songs, "a-copy.mp3").apply { writeBytes(byteArrayOf(1, 2, 3)); setLastModified(2000L) }
        val fCh1 = File(songs, "ch1.mp3").apply { writeBytes(byteArrayOf(1)) }
        val fCh2 = File(songs, "ch2.mp3").apply { writeBytes(byteArrayOf(1)) }

        val t1 = Track(f1.absolutePath, "", "Songs/a.mp3", "Echoes", "Artist", durationSec = 200.0, playlists = listOf("Fav"))
        val t2 = Track(f2.absolutePath, "", "Songs/a-copy.mp3", "Echoes", "Artist", durationSec = 201.0)
        val ch1 = Track(fCh1.absolutePath, "", "Songs/ch1.mp3", "Echoes", "Artist", durationSec = 200.0)
        val ch2 = Track(fCh2.absolutePath, "", "Songs/ch2.mp3", "Echoes", "Artist", durationSec = 200.0)

        val urls = mapOf(
            f1.absolutePath to "https://youtu.be/abcdefghijk",
            f2.absolutePath to "https://youtu.be/abcdefghijk",
            fCh1.absolutePath to "https://youtu.be/zzzzzzzzzzz?moonlight_chapter=1",
            fCh2.absolutePath to "https://youtu.be/zzzzzzzzzzz?moonlight_chapter=2",
        )
        val pairs = DuplicateFinder.find(
            tracks = listOf(t1, t2, ch1, ch2),
            likedRefs = setOf("Songs/a.mp3"),
            sourceUrlReader = { urls[it.absolutePath] },
        )
        assertEquals(1, pairs.size)
        assertEquals(t1.id, pairs.single().keep.id)
        assertEquals(t2.id, pairs.single().drop.id)

        val lib = SongLibrary(root)
        lib.create("Mix")
        lib.addSong("Mix", "Songs/a-copy.mp3", "Echoes")
        assertTrue(DuplicateFinder.mergeDuplicate(root, lib, t1, t2))
        assertFalse(f2.exists())
        assertTrue(File(root, "Duplicates/a-copy.mp3").isFile)
        assertEquals(listOf("Songs/a.mp3"), lib.readPlaylists().single().songs.map { it.ref })
    }
}
