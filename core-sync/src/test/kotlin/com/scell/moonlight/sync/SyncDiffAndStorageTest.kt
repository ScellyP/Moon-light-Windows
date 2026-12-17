package com.scell.moonlight.sync

import com.scell.moonlight.library.SongLibrary
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncDiffAndStorageTest {

    @Test
    fun diffEngineSyncsPlaylistsOnlyAndPropagatesDeletionsAfterBaseline() {
        val pShared = playlistJson("pl-shared", "Shared", "2026-12-13T20:00:00+0000", "Songs/A.mp3")
        val pLocal = playlistJson("pl-local", "LocalOnly", "2026-12-13T20:00:00+0000", "Songs/L.mp3")
        val pPhone = playlistJson("pl-phone", "PhoneOnly", "2026-12-13T20:00:00+0000", "Songs/P.mp3")
        val pDelete = playlistJson("pl-delete", "ToDelete", "2026-12-13T19:00:00+0000", "Songs/D.mp3")

        val local = SyncManifest(
            deviceId = "pc-1",
            deviceName = "PC",
            generatedAtMs = 1000L,
            audioFiles = listOf(SyncAudioEntry("Songs/LocalOnly.mp3", 20, 100L, "sha-l")),
            playlists = listOf(
                SyncPlaylistEntry("pl-shared", "Shared", 1000L, "", "sha-shared", pShared),
                SyncPlaylistEntry("pl-local", "LocalOnly", 1000L, "", "sha-local", pLocal),
            ),
            likes = listOf(SyncLikeEntry("Songs/A.mp3", 500L, title = "A")),
        )
        val remote = SyncManifest(
            deviceId = "android-1",
            deviceName = "Phone",
            generatedAtMs = 1100L,
            audioFiles = listOf(SyncAudioEntry("Songs/PhoneOnly.mp3", 30, 100L, "sha-r")),
            playlists = listOf(
                SyncPlaylistEntry("pl-shared", "Shared", 1000L, "", "sha-shared", pShared),
                SyncPlaylistEntry("pl-phone", "PhoneOnly", 1000L, "", "sha-phone", pPhone),
            ),
            likes = listOf(SyncLikeEntry("Songs/PhoneOnly.mp3", 600L, title = "PhoneOnly")),
        )

        val firstPlan = SyncDiffEngine.computePlan(local, remote, baseline = null)
        assertEquals(listOf("pl-phone"), firstPlan.pullPlaylists.map { it.id })
        assertEquals(listOf("pl-local"), firstPlan.pushPlaylists.map { it.id })
        assertTrue(firstPlan.pullAudio.isEmpty())
        assertTrue(firstPlan.pushAudio.isEmpty())
        assertTrue(firstPlan.mergedLikes.isEmpty())
        assertTrue(firstPlan.deleteLocalPlaylists.isEmpty())
        assertTrue(firstPlan.deleteRemotePlaylists.isEmpty())

        // Baseline had pl-shared + pl-delete; PC deleted pl-delete locally
        val baseline = SyncDeviceBaseline(
            deviceId = "android-1",
            lastSyncAtMs = 1200L,
            playlistHashesById = mapOf("pl-shared" to "sha-shared", "pl-delete" to "sha-del"),
        )
        val remoteStillHasDelete = remote.copy(
            playlists = listOf(
                SyncPlaylistEntry("pl-shared", "Shared", 1000L, "", "sha-shared", pShared),
                SyncPlaylistEntry("pl-delete", "ToDelete", 900L, "", "sha-del", pDelete),
            ),
        )
        val secondPlan = SyncDiffEngine.computePlan(local, remoteStillHasDelete, baseline)
        assertEquals(listOf("pl-delete"), secondPlan.deleteRemotePlaylists.map { it.id })
        assertTrue(secondPlan.pullPlaylists.isEmpty())
    }

    @Test
    fun diffEngineDetectsPlaylistConflictsAndMergesLosslessly() {
        val pLocal = playlistJson("pl-chill", "Chill", "2026-12-13T20:00:00+0000", "Songs/One.mp3")
        val pRemote = playlistJson("pl-chill", "Chill", "2026-12-13T20:05:00+0000", "Songs/Two.mp3")

        val local = SyncManifest(
            deviceId = "pc-1",
            deviceName = "PC",
            generatedAtMs = 1000L,
            playlists = listOf(SyncPlaylistEntry("pl-chill", "Chill", 1000L, "", "hash-l", pLocal)),
        )
        val remote = SyncManifest(
            deviceId = "android-1",
            deviceName = "Phone",
            generatedAtMs = 2000L,
            playlists = listOf(SyncPlaylistEntry("pl-chill", "Chill", 2000L, "", "hash-r", pRemote)),
        )
        val baseline = SyncDeviceBaseline(
            deviceId = "android-1",
            lastSyncAtMs = 500L,
            playlistHashesById = mapOf("pl-chill" to "hash-base"),
        )

        val plan = SyncDiffEngine.computePlan(local, remote, baseline)
        assertEquals(1, plan.conflicts.size)
        assertEquals(SyncConflictKind.PLAYLIST, plan.conflicts.first().kind)

        val merged = JSONObject(SyncDiffEngine.mergePlaylistJson(pLocal, pRemote))
        val refs = (0 until merged.getJSONArray("songs").length()).map {
            merged.getJSONArray("songs").getJSONObject(it).getString("ref")
        }
        assertEquals(listOf("Songs/One.mp3", "Songs/Two.mp3"), refs)
    }

    @Test
    fun storageApplierValidatesPlaylistIdsPreservesUpdatedAtAndIgnoresAudioDeletes() {
        val root = Files.createTempDirectory("moonlight-sync-storage-").toFile()
        try {
            val songsDir = File(root, "Songs").apply { mkdirs() }
            val audioFile = File(songsDir, "KeepMe.mp3").apply { writeText("audio-bytes") }
            val applier = SyncStorageApplier(root)

            // Reject unsafe playlist IDs
            assertNull(applier.resolveSafePlaylistFile("../evil"))
            assertNull(applier.resolveSafePlaylistFile("BAD_ID"))
            assertTrue(applier.saveSinglePlaylistJson("""{"id":"../evil","name":"Bad"}""").isFailure)

            // Apply valid playlist JSON + ignore deleteAudioRefs / likes
            val plJson = playlistJson("pl-test", "Test", "2026-12-10T12:34:56+0000", "Songs/KeepMe.mp3")
            val metaRes = applier.applyMetadata(
                SyncMetadataApplyRequest(
                    playlists = listOf(
                        SyncPlaylistEntry("pl-test", "Test", 1000L, "2026-12-10T12:34:56+0000", SyncAuthStore.sha256Hex(plJson), plJson),
                    ),
                    likes = listOf(SyncLikeEntry("Songs/KeepMe.mp3", 1000L, title = "KeepMe")),
                    deleteAudioRefs = listOf("Songs/KeepMe.mp3"),
                ),
            )
            assertEquals(1, metaRes.appliedPlaylists)
            assertEquals(0, metaRes.trashedAudioFiles)
            assertTrue(audioFile.isFile)
            assertFalse(File(root, "favorites.txt").exists())
            assertTrue(File(root, ".sync-backup/${metaRes.snapshotDir}").isDirectory)

            val saved = SongLibrary(root).readPlaylists()
            assertEquals(1, saved.size)
            assertEquals("2026-12-10T12:34:56+0000", saved.first().updatedAt)

            // Manifest builder includes only playlists and skips audioFiles/likes
            val manifest = SyncManifestBuilder(root).build(SyncDeviceInfo("pc-1", "PC"))
            assertTrue(manifest.audioFiles.isEmpty())
            assertTrue(manifest.likes.isEmpty())
            assertEquals(1, manifest.playlists.size)
            assertEquals("pl-test", manifest.playlists.first().id)

            // Soft-deleting creates tombstone and removes active playlist
            val delRes = applier.applyMetadata(
                SyncMetadataApplyRequest(
                    deletedPlaylistIds = listOf(SyncDeletedPlaylist("pl-test", 2000L)),
                ),
            )
            assertEquals(1, delRes.deletedPlaylists)
            assertTrue(SongLibrary(root).readPlaylists().isEmpty())

            val manifestAfterDel = SyncManifestBuilder(root).build(SyncDeviceInfo("pc-1", "PC"))
            assertTrue(manifestAfterDel.playlists.isEmpty())
            assertEquals(listOf("pl-test"), manifestAfterDel.deletedPlaylists.map { it.id })
        } finally {
            root.deleteRecursively()
        }
    }

    private fun playlistJson(id: String, name: String, updatedAt: String, ref: String): String =
        JSONObject()
            .put("format", "moonlight-playlist")
            .put("version", 1)
            .put("id", id)
            .put("name", name)
            .put("updatedAt", updatedAt)
            .put("songs", JSONArray().put(JSONObject().put("ref", ref).put("title", ref.substringAfterLast('/'))))
            .toString(2)
}
