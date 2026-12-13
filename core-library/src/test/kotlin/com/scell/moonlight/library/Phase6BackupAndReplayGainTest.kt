package com.scell.moonlight.library

import com.scell.moonlight.model.AppSettings
import com.scell.moonlight.model.Playlist
import com.scell.moonlight.model.PlaylistSong
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Phase6BackupAndReplayGainTest {

    private fun txxxFrame(desc: String, value: String): ByteArray {
        val payload = ByteArrayOutputStream().apply {
            write(0) // ISO-8859-1
            write(desc.toByteArray(Charsets.ISO_8859_1))
            write(0)
            write(value.toByteArray(Charsets.ISO_8859_1))
        }.toByteArray()
        val sz = payload.size
        return ByteArrayOutputStream().apply {
            write("TXXX".toByteArray(Charsets.ISO_8859_1))
            write((sz shr 24) and 0xFF); write((sz shr 16) and 0xFF); write((sz shr 8) and 0xFF); write(sz and 0xFF)
            write(0); write(0)
            write(payload)
        }.toByteArray()
    }

    @Test
    fun replayGainReaderParsesId3TxxxAndR128() {
        assertEquals(-6.5, ReplayGainReader.parseGainDb("-6,50 dB"))
        assertEquals(5.0, ReplayGainReader.parseR128("0")) // 0 / 256 + 5 = +5 dB
        assertEquals(0.985, ReplayGainReader.parsePeak("0.985"))
        assertNull(ReplayGainReader.parseGainDb("999.0 dB"))

        val dir = Files.createTempDirectory("moonlight-rg").toFile()
        try {
            val mp3 = File(dir, "rg.mp3")
            val f1 = txxxFrame("REPLAYGAIN_TRACK_GAIN", "-5.25 dB")
            val f2 = txxxFrame("REPLAYGAIN_TRACK_PEAK", "0.912")
            val bodySize = f1.size + f2.size
            val out = ByteArrayOutputStream().apply {
                write("ID3".toByteArray(Charsets.ISO_8859_1))
                write(3); write(0); write(0)
                write((bodySize shr 21) and 0x7F)
                write((bodySize shr 14) and 0x7F)
                write((bodySize shr 7) and 0x7F)
                write(bodySize and 0x7F)
                write(f1); write(f2)
                write(ByteArray(32))
            }.toByteArray()
            mp3.writeBytes(out)

            val tags = ReplayGainReader.read(mp3)
            assertEquals(-5.25, tags.trackGainDb)
            assertEquals(0.912, tags.trackPeak)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun settingsMirrorSkipsPrivateKeysAndPreservesAndroidTypes() {
        val dir = Files.createTempDirectory("moonlight-mirror").toFile()
        try {
            val settings = AppSettings(
                libraryRoot = dir.absolutePath,
                userName = "Chirag",
                coverTint = true,
                starPattern = "constellation",
                crossfadeSeconds = 6,
                gainMode = "album",
                loudLevel = "quiet",
                syncYtm = true, // private: must never be written
            )
            val written = SettingsMirror.write(
                dir,
                settings,
                listOf(SettingsMirror.ChannelEntry("UC123", "Test Cast", auto = true, keep = 5, speed = 1.5)),
            )
            assertNotNull(written)
            val raw = written.readText(Charsets.UTF_8)
            assertFalse(raw.contains("syncYtm", ignoreCase = true))

            val snap = SettingsMirror.read(dir, AppSettings(libraryRoot = dir.absolutePath))
            assertNotNull(snap)
            assertEquals("Chirag", snap.updated.userName)
            assertEquals("constellation", snap.updated.starPattern)
            assertEquals("album", snap.updated.gainMode)
            assertEquals("quiet", snap.updated.loudLevel)
            assertFalse(snap.updated.syncYtm)
            assertEquals(1, snap.channels.size)
            assertEquals(1.5, snap.channels[0].speed)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun backupCreateAndRestoreProtectsAgainstPathTraversal() {
        val srcRoot = Files.createTempDirectory("moonlight-bak-src").toFile()
        val dstRoot = Files.createTempDirectory("moonlight-bak-dst").toFile()
        try {
            File(srcRoot, "Songs").mkdirs()
            File(srcRoot, "Songs/Star.mp3").writeBytes(byteArrayOf(10, 20, 30))
            File(srcRoot, "playlists").mkdirs()
            File(srcRoot, "playlists/p1.json").writeText("""{"name":"Night"}""", Charsets.UTF_8)
            File(srcRoot, "favorites.txt").writeText("Songs/Star.mp3\n", Charsets.UTF_8)
            val zip = File(srcRoot.parentFile, "test-moonlight-backup.zip")

            val res = BackupManager.createBackup(srcRoot, zip).getOrThrow()
            assertEquals(1, res.songCount)
            assertEquals(1, res.playlistCount)

            val restored = BackupManager.restoreBackup(zip, dstRoot).getOrThrow()
            assertEquals(1, restored.songCount)
            assertEquals(1, restored.playlistCount)
            assertTrue(File(dstRoot, "Songs/Star.mp3").isFile)
            assertTrue(File(dstRoot, "playlists/p1.json").isFile)
            assertTrue(File(dstRoot, "favorites.txt").isFile)

            // Craft malicious traversal zip
            val badZip = File(srcRoot.parentFile, "bad.zip")
            ZipOutputStream(badZip.outputStream()).use { z ->
                z.putNextEntry(ZipEntry("songs/../../evil.txt"))
                z.write("bad".toByteArray())
                z.closeEntry()
            }
            BackupManager.restoreBackup(badZip, dstRoot).getOrThrow()
            assertFalse(File(dstRoot.parentFile, "evil.txt").exists())
            zip.delete()
            badZip.delete()
        } finally {
            srcRoot.deleteRecursively()
            dstRoot.deleteRecursively()
        }
    }

    @Test
    fun sharePlaylistZipPacksTracksAndManifestIntoDownloads() {
        val root = Files.createTempDirectory("moonlight-share-root").toFile()
        val downloads = Files.createTempDirectory("moonlight-share-dl").toFile()
        try {
            val songsDir = File(root, "Songs").apply { mkdirs() }
            val track1 = File(songsDir, "One.mp3").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            val track2 = File(songsDir, "Two.mp3").apply { writeBytes(byteArrayOf(5, 6, 7, 8)) }
            val lib = SongLibrary(root)
            assertTrue(lib.create("Chill Mix"))
            assertTrue(lib.addSong("Chill Mix", "Songs/One.mp3", "One", track1.length()))
            assertTrue(lib.addSong("Chill Mix", "Songs/Two.mp3", "Two", track2.length()))
            val pl: Playlist = lib.readPlaylists().single()

            val res = BackupManager.sharePlaylistZip(root, pl, downloads).getOrThrow()
            assertEquals("Chill Mix", res.playlistName)
            assertEquals(2, res.songCount)
            assertTrue(res.archive.isFile)
            assertEquals("Chill Mix.zip", res.archive.name)
            assertEquals(downloads.canonicalPath, res.archive.parentFile.canonicalPath)

            // Second export avoids overwriting existing file
            val res2 = BackupManager.sharePlaylistZip(root, pl, downloads).getOrThrow()
            assertEquals("Chill Mix (2).zip", res2.archive.name)
        } finally {
            root.deleteRecursively()
            downloads.deleteRecursively()
        }
    }
}
