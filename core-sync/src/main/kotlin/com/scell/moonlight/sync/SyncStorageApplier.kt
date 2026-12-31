package com.scell.moonlight.sync

import com.scell.moonlight.library.MoonlightRefs
import com.scell.moonlight.library.SongLibrary
import com.scell.moonlight.network.PodcastStore
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Safety-hardened storage applier for playlist JSON sync & missing referenced song transfers:
 * - Validates incoming playlist JSONs via [SongLibrary.sanitize] (ID regex + safe ref checks)
 * - Preserves incoming `updatedAt` timestamps so subsequent diffs stay accurate
 * - Streams incoming audio files into `.sync-staging/` with SHA-256 verification before atomic move
 * - Snapshots overwritten playlists into `.sync-backup/` before applying changes
 * - Never deletes or trashes audio files
 */
class SyncStorageApplier(
    private val libraryRoot: File,
    @Suppress("unused") private val podcastStore: PodcastStore? = null,
) {
    companion object {
        private val ALLOWED_AUDIO_ROOTS = setOf("Songs", "Audio", "ChapterSources", "Podcasts")
        private val ID_RE = Regex("^[a-z0-9][a-z0-9-]{0,79}$")
        private const val MAX_SNAPSHOTS = 10
    }

    private val stagingDir = File(libraryRoot, ".sync-staging")
    private val backupDir = File(libraryRoot, ".sync-backup")
    private val trashDir = File(libraryRoot, ".sync-trash")

    fun resolveSafeAudioFile(ref: String): File? {
        if (!MoonlightRefs.isSafeRef(ref)) return null
        val top = ref.substringBefore('/')
        if (top !in ALLOWED_AUDIO_ROOTS) return null
        val ext = ref.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext !in MoonlightRefs.AUDIO_EXTENSIONS) return null
        val rootSub = File(libraryRoot, top)
        val resolved = MoonlightRefs.refToFile(libraryRoot, ref) ?: return null
        val rootCanon = try { rootSub.canonicalFile } catch (_: Exception) { rootSub.absoluteFile }
        val fileCanon = try { resolved.canonicalFile } catch (_: Exception) { resolved.absoluteFile }
        if (!fileCanon.path.startsWith(rootCanon.path + File.separator)) return null
        return fileCanon
    }

    fun stageAndInstallAudio(
        ref: String,
        input: InputStream,
        expectedSha256: String?,
        expectedSize: Long?,
    ): Result<SyncUploadResult> {
        val target = resolveSafeAudioFile(ref)
            ?: return Result.failure(IllegalArgumentException("Unsafe or unsupported audio ref: $ref"))
        stagingDir.mkdirs()
        val part = File(stagingDir, "${UUID.randomUUID()}.part")
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            val buf = ByteArray(64 * 1024)
            part.outputStream().buffered().use { out ->
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > SyncProtocol.MAX_AUDIO_FILE_BYTES) {
                        throw IllegalStateException("Upload exceeded max allowed size (${SyncProtocol.MAX_AUDIO_FILE_BYTES} bytes)")
                    }
                    digest.update(buf, 0, read)
                    out.write(buf, 0, read)
                }
            }
            if (expectedSize != null && expectedSize > 0L && total != expectedSize) {
                throw IllegalStateException("Size mismatch for $ref: expected $expectedSize, got $total")
            }
            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (!expectedSha256.isNullOrBlank() && !SyncAuthStore.constantTimeEqualsHex(expectedSha256, actualSha)) {
                throw IllegalStateException("SHA-256 mismatch for $ref")
            }
            target.parentFile?.mkdirs()
            try {
                Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: Exception) {
                Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            Result.success(SyncUploadResult(ref = ref, sizeBytes = total, sha256 = actualSha, verified = true))
        } catch (e: Exception) {
            part.delete()
            Result.failure(e)
        }
    }

    fun resolveSafePlaylistFile(id: String): File? {
        if (!ID_RE.matches(id)) return null
        val playlistsDir = File(libraryRoot, "playlists")
        val target = File(playlistsDir, "$id.json")
        val rootCanon = try { playlistsDir.canonicalFile } catch (_: Exception) { playlistsDir.absoluteFile }
        val fileCanon = try { target.canonicalFile } catch (_: Exception) { target.absoluteFile }
        if (!fileCanon.path.startsWith(rootCanon.path + File.separator)) return null
        return fileCanon
    }

    fun readPlaylistJson(id: String): String? {
        val file = resolveSafePlaylistFile(id) ?: return null
        if (!file.isFile || file.length() !in 1..SyncProtocol.MAX_PLAYLIST_JSON_BYTES) return null
        return try {
            val raw = file.readText(Charsets.UTF_8)
            val obj = JSONObject(raw)
            if (obj.optString("id") == id && obj.optString("format") == SongLibrary.FORMAT) raw else null
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    fun saveSinglePlaylistJson(rawJson: String): Result<SyncPlaylistEntry> {
        val bytes = rawJson.toByteArray(Charsets.UTF_8).size
        if (bytes <= 0 || bytes > SyncProtocol.MAX_PLAYLIST_JSON_BYTES) {
            return Result.failure(IllegalArgumentException("Playlist JSON size out of bounds"))
        }
        return try {
            val obj = JSONObject(rawJson)
            val id = obj.optString("id")
            if (!ID_RE.matches(id)) {
                return Result.failure(IllegalArgumentException("Invalid playlist id"))
            }
            snapshotMetadata()
            val library = SongLibrary(libraryRoot)
            if (!library.save(obj, overwrite = true, preserveUpdatedAt = true)) {
                return Result.failure(IllegalArgumentException("Invalid playlist JSON payload"))
            }
            val savedRaw = readPlaylistJson(id) ?: obj.toString(2)
            val savedObj = JSONObject(savedRaw)
            val updatedIso = savedObj.optString("updatedAt")
            val updatedMs = SyncManifestBuilder.parseIsoTimestampMs(updatedIso)
                .takeIf { it > 0L } ?: (resolveSafePlaylistFile(id)?.lastModified() ?: System.currentTimeMillis())
            Result.success(
                SyncPlaylistEntry(
                    id = id,
                    name = savedObj.optString("name"),
                    updatedAtMs = updatedMs,
                    updatedAtIso = updatedIso,
                    sha256 = SyncAuthStore.sha256Hex(savedRaw),
                    rawJson = savedRaw,
                ),
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    @Synchronized
    fun snapshotMetadata(): File {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date())
        val snap = File(backupDir, stamp)
        snap.mkdirs()
        val plDir = File(libraryRoot, "playlists")
        if (plDir.isDirectory) {
            val outPl = File(snap, "playlists").apply { mkdirs() }
            plDir.listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".json")) {
                    try {
                        f.copyTo(File(outPl, f.name), overwrite = true)
                    } catch (_: Exception) {
                    }
                }
            }
        }
        pruneOldDirs(backupDir, MAX_SNAPSHOTS)
        return snap
    }

    /**
     * Records deleted-song tombstones and removes those refs from local playlists (and soft-deletes
     * any tombstoned playlists) before song transfers run. Audio files on disk are never deleted.
     */
    @Synchronized
    fun applyDeleted(req: SyncDeletedApplyRequest): SyncDeletedApplyResponse {
        if (req.deletedSongs.isEmpty() && req.deletedPlaylistIds.isEmpty() && req.clearedDeletedSongs.isEmpty()) {
            return SyncDeletedApplyResponse()
        }
        snapshotMetadata()
        val library = SongLibrary(libraryRoot)
        val playlistsDir = File(libraryRoot, "playlists")

        val validSongs = LinkedHashMap<String, Long>()
        for (item in req.deletedSongs) {
            if (!MoonlightRefs.isSafeRef(item.ref) || item.deletedAtMs <= 0L) continue
            val prev = validSongs[item.ref] ?: 0L
            if (item.deletedAtMs > prev) validSongs[item.ref] = item.deletedAtMs
        }
        val recordedSongs = library.recordDeletedSongs(validSongs)
        var removedRefs = 0
        for (ref in validSongs.keys) {
            if (library.removeSongEverywhere(ref, recordDeletion = false) > 0) {
                removedRefs++
            }
        }

        var clearedSongs = 0
        for (ref in req.clearedDeletedSongs) {
            if (!MoonlightRefs.isSafeRef(ref) || ref in validSongs) continue
            if (library.clearDeletedSong(ref)) clearedSongs++
        }

        var deletedPl = 0
        for (del in req.deletedPlaylistIds) {
            if (!ID_RE.matches(del.id)) continue
            val hadPlaylist = File(playlistsDir, "${del.id}.json").exists() ||
                File(playlistsDir, "${del.id}.json.bak").exists()
            if (hadPlaylist && library.softDeleteById(del.id)) deletedPl++
        }

        return SyncDeletedApplyResponse(
            recordedDeletedSongs = recordedSongs,
            removedSongRefs = removedRefs,
            deletedPlaylists = deletedPl,
            clearedDeletedSongs = clearedSongs,
        )
    }

    @Synchronized
    fun applyMetadata(req: SyncMetadataApplyRequest): SyncMetadataApplyResponse {
        if (req.playlists.isEmpty() && req.deletedPlaylistIds.isEmpty() && req.deletedSongs.isEmpty()) {
            cleanupMaintenance()
            return SyncMetadataApplyResponse()
        }

        val snap = snapshotMetadata()
        val library = SongLibrary(libraryRoot)
        val playlistsDir = File(libraryRoot, "playlists")

        val validSongs = LinkedHashMap<String, Long>()
        for (item in req.deletedSongs) {
            if (!MoonlightRefs.isSafeRef(item.ref) || item.deletedAtMs <= 0L) continue
            val prev = validSongs[item.ref] ?: 0L
            if (item.deletedAtMs > prev) validSongs[item.ref] = item.deletedAtMs
        }
        val recordedSongs = library.recordDeletedSongs(validSongs)

        var appliedPl = 0
        for (entry in req.playlists) {
            if (entry.rawJson.toByteArray(Charsets.UTF_8).size > SyncProtocol.MAX_PLAYLIST_JSON_BYTES) continue
            try {
                val obj = JSONObject(entry.rawJson)
                if (entry.id.isNotBlank() && obj.optString("id") != entry.id) continue
                if (library.save(obj, overwrite = true, preserveUpdatedAt = true)) appliedPl++
            } catch (_: Exception) {
            }
        }

        for (ref in validSongs.keys) {
            library.removeSongEverywhere(ref, recordDeletion = false)
        }

        var deletedPl = 0
        for (del in req.deletedPlaylistIds) {
            if (!ID_RE.matches(del.id)) continue
            val hadPlaylist = File(playlistsDir, "${del.id}.json").exists() ||
                File(playlistsDir, "${del.id}.json.bak").exists()
            if (hadPlaylist && library.softDeleteById(del.id)) deletedPl++
        }

        cleanupMaintenance()

        return SyncMetadataApplyResponse(
            appliedPlaylists = appliedPl,
            deletedPlaylists = deletedPl,
            trashedAudioFiles = 0,
            deletedSongsRecorded = recordedSongs,
            snapshotDir = snap.name,
        )
    }

    fun cleanupMaintenance(nowMs: Long = System.currentTimeMillis()) {
        val stalePartCutoff = nowMs - 24L * 3600L * 1000L
        stagingDir.listFiles()?.forEach { f ->
            if (f.isFile && f.lastModified() < stalePartCutoff) f.delete()
        }
        val trashCutoff = nowMs - SyncProtocol.TRASH_RETENTION_DAYS * 24L * 3600L * 1000L
        trashDir.listFiles()?.forEach { d ->
            if (d.isDirectory && d.lastModified() < trashCutoff) d.deleteRecursively()
        }
    }

    private fun pruneOldDirs(parent: File, keepCount: Int) {
        val dirs = parent.listFiles()?.filter { it.isDirectory }?.sortedByDescending { it.name } ?: return
        dirs.drop(keepCount).forEach { it.deleteRecursively() }
    }
}
