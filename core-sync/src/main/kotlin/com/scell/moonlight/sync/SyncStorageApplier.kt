package com.scell.moonlight.sync

import com.scell.moonlight.library.MoonlightRefs
import com.scell.moonlight.library.SettingsMirror
import com.scell.moonlight.library.SongEdits
import com.scell.moonlight.library.SongLibrary
import com.scell.moonlight.library.SongMemory
import com.scell.moonlight.network.PodcastStore
import org.json.JSONArray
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
 * Safety-hardened storage applier for incoming sync files & metadata:
 * - Enforces canonical ref traversal checks and allowed directory roots
 * - Streams uploads into .sync-staging/ with SHA-256 verification before atomic move
 * - Takes pre-sync metadata snapshots into .sync-backup/
 * - Moves deleted audio files to .sync-trash/ instead of permanent delete
 */
class SyncStorageApplier(
    private val libraryRoot: File,
    private val podcastStore: PodcastStore? = null,
) {
    companion object {
        private val ALLOWED_AUDIO_ROOTS = setOf("Songs", "Audio", "ChapterSources", "Podcasts")
        private val COVER_NAME_RE = Regex("^[a-zA-Z0-9._-]{1,120}\\.(jpg|jpeg|png|webp)$", RegexOption.IGNORE_CASE)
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

    fun resolveSafeCoverFile(fileName: String): File? {
        if (!COVER_NAME_RE.matches(fileName)) return null
        val coversDir = File(libraryRoot, "playlist-covers")
        val target = File(coversDir, fileName)
        val rootCanon = try { coversDir.canonicalFile } catch (_: Exception) { coversDir.absoluteFile }
        val fileCanon = try { target.canonicalFile } catch (_: Exception) { target.absoluteFile }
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
        return stageAndInstall(
            target = target,
            ref = ref,
            input = input,
            maxBytes = SyncProtocol.MAX_AUDIO_FILE_BYTES,
            expectedSha256 = expectedSha256,
            expectedSize = expectedSize,
        )
    }

    fun stageAndInstallCover(
        fileName: String,
        input: InputStream,
        expectedSha256: String?,
    ): Result<SyncUploadResult> {
        val target = resolveSafeCoverFile(fileName)
            ?: return Result.failure(IllegalArgumentException("Unsafe cover filename: $fileName"))
        return stageAndInstall(
            target = target,
            ref = "playlist-covers/$fileName",
            input = input,
            maxBytes = SyncProtocol.MAX_COVER_BYTES,
            expectedSha256 = expectedSha256,
            expectedSize = null,
        )
    }

    private fun stageAndInstall(
        target: File,
        ref: String,
        input: InputStream,
        maxBytes: Long,
        expectedSha256: String?,
        expectedSize: Long?,
    ): Result<SyncUploadResult> {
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
                    if (total > maxBytes) {
                        throw IllegalStateException("Upload exceeded max allowed size ($maxBytes bytes)")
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

    @Synchronized
    fun snapshotMetadata(): File {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date())
        val snap = File(backupDir, stamp)
        snap.mkdirs()
        for (name in listOf("favorites.txt", "recents.txt", "song-edits.json", SettingsMirror.FILE_NAME)) {
            val f = File(libraryRoot, name)
            if (f.isFile) {
                try {
                    f.copyTo(File(snap, name), overwrite = true)
                } catch (_: Exception) {
                }
            }
        }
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
    fun trashAudioFile(ref: String): Boolean {
        val source = resolveSafeAudioFile(ref) ?: return false
        if (!source.isFile) return false
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val dest = MoonlightRefs.refToFile(File(trashDir, stamp), ref) ?: return false
        dest.parentFile?.mkdirs()
        return try {
            Files.move(source.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
            true
        } catch (_: Exception) {
            false
        }
    }

    @Synchronized
    fun applyMetadata(req: SyncMetadataApplyRequest): SyncMetadataApplyResponse {
        val snap = snapshotMetadata()
        val library = SongLibrary(libraryRoot)

        var appliedPl = 0
        for (entry in req.playlists) {
            if (entry.rawJson.toByteArray(Charsets.UTF_8).size > SyncProtocol.MAX_PLAYLIST_JSON_BYTES) continue
            try {
                val obj = JSONObject(entry.rawJson)
                if (library.save(obj, overwrite = true)) appliedPl++
            } catch (_: Exception) {
            }
        }

        var deletedPl = 0
        for (del in req.deletedPlaylistIds) {
            if (library.softDeleteById(del.id)) deletedPl++
        }

        if (req.likes != null || req.recents != null) {
            val memory = SongMemory(libraryRoot).apply { load() }
            val likeRows = (req.likes ?: memory.likedRefs.value.map { ref ->
                val d = memory.detailsFor(ref)
                SyncLikeEntry(
                    ref = ref,
                    likedAtMs = memory.likedAtMs(ref).takeIf { it > 0L } ?: d?.t ?: 0L,
                    title = d?.title.orEmpty(),
                    artist = d?.artist.orEmpty(),
                    album = d?.album.orEmpty(),
                    playlist = d?.playlist.orEmpty(),
                    length = d?.length.orEmpty(),
                )
            }).map {
                it.ref to SongMemory.Row(it.likedAtMs, it.title, it.artist, it.album, it.playlist, it.length)
            }
            val recentRows = (req.recents ?: memory.recentRefs.value.map { ref ->
                val d = memory.detailsFor(ref)
                SyncRecentEntry(
                    ref = ref,
                    playedAtMs = memory.lastPlayedAt(ref).takeIf { it > 0L } ?: d?.t ?: 0L,
                    title = d?.title.orEmpty(),
                    artist = d?.artist.orEmpty(),
                    album = d?.album.orEmpty(),
                    playlist = d?.playlist.orEmpty(),
                    length = d?.length.orEmpty(),
                )
            }).map {
                it.ref to SongMemory.Row(it.playedAtMs, it.title, it.artist, it.album, it.playlist, it.length)
            }
            memory.replaceFromSync(likeRows, recentRows)
        }

        req.songEdits?.let { entries ->
            val edits = SongEdits(File(libraryRoot, "song-edits.json"))
            val map = LinkedHashMap<String, SongEdits.Edit>()
            for (e in entries) {
                map[e.key] = SongEdits.Edit(title = e.title, artist = e.artist, album = e.album)
            }
            edits.replaceAll(map)
        }

        req.settingsJson?.let { raw ->
            if (raw.toByteArray(Charsets.UTF_8).size <= SyncProtocol.MAX_METADATA_JSON_BYTES) {
                writeSanitizedComposeSettings(raw)
            }
        }

        req.podcastChannels?.let { channels ->
            val store = podcastStore ?: return@let
            for (ch in channels) {
                val progMap = ch.progress.associate { it.videoId to (it.positionSec to it.finished) }
                store.mergeFromSync(
                    incomingId = ch.id,
                    incomingName = ch.name,
                    auto = ch.auto,
                    wifiOnly = ch.wifiOnly,
                    keep = ch.keep,
                    speed = ch.speed,
                    seen = ch.seen,
                    listened = ch.listened,
                    episodeProgress = progMap,
                )
            }
        }

        var trashed = 0
        for (ref in req.deleteAudioRefs) {
            if (trashAudioFile(ref)) trashed++
        }

        cleanupMaintenance()

        return SyncMetadataApplyResponse(
            appliedPlaylists = appliedPl,
            deletedPlaylists = deletedPl,
            trashedAudioFiles = trashed,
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

    private fun writeSanitizedComposeSettings(raw: String) {
        try {
            val root = JSONObject(raw)
            val arr = root.optJSONArray("settings")
            if (arr != null) {
                val filtered = JSONArray()
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val key = item.optString("k")
                    if (key.isNotBlank() && !SettingsMirror.isPrivateKey(key)) filtered.put(item)
                }
                root.put("settings", filtered)
            }
            val target = File(libraryRoot, SettingsMirror.FILE_NAME)
            val tmp = File(libraryRoot, ".${SettingsMirror.FILE_NAME}.sync.tmp")
            tmp.writeText(root.toString(2), Charsets.UTF_8)
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (_: Exception) {
        }
    }

    private fun pruneOldDirs(parent: File, keepCount: Int) {
        val dirs = parent.listFiles()?.filter { it.isDirectory }?.sortedByDescending { it.name } ?: return
        dirs.drop(keepCount).forEach { it.deleteRecursively() }
    }
}
