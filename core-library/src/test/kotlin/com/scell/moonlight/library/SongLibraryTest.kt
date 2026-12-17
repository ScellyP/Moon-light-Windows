package com.scell.moonlight.library

import com.scell.moonlight.model.PlaylistSource
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SongLibraryTest {
    @TempDir
    lateinit var root: File

    @Test
    fun createsPlaylistsReordersExcludesAndSoftDeletes() {
        val lib = SongLibrary(root)
        lib.ensureSongsDir()
        val songA = File(root, "Songs/Alpha.mp3").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val songB = File(root, "Songs/Beta.mp3").apply { writeBytes(byteArrayOf(4, 5, 6, 7)) }

        assertTrue(lib.create("Night Drive", "Late night synth"))
        assertFalse(lib.create("night drive")) // duplicate name ignored
        assertTrue(lib.addSong("Night Drive", "Songs/Alpha.mp3", "Alpha", songA.length()))
        assertTrue(lib.addSong("Night Drive", "Songs/Beta.mp3", "Beta", songB.length()))
        assertTrue(lib.reorder("Night Drive", listOf("Songs/Beta.mp3", "Songs/Alpha.mp3")))

        val pl = lib.readPlaylists().single()
        assertEquals(PlaylistSource.USER, pl.source)
        assertEquals(listOf("Songs/Beta.mp3", "Songs/Alpha.mp3"), pl.songs.map { it.ref })

        assertTrue(lib.rename("Night Drive", "Midnight Drive"))
        assertTrue(lib.deleteByName("Midnight Drive"))
        assertTrue(lib.readPlaylists().isEmpty())
        val deletedDir = File(root, "playlists/.deleted")
        assertTrue(deletedDir.listFiles()?.any { it.name.endsWith(".json") } == true)
    }

    @Test
    fun migratesFoldersAndRelinksMovedFilesBySize() {
        val chill = File(root, "Audio/Chill").apply { mkdirs() }
        val movedName = "Track.mp3"
        val oldFile = File(chill, movedName).apply { writeBytes(ByteArray(123)) }
        val stayInFolder = File(chill, "Stay.mp3").apply { writeBytes(ByteArray(50)) }

        val lib = SongLibrary(root)
        assertEquals(1, lib.migrateFolders(listOf(oldFile, stayInFolder)))
        val folderPl = lib.readPlaylists().single()
        assertEquals(PlaylistSource.FOLDER, folderPl.source)
        assertEquals(listOf("Audio/Chill/Track.mp3", "Audio/Chill/Stay.mp3"), folderPl.songs.map { it.ref })

        // Removing a song still inside the folder records an exclusion so folder scan won't re-add it.
        assertTrue(lib.removeSong("Chill", "Audio/Chill/Stay.mp3"))
        assertTrue("Audio/Chill/Stay.mp3" in lib.exclusions()["chill"].orEmpty())

        // Simulate moving Track.mp3 from Audio/Chill/ to Songs/
        val songsDir = File(root, "Songs").apply { mkdirs() }
        val newFile = File(songsDir, movedName)
        assertTrue(oldFile.renameTo(newFile))

        assertEquals(1, lib.relinkAndBackfill(listOf(newFile, stayInFolder)))
        val updated = lib.readPlaylists().single()
        assertEquals("Songs/Track.mp3", updated.songs.single().ref)
        assertEquals(123L, updated.songs.single().size)
    }

    @Test
    fun relinkAndBackfillPreservesTemporarilyMissingRefs() {
        val lib = SongLibrary(root)
        lib.ensureSongsDir()
        val present = File(root, "Songs/Present.mp3").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }

        assertTrue(lib.create("Mixed"))
        assertTrue(lib.addSong("Mixed", "Songs/Present.mp3", "Present", present.length()))
        assertTrue(lib.addSong("Mixed", "Songs/Absent.mp3", "Absent", 999L))

        lib.relinkAndBackfill(listOf(present))

        val pl = lib.readPlaylists().single()
        assertEquals(listOf("Songs/Present.mp3", "Songs/Absent.mp3"), pl.songs.map { it.ref })
    }

    @Test
    fun prunesAndDeletesEmptyFolderPlaylists() {
        val lib = SongLibrary(root)
        lib.ensureSongsDir()
        val oldDir = File(root, "Audio/EmptyFolder").apply { mkdirs() }
        val tempTrack = File(oldDir, "Temp.mp3").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        assertEquals(1, lib.migrateFolders(listOf(tempTrack)))

        // Empty the folder playlist and remove its file from disk
        assertTrue(lib.removeSong("EmptyFolder", "Audio/EmptyFolder/Temp.mp3"))
        assertTrue(tempTrack.delete())
        // Non-empty folder playlist remains untouched, empty user playlist remains untouched
        val keepDir = File(root, "Audio/KeepFolder").apply { mkdirs() }
        val keepTrack = File(keepDir, "Keep.mp3").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        assertEquals(1, lib.migrateFolders(listOf(keepTrack)))
        assertTrue(lib.create("EmptyUser"))

        // Cannot manually delete a non-empty folder playlist, can manually delete empty folder playlist
        assertFalse(lib.deleteByName("KeepFolder"))

        assertEquals(1, lib.pruneEmptyFolderPlaylists(listOf(keepTrack)))
        val remainingNames = lib.readPlaylists().map { it.name }.toSet()
        assertEquals(setOf("KeepFolder", "EmptyUser"), remainingNames)

        // Manual deletion of an empty folder playlist also works
        val emptyFolder2 = File(root, "Audio/ManualEmpty").apply { mkdirs() }
        val temp2 = File(emptyFolder2, "Temp2.mp3").apply { writeBytes(byteArrayOf(7, 8)) }
        assertEquals(1, lib.migrateFolders(listOf(temp2)))
        assertTrue(lib.removeSong("ManualEmpty", "Audio/ManualEmpty/Temp2.mp3"))
        assertTrue(lib.deleteByName("ManualEmpty"))
        assertFalse("ManualEmpty" in lib.readPlaylists().map { it.name })
    }

    @Test
    fun unsortedAutoReceivesUnassignedSongsAndRemovesWhenAddedElsewhere() {
        val lib = SongLibrary(root)
        lib.ensureSongsDir()
        val a = File(root, "Songs/FreeSong.mp3").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val b = File(root, "Songs/SortedSong.mp3").apply { writeBytes(byteArrayOf(5, 6, 7, 8)) }

        assertTrue(lib.create("Favorites"))
        assertTrue(lib.addSong("Favorites", "Songs/SortedSong.mp3", "SortedSong", b.length()))

        assertTrue(lib.reconcileUnsorted(listOf(a, b)))
        val unsorted = lib.readPlaylists().first { SongLibrary.isUnsortedName(it.name) }
        assertEquals(listOf("Songs/FreeSong.mp3"), unsorted.songs.map { it.ref })

        // Unsorted cannot be renamed or deleted
        assertFalse(lib.rename("Unsorted", "Other"))
        assertFalse(lib.deleteByName("Unsorted"))

        // Adding a song from Unsorted into another playlist removes it from Unsorted automatically
        assertTrue(lib.addSong("Favorites", "Songs/FreeSong.mp3", "FreeSong", a.length()))
        val unsortedAfter = lib.readPlaylists().first { SongLibrary.isUnsortedName(it.name) }
        assertTrue(unsortedAfter.songs.isEmpty())

        // Removing a song from its last playlist moves it back into Unsorted
        assertTrue(lib.removeSong("Favorites", "Songs/FreeSong.mp3"))
        assertTrue(lib.ensureUnsortedStateForRef("Songs/FreeSong.mp3", "FreeSong", a.length()))
        val unsortedRestored = lib.readPlaylists().first { SongLibrary.isUnsortedName(it.name) }
        assertEquals(listOf("Songs/FreeSong.mp3"), unsortedRestored.songs.map { it.ref })
    }
}
