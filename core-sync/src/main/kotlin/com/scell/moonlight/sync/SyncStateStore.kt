package com.scell.moonlight.sync

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Atomic per-device baseline storage (%APPDATA%\Moonlight\sync\sync-state.json)
 * enabling true 3-way deletion and conflict detection across syncs.
 */
class SyncStateStore(
    private val syncDir: File,
) {
    companion object {
        private val json = Json {
            ignoreUnknownKeys = true
            prettyPrint = true
            encodeDefaults = true
        }
    }

    private val stateFile = File(syncDir, "sync-state.json")

    @Synchronized
    fun getBaseline(deviceId: String): SyncDeviceBaseline? =
        loadAll()[deviceId]

    @Synchronized
    fun saveBaseline(manifest: SyncManifest, peerDeviceId: String, syncedAtMs: Long = System.currentTimeMillis()) {
        val all = loadAll().toMutableMap()
        all[peerDeviceId] = SyncDeviceBaseline(
            deviceId = peerDeviceId,
            lastSyncAtMs = syncedAtMs,
            audioHashesByRef = manifest.audioFiles.associate { it.ref to it.sha256 },
            playlistHashesById = manifest.playlists.associate { it.id to it.sha256 },
            coverHashesByFile = manifest.playlistCovers.associate { it.fileName to it.sha256 },
            editKeys = manifest.songEdits.associate { it.key to editSignature(it) },
        )
        writeAll(all)
    }

    @Synchronized
    fun removeBaseline(deviceId: String) {
        val all = loadAll().toMutableMap()
        if (all.remove(deviceId) != null) writeAll(all)
    }

    private fun loadAll(): Map<String, SyncDeviceBaseline> {
        for (candidate in listOf(stateFile, File(stateFile.path + ".bak"))) {
            if (!candidate.isFile || candidate.length() <= 0L) continue
            try {
                return json.decodeFromString(candidate.readText(Charsets.UTF_8))
            } catch (_: Exception) {
            }
        }
        return emptyMap()
    }

    private fun writeAll(map: Map<String, SyncDeviceBaseline>) {
        syncDir.mkdirs()
        if (stateFile.isFile && stateFile.length() > 0L) {
            try {
                stateFile.copyTo(File(stateFile.path + ".bak"), overwrite = true)
            } catch (_: Exception) {
            }
        }
        val tmp = File(stateFile.path + ".tmp")
        tmp.writeText(json.encodeToString(map), Charsets.UTF_8)
        if (stateFile.exists()) stateFile.delete()
        if (!tmp.renameTo(stateFile)) {
            stateFile.writeText(tmp.readText(Charsets.UTF_8), Charsets.UTF_8)
            tmp.delete()
        }
    }
}

internal fun editSignature(e: SyncSongEditEntry): String =
    SyncAuthStore.sha256Hex("${e.title}\u0000${e.artist}\u0000${e.album}")
