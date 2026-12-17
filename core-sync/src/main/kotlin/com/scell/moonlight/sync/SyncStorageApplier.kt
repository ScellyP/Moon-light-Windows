package com.scell.moonlight.sync

import com.scell.moonlight.library.SongLibrary
import com.scell.moonlight.network.PodcastStore
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Safety-hardened storage applier for playlist JSON sync:
 * - Validates incoming playlist JSONs via [SongLibrary.sanitize] (ID regex + safe ref checks)
 * - Preserves incoming `updatedAt` timestamps so subsequent diffs stay accurate
 * - Snapshots overwritten playlists into .sync-backup/ before applying changes
 * - Soft-deletes playlists into playlists/.deleted/ tombstones
 */
class SyncStorageApplier(
    private val libraryRoot: File,
    @Suppress("unused") private val podcastStore: PodcastStore? = null,
) {
    companion object {
        private val ID_RE = Regex("^[a-z0-9][a-z0-9-]{0,79}$")
        private const val MAX_SNAPSHOTS = 10
    }

    private val stagingDir = File(libraryRoot, ".sync-staging")
    private val backupDir = File(libraryRoot, ".sync-backup")
    private val trashDir = File(libraryRoot, ".sync-trash")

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

    @Synchronized
    fun applyMetadata(req: SyncMetadataApplyRequest): SyncMetadataApplyResponse {
        if (req.playlists.isEmpty() && req.deletedPlaylistIds.isEmpty()) {
            cleanupMaintenance()
            return SyncMetadataApplyResponse()
        }

        val snap = snapshotMetadata()
        val library = SongLibrary(libraryRoot)
        val playlistsDir = File(libraryRoot, "playlists")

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
