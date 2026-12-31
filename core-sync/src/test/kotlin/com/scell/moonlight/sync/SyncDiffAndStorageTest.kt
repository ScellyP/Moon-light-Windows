package com.scell.moonlight.sync

import com.scell.moonlight.library.SongLibrary
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncDiffAndStorageTest {

    @Test
    fun diffEngineSyncsPlaylistsAndMissingReferencedAudioWithoutDeletingAudio() {
        val pShared = playlistJson("pl-shared", "Shared", "2026-12-13T20:00:00+0000", "Songs/A.mp3")
        val pLocal = playlistJson("pl-local", "LocalOnly", "2026-12-13T20:00:00+0000", "Songs/L.mp3")
        val pPhone = playlistJson("pl-phone", "PhoneOnly", "2026-12-13T20:00:00+0000", "Songs/P.mp3")
        val pDelete = playlistJson("pl-delete", "ToDelete", "2026-12-13T19:00:00+0000", "Songs/D.mp3")

        val local = SyncManifest(
            deviceId = "pc-1",
            deviceName = "PC",
            generatedAtMs = 1000L,
            audioFiles = listOf(
                SyncAudioEntry("Songs/A.mp3", 10, 100L, "sha-a"),
                SyncAudioEntry("Songs/L.mp3", 20, 100L, "sha-l"),
                SyncAudioEntry("Songs/Unreferenced.mp3", 50, 100L, "sha-u"),
            ),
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
            audioFiles = listOf(
                SyncAudioEntry("Songs/A.mp3", 10, 100L, "sha-a"),
                SyncAudioEntry("Songs/P.mp3", 30, 100L, "sha-p"),
            ),
            playlists = listOf(
                SyncPlaylistEntry("pl-shared", "Shared", 1000L, "", "sha-shared", pShared),
                SyncPlaylistEntry("pl-phone", "PhoneOnly", 1000L, "", "sha-phone", pPhone),
            ),
            likes = listOf(SyncLikeEntry("Songs/P.mp3", 600L, title = "P")),
        )

        val firstPlan = SyncDiffEngine.computePlan(local, remote, baseline = null)
        assertEquals(listOf("pl-phone"), firstPlan.pullPlaylists.map { it.id })
        assertEquals(listOf("pl-local"), firstPlan.pushPlaylists.map { it.id })
        assertEquals(listOf("Songs/P.mp3"), firstPlan.pullAudio.map { it.ref })
        assertEquals(listOf("Songs/L.mp3"), firstPlan.pushAudio.map { it.ref })
        assertTrue(firstPlan.trashLocalAudioRefs.isEmpty())
        assertTrue(firstPlan.trashRemoteAudioRefs.isEmpty())
        assertTrue(firstPlan.mergedLikes.isEmpty())

        // Baseline had pl-shared + pl-delete; PC deleted pl-delete locally -> deletes playlist on peer, never audio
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
        assertTrue(secondPlan.trashRemoteAudioRefs.isEmpty())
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
    fun storageApplierValidatesAudioAndPlaylistsPreservesUpdatedAtAndIgnoresAudioDeletes() {
        val root = Files.createTempDirectory("moonlight-sync-storage-").toFile()
        val syncDir = Files.createTempDirectory("moonlight-sync-dir-").toFile()
        try {
            val applier = SyncStorageApplier(root)

            // Reject unsafe refs, non-audio extensions, and unsafe playlist IDs
            assertNull(applier.resolveSafeAudioFile("../outside.mp3"))
            assertNull(applier.resolveSafeAudioFile("Songs/script.bat"))
            assertNull(applier.resolveSafePlaylistFile("../evil"))
            assertNull(applier.resolveSafePlaylistFile("BAD_ID"))
            assertTrue(applier.saveSinglePlaylistJson("""{"id":"../evil","name":"Bad"}""").isFailure)

            // Install audio with SHA-256 verification
            val payload = "moonlight-audio-bytes".toByteArray()
            val goodSha = SyncAuthStore.sha256Hex(payload)
            val badUpload = applier.stageAndInstallAudio(
                ref = "Songs/Good.mp3",
                input = ByteArrayInputStream(payload),
                expectedSha256 = "0".repeat(64),
                expectedSize = payload.size.toLong(),
            )
            assertTrue(badUpload.isFailure)
            assertFalse(File(root, "Songs/Good.mp3").exists())

            val okUpload = applier.stageAndInstallAudio(
                ref = "Songs/Good.mp3",
                input = ByteArrayInputStream(payload),
                expectedSha256 = goodSha,
                expectedSize = payload.size.toLong(),
            )
            assertTrue(okUpload.isSuccess)
            val audioFile = File(root, "Songs/Good.mp3")
            assertTrue(audioFile.isFile)
            File(root, "Songs/Other.mp3").writeText("other-bytes")

            // Apply valid playlist JSON + ignore deleteAudioRefs / likes
            val plJson = playlistJson("pl-test", "Test", "2026-12-10T12:34:56+0000", "Songs/Good.mp3")
            val metaRes = applier.applyMetadata(
                SyncMetadataApplyRequest(
                    playlists = listOf(
                        SyncPlaylistEntry("pl-test", "Test", 1000L, "2026-12-10T12:34:56+0000", SyncAuthStore.sha256Hex(plJson), plJson),
                    ),
                    likes = listOf(SyncLikeEntry("Songs/Good.mp3", 1000L, title = "Good")),
                    deleteAudioRefs = listOf("Songs/Good.mp3"),
                ),
            )
            assertEquals(1, metaRes.appliedPlaylists)
            assertEquals(0, metaRes.trashedAudioFiles)
            assertTrue(audioFile.isFile)
            assertFalse(File(root, "favorites.txt").exists())

            val saved = SongLibrary(root).readPlaylists()
            assertEquals(1, saved.size)
            assertEquals("2026-12-10T12:34:56+0000", saved.first().updatedAt)

            // Manifest builder includes only playlists and referenced audio files
            val manifest = SyncManifestBuilder(root, syncDir).build(SyncDeviceInfo("pc-1", "PC"))
            assertEquals(listOf("Songs/Good.mp3"), manifest.audioFiles.map { it.ref })
            assertTrue(manifest.likes.isEmpty())
            assertEquals(1, manifest.playlists.size)
        } finally {
            root.deleteRecursively()
            syncDir.deleteRecursively()
        }
    }

    @Test
    fun deletedSongsAreRecordedAndNeverResentAfterFirstSync() {
        val root = Files.createTempDirectory("moonlight-sync-delsongs-").toFile()
        val syncDir = Files.createTempDirectory("moonlight-sync-delsongs-dir-").toFile()
        try {
            val lib = SongLibrary(root)
            val audioA = File(root, "Songs/A.mp3").apply { parentFile.mkdirs(); writeText("aaa") }
            val audioB = File(root, "Songs/B.mp3").apply { parentFile.mkdirs(); writeText("bbb") }

            val plJson = JSONObject()
                .put("format", "moonlight-playlist")
                .put("version", 1)
                .put("id", "pl-mix")
                .put("name", "Mix")
                .put("updatedAt", "2026-12-13T20:00:00+0000")
                .put(
                    "songs",
                    JSONArray()
                        .put(JSONObject().put("ref", "Songs/A.mp3").put("title", "A"))
                        .put(JSONObject().put("ref", "Songs/B.mp3").put("title", "B")),
                )
                .toString(2)
            assertTrue(lib.save(JSONObject(plJson), overwrite = true, preserveUpdatedAt = true))

            val builder = SyncManifestBuilder(root, syncDir)
            val stampBefore = builder.computeSyncStamp()

            // Recording deleted song removes it from playlists and updates manifest & syncStamp
            val applier = SyncStorageApplier(root)
            val delRes = applier.applyDeleted(
                SyncDeletedApplyRequest(
                    deletedSongs = listOf(
                        SyncDeletedSong("Songs/A.mp3", 5000L),
                        SyncDeletedSong("../evil.mp3", 5000L),
                    ),
                ),
            )
            assertEquals(1, delRes.recordedDeletedSongs)
            assertEquals(1, delRes.removedSongRefs)
            assertTrue(audioA.isFile) // audio files on PC disk are never deleted
            assertTrue(audioB.isFile)

            val savedPl = lib.readPlaylists().single()
            assertEquals(listOf("Songs/B.mp3"), savedPl.songs.map { it.ref })
            val manifestAfter = builder.build(SyncDeviceInfo("pc-1", "PC"))
            assertEquals(listOf("Songs/A.mp3"), manifestAfter.deletedSongs.map { it.ref })
            assertEquals(listOf("Songs/B.mp3"), manifestAfter.audioFiles.map { it.ref })
            assertTrue(builder.computeSyncStamp() != stampBefore)

            // Re-adding clears tombstone (even when song is already present in playlist)
            assertTrue(lib.addSong("Mix", "Songs/A.mp3", "A"))
            assertTrue(lib.readDeletedSongs().isEmpty())
            assertTrue(lib.recordDeletedSong("Songs/A.mp3", 6000L))
            assertTrue(lib.addSong("Mix", "Songs/A.mp3", "A"))
            assertTrue(lib.readDeletedSongs().isEmpty())

            // clearedDeletedSongs clears stale tombstones unless simultaneously re-deleted in the same request
            assertTrue(lib.recordDeletedSong("Songs/A.mp3", 7000L))
            assertTrue(lib.recordDeletedSong("Songs/B.mp3", 7000L))
            val clearRes = applier.applyDeleted(
                SyncDeletedApplyRequest(
                    deletedSongs = listOf(SyncDeletedSong("Songs/B.mp3", 8000L)),
                    clearedDeletedSongs = listOf("Songs/A.mp3", "Songs/B.mp3", "../evil.mp3"),
                ),
            )
            assertEquals(1, clearRes.clearedDeletedSongs)
            assertEquals(setOf("Songs/B.mp3"), lib.readDeletedSongs().keys)

            // Diff engine: on 1st sync (baseline == null) deletedSongs does NOT suppress transfers;
            // after 1st sync (baseline != null) deletedSongs suppresses both pullAudio and pushAudio.
            val local = SyncManifest(
                deviceId = "pc-1",
                deviceName = "PC",
                generatedAtMs = 1000L,
                audioFiles = listOf(
                    SyncAudioEntry("Songs/A.mp3", 10, 100L, "sha-a"),
                    SyncAudioEntry("Songs/B.mp3", 20, 100L, "sha-b"),
                ),
                playlists = listOf(SyncPlaylistEntry("pl-mix", "Mix", 1000L, "", "hash-1", plJson)),
                deletedSongs = listOf(SyncDeletedSong("Songs/A.mp3", 5000L)),
            )
            val remote = SyncManifest(
                deviceId = "android-1",
                deviceName = "Phone",
                generatedAtMs = 1000L,
                audioFiles = listOf(SyncAudioEntry("Songs/B.mp3", 20, 100L, "sha-b")),
                playlists = listOf(SyncPlaylistEntry("pl-mix", "Mix", 1000L, "", "hash-1", plJson)),
            )
            val firstPlan = SyncDiffEngine.computePlan(local, remote, baseline = null)
            assertEquals(listOf("Songs/A.mp3"), firstPlan.pushAudio.map { it.ref })

            val baseline = SyncDeviceBaseline(deviceId = "android-1", lastSyncAtMs = 900L, playlistHashesById = mapOf("pl-mix" to "hash-1"))
            val postFirstPlan = SyncDiffEngine.computePlan(local, remote, baseline = baseline)
            assertTrue(postFirstPlan.pushAudio.isEmpty())
            assertTrue(postFirstPlan.pullAudio.isEmpty())

            // Conflict merge excludes deleted song refs
            val merged = JSONObject(
                SyncDiffEngine.mergePlaylistJson(plJson, plJson, excludedRefs = setOf("Songs/A.mp3")),
            )
            val mergedRefs = (0 until merged.getJSONArray("songs").length()).map {
                merged.getJSONArray("songs").getJSONObject(it).getString("ref")
            }
            assertEquals(listOf("Songs/B.mp3"), mergedRefs)
        } finally {
            root.deleteRecursively()
            syncDir.deleteRecursively()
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
