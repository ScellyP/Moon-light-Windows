package com.scell.moonlight.sync

import com.scell.moonlight.library.MoonlightRefs
import com.scell.moonlight.library.SongLibrary
import com.scell.moonlight.network.PodcastStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Locale

/**
 * Builds a [SyncManifest] for `<Moonlight Root>/playlists/<id>.json`,
 * `<Moonlight Root>/playlists/.deleted/` tombstones, and the audio files
 * referenced by those playlists (with SHA-256 hash caching).
 */
class SyncManifestBuilder(
    private val libraryRoot: File,
    private val syncDir: File = File(libraryRoot, ".sync"),
    @Suppress("unused") private val podcastStore: PodcastStore? = null,
) {
    companion object {
        private val ALLOWED_AUDIO_ROOTS = setOf("Songs", "Audio", "ChapterSources", "Podcasts")
        private val DELETED_TOMBSTONE_RE = Regex("^([a-z0-9][a-z0-9-]{0,79})-(\\d{10,16})\\.json$")
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun sha256File(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            file.inputStream().buffered().use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun parseIsoTimestampMs(iso: String): Long {
            if (iso.isBlank()) return 0L
            try {
                return OffsetDateTime.parse(iso).toInstant().toEpochMilli()
            } catch (_: Exception) {
            }
            try {
                return Instant.parse(iso).toEpochMilli()
            } catch (_: Exception) {
            }
            for (pattern in listOf(
                "yyyy-MM-dd'T'HH:mm:ssZ",
                "yyyy-MM-dd'T'HH:mm:ss.SSSZ",
                "yyyy-MM-dd'T'HH:mm:ssX",
                "yyyy-MM-dd'T'HH:mm:ss.SSSX",
            )) {
                try {
                    return SimpleDateFormat(pattern, Locale.ROOT).parse(iso)?.time ?: continue
                } catch (_: Exception) {
                }
            }
            return 0L
        }
    }

    @Serializable
    private data class HashCacheEntry(
        val sizeBytes: Long,
        val mtimeMs: Long,
        val sha256: String,
    )

    private val hashCacheFile = File(syncDir, "hash-cache.json")

    fun computeSyncStamp(): String {
        val sb = StringBuilder()
        val playlistsDir = File(libraryRoot, "playlists")
        playlistsDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".json") }
            ?.sortedBy { it.name }
            ?.forEach { f -> sb.append("p:").append(f.name).append(':').append(f.length()).append(':').append(f.lastModified()).append('\n') }

        val trashDir = File(playlistsDir, ".deleted")
        trashDir.listFiles()
            ?.filter { it.isFile }
            ?.sortedBy { it.name }
            ?.forEach { f -> sb.append("d:").append(f.name).append('\n') }

        val deletedSongsFile = File(playlistsDir, ".deleted-songs.json")
        if (deletedSongsFile.isFile) {
            sb.append("ds:").append(deletedSongsFile.length()).append(':').append(deletedSongsFile.lastModified()).append('\n')
        }

        for (sub in ALLOWED_AUDIO_ROOTS) {
            val dir = File(libraryRoot, sub)
            if (!dir.isDirectory) continue
            var count = 0
            var totalSize = 0L
            var maxMtime = 0L
            dir.walkTopDown()
                .onEnter { !it.name.startsWith(".") }
                .filter { it.isFile && !it.name.startsWith(".") }
                .forEach { f ->
                    count++
                    totalSize += f.length()
                    val mt = f.lastModified()
                    if (mt > maxMtime) maxMtime = mt
                }
            sb.append("a:").append(sub).append(':').append(count).append(':').append(totalSize).append(':').append(maxMtime).append('\n')
        }
        return SyncAuthStore.sha256Hex(sb.toString()).take(16)
    }

    fun build(deviceInfo: SyncDeviceInfo): SyncManifest {
        val nowMs = System.currentTimeMillis()
        val playlistsDir = File(libraryRoot, "playlists")
        val songLibrary = SongLibrary(libraryRoot)
        val referencedRefs = LinkedHashSet<String>()

        val playlists = songLibrary.readAll().mapNotNull { obj ->
            val id = obj.optString("id")
            if (id.isBlank()) return@mapNotNull null
            val songs = obj.optJSONArray("songs")
            if (songs != null) {
                for (i in 0 until songs.length()) {
                    val ref = songs.optJSONObject(i)?.optString("ref").orEmpty()
                    if (MoonlightRefs.isSafeRef(ref)) referencedRefs.add(ref)
                }
            }
            val diskFile = File(playlistsDir, "$id.json")
            val raw = readValidRawJson(diskFile, id) ?: obj.toString(2)
            val updatedIso = obj.optString("updatedAt")
            val updatedMs = parseIsoTimestampMs(updatedIso).takeIf { it > 0L }
                ?: diskFile.lastModified()
            SyncPlaylistEntry(
                id = id,
                name = obj.optString("name"),
                updatedAtMs = updatedMs,
                updatedAtIso = updatedIso,
                sha256 = SyncAuthStore.sha256Hex(raw),
                rawJson = raw,
            )
        }

        val activeIds = playlists.mapTo(HashSet()) { it.id }
        val deletedPlaylists = collectDeletedTombstones(activeIds)
        val deletedSongs = songLibrary.readDeletedSongs().entries
            .filter { MoonlightRefs.isSafeRef(it.key) && it.value > 0L }
            .sortedBy { it.key }
            .map { (ref, ts) -> SyncDeletedSong(ref = ref, deletedAtMs = ts) }
        val audioFiles = collectReferencedAudioFiles(referencedRefs)

        return SyncManifest(
            protocolVersion = SyncProtocol.PROTOCOL_VERSION,
            deviceId = deviceInfo.deviceId,
            deviceName = deviceInfo.deviceName,
            generatedAtMs = nowMs,
            audioFiles = audioFiles,
            playlists = playlists,
            deletedPlaylists = deletedPlaylists,
            deletedSongs = deletedSongs,
        )
    }

    private fun collectReferencedAudioFiles(referencedRefs: Set<String>): List<SyncAudioEntry> {
        if (referencedRefs.isEmpty()) return emptyList()
        val prevCache = loadHashCache()
        val nextCache = LinkedHashMap<String, HashCacheEntry>(prevCache)
        val entries = ArrayList<SyncAudioEntry>()
        var cacheDirty = false

        for (ref in referencedRefs.sorted()) {
            val top = ref.substringBefore('/')
            if (top !in ALLOWED_AUDIO_ROOTS) continue
            val ext = ref.substringAfterLast('.', "").lowercase(Locale.ROOT)
            if (ext !in MoonlightRefs.AUDIO_EXTENSIONS) continue
            val file = MoonlightRefs.refToFile(libraryRoot, ref)?.takeIf { it.isFile } ?: continue
            val size = file.length()
            val mtime = file.lastModified()
            val cached = prevCache[ref]
            val sha = if (cached != null && cached.sizeBytes == size && cached.mtimeMs == mtime) {
                cached.sha256
            } else {
                cacheDirty = true
                sha256File(file)
            }
            nextCache[ref] = HashCacheEntry(sizeBytes = size, mtimeMs = mtime, sha256 = sha)
            entries.add(SyncAudioEntry(ref = ref, sizeBytes = size, mtimeMs = mtime, sha256 = sha))
        }

        if (cacheDirty) saveHashCache(nextCache)
        return entries
    }

    private fun readValidRawJson(file: File, expectedId: String): String? {
        if (!file.isFile || file.length() !in 1..SyncProtocol.MAX_PLAYLIST_JSON_BYTES) return null
        return try {
            val text = file.readText(Charsets.UTF_8)
            val parsed = JSONObject(text)
            if (parsed.optString("id") == expectedId) text else null
        } catch (_: Exception) {
            null
        }
    }

    private fun collectDeletedTombstones(activePlaylistIds: Set<String>): List<SyncDeletedPlaylist> {
        val trashDir = File(libraryRoot, "playlists/.deleted")
        if (!trashDir.isDirectory) return emptyList()
        val maxById = LinkedHashMap<String, Long>()
        trashDir.listFiles()?.forEach { file ->
            if (!file.isFile) return@forEach
            val match = DELETED_TOMBSTONE_RE.matchEntire(file.name) ?: return@forEach
            val id = match.groupValues[1]
            if (id in activePlaylistIds) return@forEach
            val stamp = match.groupValues[2].toLongOrNull() ?: file.lastModified()
            val prev = maxById[id] ?: 0L
            if (stamp > prev) maxById[id] = stamp
        }
        return maxById.entries
            .map { (id, ts) -> SyncDeletedPlaylist(id = id, deletedAtMs = ts) }
            .sortedBy { it.id }
    }

    private fun loadHashCache(): Map<String, HashCacheEntry> {
        if (!hashCacheFile.isFile || hashCacheFile.length() <= 0L) return emptyMap()
        return try {
            json.decodeFromString(hashCacheFile.readText(Charsets.UTF_8))
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun saveHashCache(cache: Map<String, HashCacheEntry>) {
        try {
            syncDir.mkdirs()
            val tmp = File(hashCacheFile.path + ".tmp")
            tmp.writeText(json.encodeToString(cache), Charsets.UTF_8)
            if (hashCacheFile.exists()) hashCacheFile.delete()
            if (!tmp.renameTo(hashCacheFile)) {
                hashCacheFile.writeText(tmp.readText(Charsets.UTF_8), Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Exception) {
        }
    }
}
