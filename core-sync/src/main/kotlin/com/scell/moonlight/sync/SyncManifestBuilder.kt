package com.scell.moonlight.sync

import com.scell.moonlight.library.MoonlightRefs
import com.scell.moonlight.library.SettingsMirror
import com.scell.moonlight.library.SongEdits
import com.scell.moonlight.library.SongLibrary
import com.scell.moonlight.library.SongMemory
import com.scell.moonlight.network.PodcastStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Builds a canonical, platform-neutral [SyncManifest] for <Moonlight Root>,
 * caching per-file SHA-256 digests indexed by (ref, sizeBytes, mtimeMs).
 */
class SyncManifestBuilder(
    private val libraryRoot: File,
    private val syncDir: File,
    private val podcastStore: PodcastStore? = null,
) {
    companion object {
        private val SYNC_AUDIO_ROOTS = listOf("Songs", "Audio", "ChapterSources", "Podcasts")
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
            for (pattern in listOf("yyyy-MM-dd'T'HH:mm:ssZ", "yyyy-MM-dd'T'HH:mm:ssX", "yyyy-MM-dd'T'HH:mm:ss.SSSX")) {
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

    fun build(deviceInfo: SyncDeviceInfo): SyncManifest {
        val nowMs = System.currentTimeMillis()
        val prevCache = loadHashCache()
        val nextCache = LinkedHashMap<String, HashCacheEntry>()

        val audioFiles = collectAudioFiles(prevCache, nextCache)
        val covers = collectCovers(prevCache, nextCache)
        saveHashCache(nextCache)

        val songLibrary = SongLibrary(libraryRoot)
        val playlists = songLibrary.readAll().mapNotNull { obj ->
            val id = obj.optString("id")
            if (id.isBlank()) return@mapNotNull null
            val raw = obj.toString(2)
            val updatedIso = obj.optString("updatedAt")
            val updatedMs = parseIsoTimestampMs(updatedIso).takeIf { it > 0L }
                ?: File(File(libraryRoot, "playlists"), "$id.json").lastModified()
            SyncPlaylistEntry(
                id = id,
                name = obj.optString("name"),
                updatedAtMs = updatedMs,
                updatedAtIso = updatedIso,
                sha256 = SyncAuthStore.sha256Hex(raw),
                rawJson = raw,
            )
        }

        val deletedPlaylists = collectDeletedTombstones()

        val memory = SongMemory(libraryRoot).apply { load() }
        val likes = memory.likedRefs.value.map { ref ->
            val row = memory.detailsFor(ref)
            SyncLikeEntry(
                ref = ref,
                likedAtMs = memory.likedAtMs(ref).takeIf { it > 0L } ?: row?.t ?: 0L,
                title = row?.title.orEmpty(),
                artist = row?.artist.orEmpty(),
                album = row?.album.orEmpty(),
                playlist = row?.playlist.orEmpty(),
                length = row?.length.orEmpty(),
            )
        }
        val recents = memory.recentRefs.value.map { ref ->
            val row = memory.detailsFor(ref)
            SyncRecentEntry(
                ref = ref,
                playedAtMs = memory.lastPlayedAt(ref).takeIf { it > 0L } ?: row?.t ?: 0L,
                title = row?.title.orEmpty(),
                artist = row?.artist.orEmpty(),
                album = row?.album.orEmpty(),
                playlist = row?.playlist.orEmpty(),
                length = row?.length.orEmpty(),
            )
        }

        val songEdits = SongEdits(File(libraryRoot, "song-edits.json"))
            .allEntries()
            .map { (key, edit) ->
                SyncSongEditEntry(key = key, title = edit.title, artist = edit.artist, album = edit.album)
            }
            .sortedBy { it.key }

        val settingsFile = File(libraryRoot, SettingsMirror.FILE_NAME)
        val settingsJson = if (settingsFile.isFile && settingsFile.length() in 1..SyncProtocol.MAX_METADATA_JSON_BYTES) {
            settingsFile.readText(Charsets.UTF_8)
        } else {
            null
        }

        val podcasts = podcastStore?.channels?.value?.map { ch ->
            SyncPodcastChannel(
                id = ch.id,
                name = ch.name,
                auto = ch.auto,
                wifiOnly = ch.wifiOnly,
                keep = ch.keep,
                speed = ch.speed,
                seen = ch.seen,
                listened = ch.listened,
                progress = ch.episodes
                    .filter { it.positionSec > 0 || it.finished }
                    .map { ep ->
                        SyncPodcastProgress(
                            videoId = ep.videoId,
                            positionSec = ep.positionSec,
                            finished = ep.finished,
                            updatedAtMs = ch.checkedAt,
                        )
                    },
            )
        } ?: emptyList()

        return SyncManifest(
            protocolVersion = SyncProtocol.PROTOCOL_VERSION,
            deviceId = deviceInfo.deviceId,
            deviceName = deviceInfo.deviceName,
            generatedAtMs = nowMs,
            audioFiles = audioFiles,
            playlistCovers = covers,
            playlists = playlists,
            deletedPlaylists = deletedPlaylists,
            likes = likes,
            recents = recents,
            songEdits = songEdits,
            settingsJson = settingsJson,
            podcastChannels = podcasts,
        )
    }

    private fun collectAudioFiles(
        prevCache: Map<String, HashCacheEntry>,
        nextCache: MutableMap<String, HashCacheEntry>,
    ): List<SyncAudioEntry> {
        val entries = ArrayList<SyncAudioEntry>()
        for (sub in SYNC_AUDIO_ROOTS) {
            val dir = File(libraryRoot, sub)
            if (!dir.isDirectory) continue
            dir.walkTopDown()
                .onEnter { d -> !d.name.startsWith(".") }
                .filter { f ->
                    f.isFile &&
                        !f.name.startsWith(".") &&
                        MoonlightRefs.AUDIO_EXTENSIONS.contains(f.extension.lowercase(Locale.ROOT))
                }
                .forEach { file ->
                    val ref = MoonlightRefs.fileToRef(libraryRoot, file) ?: return@forEach
                    val size = file.length()
                    val mtime = file.lastModified()
                    val cached = prevCache[ref]
                    val sha = if (cached != null && cached.sizeBytes == size && cached.mtimeMs == mtime) {
                        cached.sha256
                    } else {
                        sha256File(file)
                    }
                    nextCache[ref] = HashCacheEntry(sizeBytes = size, mtimeMs = mtime, sha256 = sha)
                    entries.add(SyncAudioEntry(ref = ref, sizeBytes = size, mtimeMs = mtime, sha256 = sha))
                }
        }
        return entries.sortedBy { it.ref }
    }

    private fun collectCovers(
        prevCache: Map<String, HashCacheEntry>,
        nextCache: MutableMap<String, HashCacheEntry>,
    ): List<SyncCoverEntry> {
        val dir = File(libraryRoot, "playlist-covers")
        if (!dir.isDirectory) return emptyList()
        val entries = ArrayList<SyncCoverEntry>()
        dir.listFiles()?.forEach { file ->
            if (!file.isFile || file.name.startsWith(".")) return@forEach
            val ext = file.extension.lowercase(Locale.ROOT)
            if (ext !in MoonlightRefs.IMAGE_EXTENSIONS) return@forEach
            val cacheKey = "playlist-covers/${file.name}"
            val size = file.length()
            val mtime = file.lastModified()
            val cached = prevCache[cacheKey]
            val sha = if (cached != null && cached.sizeBytes == size && cached.mtimeMs == mtime) {
                cached.sha256
            } else {
                sha256File(file)
            }
            nextCache[cacheKey] = HashCacheEntry(sizeBytes = size, mtimeMs = mtime, sha256 = sha)
            entries.add(SyncCoverEntry(fileName = file.name, sizeBytes = size, sha256 = sha))
        }
        return entries.sortedBy { it.fileName }
    }

    private fun collectDeletedTombstones(): List<SyncDeletedPlaylist> {
        val trashDir = File(libraryRoot, "playlists/.deleted")
        if (!trashDir.isDirectory) return emptyList()
        val maxById = LinkedHashMap<String, Long>()
        trashDir.listFiles()?.forEach { file ->
            if (!file.isFile) return@forEach
            val match = DELETED_TOMBSTONE_RE.matchEntire(file.name) ?: return@forEach
            val id = match.groupValues[1]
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
