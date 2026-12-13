package com.scell.moonlight.sync

import com.scell.moonlight.library.SongLibrary
import com.scell.moonlight.library.SongMemory
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncDiffAndStorageTest {

    @Test
    fun diffEngineIsAdditiveOnFirstSyncAndPropagatesDeletionsAfterBaseline() {
        val local = SyncManifest(
            deviceId = "pc-1",
            deviceName = "PC",
            generatedAtMs = 1000L,
            audioFiles = listOf(
                SyncAudioEntry("Songs/A.mp3", 10, 100L, "sha-a"),
                SyncAudioEntry("Songs/LocalOnly.mp3", 20, 100L, "sha-l"),
            ),
            likes = listOf(SyncLikeEntry("Songs/A.mp3", 500L, title = "A")),
            recents = listOf(SyncRecentEntry("Songs/LocalOnly.mp3", 900L, title = "LocalOnly")),
        )
        val remote = SyncManifest(
            deviceId = "android-1",
            deviceName = "Phone",
            generatedAtMs = 1100L,
            audioFiles = listOf(
                SyncAudioEntry("Songs/A.mp3", 10, 100L, "sha-a"),
                SyncAudioEntry("Songs/PhoneOnly.mp3", 30, 100L, "sha-r"),
            ),
            likes = listOf(SyncLikeEntry("Songs/PhoneOnly.mp3", 600L, title = "PhoneOnly")),
            recents = listOf(SyncRecentEntry("Songs/PhoneOnly.mp3", 1000L, title = "PhoneOnly")),
        )

        val firstPlan = SyncDiffEngine.computePlan(local, remote, baseline = null)
        assertEquals(listOf("Songs/PhoneOnly.mp3"), firstPlan.pullAudio.map { it.ref })
        assertEquals(listOf("Songs/LocalOnly.mp3"), firstPlan.pushAudio.map { it.ref })
        assertTrue(firstPlan.trashLocalAudioRefs.isEmpty())
        assertTrue(firstPlan.trashRemoteAudioRefs.isEmpty())
        assertEquals(2, firstPlan.mergedLikes.size)
        assertEquals("Songs/PhoneOnly.mp3", firstPlan.mergedRecents.first().ref)

        // Now pretend both synced and baseline had A.mp3 + B.mp3, then PC deleted B.mp3
        val baseline = SyncDeviceBaseline(
            deviceId = "android-1",
            lastSyncAtMs = 1200L,
            audioHashesByRef = mapOf("Songs/A.mp3" to "sha-a", "Songs/B.mp3" to "sha-b"),
        )
        val localAfterDelete = local.copy(audioFiles = listOf(SyncAudioEntry("Songs/A.mp3", 10, 100L, "sha-a")))
        val remoteStillHasB = remote.copy(
            audioFiles = listOf(
                SyncAudioEntry("Songs/A.mp3", 10, 100L, "sha-a"),
                SyncAudioEntry("Songs/B.mp3", 15, 100L, "sha-b"),
            ),
        )
        val secondPlan = SyncDiffEngine.computePlan(localAfterDelete, remoteStillHasB, baseline)
        assertEquals(listOf("Songs/B.mp3"), secondPlan.trashRemoteAudioRefs)
        assertTrue(secondPlan.pullAudio.isEmpty())
    }

    @Test
    fun diffEngineDetectsPlaylistConflictsAndMergesLosslessly() {
        val pLocal = JSONObject()
            .put("format", "moonlight-playlist")
            .put("version", 1)
            .put("id", "pl-chill")
            .put("name", "Chill")
            .put("updatedAt", "2026-12-13T20:00:00+0000")
            .put("songs", JSONArray().put(JSONObject().put("ref", "Songs/One.mp3").put("title", "One")))
            .toString(2)
        val pRemote = JSONObject()
            .put("format", "moonlight-playlist")
            .put("version", 1)
            .put("id", "pl-chill")
            .put("name", "Chill")
            .put("updatedAt", "2026-12-13T20:05:00+0000")
            .put("songs", JSONArray().put(JSONObject().put("ref", "Songs/Two.mp3").put("title", "Two")))
            .toString(2)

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
    fun storageApplierRejectsTraversalAndVerifiesSha256AndSnapshots() {
        val root = Files.createTempDirectory("moonlight-sync-storage-").toFile()
        try {
            val applier = SyncStorageApplier(root)

            // Reject unsafe refs and non-audio extensions
            assertNull(applier.resolveSafeAudioFile("../outside.mp3"))
            assertNull(applier.resolveSafeAudioFile("Songs/../../evil.mp3"))
            assertNull(applier.resolveSafeAudioFile("tools/yt-dlp.exe"))
            assertNull(applier.resolveSafeAudioFile("Songs/script.bat"))
            assertNotNull(applier.resolveSafeAudioFile("Songs/Sub/Track.mp3"))

            val payload = "moonlight-audio-bytes".toByteArray()
            val goodSha = SyncAuthStore.sha256Hex(payload)

            // Reject mismatched SHA-256 and leave no partial file in Songs/
            val badUpload = applier.stageAndInstallAudio(
                ref = "Songs/Good.mp3",
                input = ByteArrayInputStream(payload),
                expectedSha256 = "0000000000000000000000000000000000000000000000000000000000000000",
                expectedSize = payload.size.toLong(),
            )
            assertTrue(badUpload.isFailure)
            assertFalse(File(root, "Songs/Good.mp3").exists())

            // Valid upload installs atomically
            val okUpload = applier.stageAndInstallAudio(
                ref = "Songs/Good.mp3",
                input = ByteArrayInputStream(payload),
                expectedSha256 = goodSha,
                expectedSize = payload.size.toLong(),
            )
            assertTrue(okUpload.isSuccess)
            assertTrue(File(root, "Songs/Good.mp3").isFile)

            // Apply metadata creates backup snapshot + moves trashed file into .sync-trash instead of deleting
            val plJson = JSONObject()
                .put("format", "moonlight-playlist")
                .put("version", 1)
                .put("id", "pl-test")
                .put("name", "Test")
                .put("songs", JSONArray().put(JSONObject().put("ref", "Songs/Good.mp3").put("title", "Good")))
                .toString(2)
            val metaRes = applier.applyMetadata(
                SyncMetadataApplyRequest(
                    playlists = listOf(SyncPlaylistEntry("pl-test", "Test", 1000L, "", SyncAuthStore.sha256Hex(plJson), plJson)),
                    likes = listOf(SyncLikeEntry("Songs/Good.mp3", 1000L, title = "Good")),
                    deleteAudioRefs = listOf("Songs/Good.mp3"),
                ),
            )
            assertEquals(1, metaRes.appliedPlaylists)
            assertEquals(1, metaRes.trashedAudioFiles)
            assertFalse(File(root, "Songs/Good.mp3").exists())
            assertTrue(File(root, ".sync-backup/${metaRes.snapshotDir}").isDirectory)
            assertTrue(File(root, ".sync-trash").walkTopDown().any { it.isFile && it.name == "Good.mp3" })
            assertEquals(1, SongLibrary(root).readPlaylists().size)
            val mem = SongMemory(root).apply { load() }
            assertEquals(listOf("Songs/Good.mp3"), mem.likedRefs.value)
        } finally {
            root.deleteRecursively()
        }
    }
}
