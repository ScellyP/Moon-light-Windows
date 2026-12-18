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

    @Test
    fun keepsEditsWhenFileIsRenamedOrMoved() {
        val original = File(root, "Songs/old_name.mp3").apply {
            parentFile.mkdirs()
            writeBytes(ByteArray(512) { (it % 251).toByte() })
        }
        val editsFile = File(root, "song-edits.json")
        val edits = SongEdits(editsFile)
        assertTrue(edits.set(original, "Starlight", "Luna", "Night Sky"))

        val moved = File(root, "Audio/Favorites/Starlight (Live).mp3").apply {
            parentFile.mkdirs()
            writeBytes(original.readBytes())
        }
        assertTrue(original.delete())

        val reloaded = SongEdits(editsFile)
        val afterMove = reloaded.get(moved)
        assertNotNull(afterMove)
        assertEquals("Starlight", afterMove.title)
        assertEquals("Luna", afterMove.artist)
        assertEquals("Night Sky", afterMove.album)

        // Placing an unrelated song at the old path must not inherit the moved song's edits.
        val unrelated = File(root, "Songs/old_name.mp3").apply {
            writeBytes(ByteArray(512) { 7 })
        }
        assertNull(SongEdits(editsFile).get(unrelated))
    }

    @Test
    fun keepsEditsWhenFileIsReplacedInPlaceOrFormatChanged() {
        val song = File(root, "Songs/Track.mp3").apply {
            parentFile.mkdirs()
            writeBytes(ByteArray(400) { 1 })
        }
        val editsFile = File(root, "song-edits.json")
        assertTrue(SongEdits(editsFile).set(song, "Custom Title", "Custom Artist", "Custom Album"))

        // Replace in place with different bytes and size (e.g. re-encode / trim).
        song.writeBytes(ByteArray(750) { 2 })
        val afterReplace = SongEdits(editsFile).get(song)
        assertNotNull(afterReplace)
        assertEquals("Custom Title", afterReplace.title)

        // Renaming after replacement should still match the updated hash.
        val renamed = File(root, "Songs/Track (HQ).mp3")
        assertTrue(song.renameTo(renamed))
        val afterRename = SongEdits(editsFile).get(renamed)
        assertNotNull(afterRename)
        assertEquals("Custom Title", afterRename.title)

        // Replacing with another audio format at the same stem should also preserve edits.
        val flac = File(root, "Songs/Track (HQ).flac").apply { writeBytes(ByteArray(1200) { 3 }) }
        assertTrue(renamed.delete())
        val afterFormatSwap = SongEdits(editsFile).get(flac)
        assertNotNull(afterFormatSwap)
        assertEquals("Custom Title", afterFormatSwap.title)
    }

    @Test
    fun distinguishesSameFilenameAndSizeInDifferentFolders() {
        val a = File(root, "Audio/AlbumA/Intro.mp3").apply {
            parentFile.mkdirs()
            writeBytes(ByteArray(400) { 1 })
        }
        val b = File(root, "Audio/AlbumB/Intro.mp3").apply {
            parentFile.mkdirs()
            writeBytes(ByteArray(400) { 2 })
        }
        val editsFile = File(root, "song-edits.json")
        val edits = SongEdits(editsFile)
        assertTrue(edits.set(a, "Intro A", "Artist A", "Album A"))

        assertNull(SongEdits(editsFile).get(b))

        assertTrue(SongEdits(editsFile).set(b, "Intro B", "Artist B", "Album B"))
        val reloaded = SongEdits(editsFile)
        assertEquals("Intro A", reloaded.get(a)?.title)
        assertEquals("Intro B", reloaded.get(b)?.title)
    }

    @Test
    fun migratesLegacyEntryWithoutRefOrHashOnScanAndClearWorksAfterDelete() {
        val song = File(root, "Songs/Legacy.mp3").apply {
            parentFile.mkdirs()
            writeBytes(ByteArray(400) { 9 })
        }
        val editsFile = File(root, "song-edits.json")
        editsFile.writeText("""{"v":1,"edits":{"legacy.mp3|400":{"title":"Legacy Edit","artist":"Old"}}}""")

        val edits = SongEdits(editsFile)
        val resolved = edits.resolveBatch(listOf(SongEdits.FileIdentity(song, "Songs/Legacy.mp3", SongEdits.sha256Of(song))))
        assertEquals("Legacy Edit", resolved[song]?.title)

        // Now rename after batch migration -> edit stays attached.
        val renamed = File(root, "Songs/Legacy Renamed.mp3")
        assertTrue(song.renameTo(renamed))
        assertEquals("Legacy Edit", SongEdits(editsFile).get(renamed)?.title)

        // Clear after file is deleted -> removes entry cleanly.
        val preKey = SongEdits.keyFor(renamed)
        assertTrue(renamed.delete())
        assertTrue(SongEdits(editsFile).clear(renamed, fallbackLegacyKey = preKey))
        assertTrue(SongEdits(editsFile).allKeys().isEmpty())
    }
}
