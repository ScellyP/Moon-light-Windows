package com.scell.moonlight.sync

import com.scell.moonlight.library.SongLibrary
import com.scell.moonlight.network.PodcastStore
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Locale

/**
 * Builds a playlist-only [SyncManifest] for `<Moonlight Root>/playlists/<id>.json`
 * and `<Moonlight Root>/playlists/.deleted/` tombstones.
 */
class SyncManifestBuilder(
    private val libraryRoot: File,
    @Suppress("unused") private val syncDir: File = File(libraryRoot, ".sync"),
    @Suppress("unused") private val podcastStore: PodcastStore? = null,
) {
    companion object {
        private val DELETED_TOMBSTONE_RE = Regex("^([a-z0-9][a-z0-9-]{0,79})-(\\d{10,16})\\.json$")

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

    fun build(deviceInfo: SyncDeviceInfo): SyncManifest {
        val nowMs = System.currentTimeMillis()
        val playlistsDir = File(libraryRoot, "playlists")
        val songLibrary = SongLibrary(libraryRoot)
        val playlists = songLibrary.readAll().mapNotNull { obj ->
            val id = obj.optString("id")
            if (id.isBlank()) return@mapNotNull null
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

        return SyncManifest(
            protocolVersion = SyncProtocol.PROTOCOL_VERSION,
            deviceId = deviceInfo.deviceId,
            deviceName = deviceInfo.deviceName,
            generatedAtMs = nowMs,
            playlists = playlists,
            deletedPlaylists = deletedPlaylists,
        )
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
}
