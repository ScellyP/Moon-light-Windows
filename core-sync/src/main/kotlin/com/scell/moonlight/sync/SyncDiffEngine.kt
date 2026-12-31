package com.scell.moonlight.sync

import com.scell.moonlight.library.MoonlightRefs
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure 3-way diff & conflict-safe merge engine comparing local and remote playlist manifests
 * (`playlists/<id>.json` + `playlists/.deleted/` tombstones) and missing referenced songs.
 */
object SyncDiffEngine {

    fun computePlan(
        local: SyncManifest,
        remote: SyncManifest,
        baseline: SyncDeviceBaseline? = null,
    ): SyncDiffPlan {
        val conflicts = ArrayList<SyncConflict>()

        val localPlaylists = local.playlists.associateBy { it.id }
        val remotePlaylists = remote.playlists.associateBy { it.id }
        val localDeleted = local.deletedPlaylists.associateBy { it.id }
        val remoteDeleted = remote.deletedPlaylists.associateBy { it.id }
        val basePlaylists = baseline?.playlistHashesById.orEmpty()

        val pullPlaylists = ArrayList<SyncPlaylistEntry>()
        val pushPlaylists = ArrayList<SyncPlaylistEntry>()
        val deleteLocalPlaylists = ArrayList<SyncDeletedPlaylist>()
        val deleteRemotePlaylists = ArrayList<SyncDeletedPlaylist>()

        val resultingPlaylists = LinkedHashMap<String, SyncPlaylistEntry>()

        val allPlaylistIds = (localPlaylists.keys + remotePlaylists.keys).sorted()
        for (id in allPlaylistIds) {
            val l = localPlaylists[id]
            val r = remotePlaylists[id]
            val lDel = localDeleted[id]
            val rDel = remoteDeleted[id]
            val bHash = basePlaylists[id]

            when {
                l != null && r != null -> {
                    if (l.sha256 != r.sha256) {
                        val lChanged = bHash == null || l.sha256 != bHash
                        val rChanged = bHash == null || r.sha256 != bHash
                        when {
                            !lChanged && rChanged -> {
                                pullPlaylists.add(r)
                                resultingPlaylists[id] = r
                            }
                            lChanged && !rChanged -> {
                                pushPlaylists.add(l)
                                resultingPlaylists[id] = l
                            }
                            lChanged && rChanged -> {
                                conflicts.add(
                                    SyncConflict(
                                        kind = SyncConflictKind.PLAYLIST,
                                        id = id,
                                        title = l.name.ifBlank { r.name.ifBlank { id } },
                                        localSummary = summarizePlaylist(l),
                                        remoteSummary = summarizePlaylist(r),
                                        localTimestampMs = l.updatedAtMs,
                                        remoteTimestampMs = r.updatedAtMs,
                                    ),
                                )
                                resultingPlaylists[id] = l
                            }
                        }
                    } else {
                        resultingPlaylists[id] = l
                    }
                }
                l == null && r != null -> {
                    if (lDel != null && lDel.deletedAtMs >= r.updatedAtMs) {
                        deleteRemotePlaylists.add(lDel)
                    } else if (bHash != null && r.sha256 == bHash) {
                        deleteRemotePlaylists.add(SyncDeletedPlaylist(id = id, deletedAtMs = lDel?.deletedAtMs ?: System.currentTimeMillis()))
                    } else {
                        pullPlaylists.add(r)
                        resultingPlaylists[id] = r
                    }
                }
                l != null && r == null -> {
                    if (rDel != null && rDel.deletedAtMs >= l.updatedAtMs) {
                        deleteLocalPlaylists.add(rDel)
                    } else if (bHash != null && l.sha256 == bHash) {
                        deleteLocalPlaylists.add(SyncDeletedPlaylist(id = id, deletedAtMs = rDel?.deletedAtMs ?: System.currentTimeMillis()))
                    } else {
                        pushPlaylists.add(l)
                        resultingPlaylists[id] = l
                    }
                }
            }
        }

        // After the 1st sync (baseline != null), skip any song recorded as deleted on either device.
        val deletedSongRefs: Set<String> = if (baseline != null) {
            (local.deletedSongs + remote.deletedSongs)
                .filter { MoonlightRefs.isSafeRef(it.ref) }
                .mapTo(HashSet()) { it.ref }
        } else {
            emptySet()
        }

        // Transfer only missing audio files referenced in synced playlists (never delete audio files)
        val referencedRefs = LinkedHashSet<String>()
        for (entry in resultingPlaylists.values) {
            try {
                val arr = JSONObject(entry.rawJson).optJSONArray("songs") ?: continue
                for (i in 0 until arr.length()) {
                    val ref = arr.optJSONObject(i)?.optString("ref").orEmpty()
                    if (MoonlightRefs.isSafeRef(ref) && ref !in deletedSongRefs) referencedRefs.add(ref)
                }
            } catch (_: Exception) {
            }
        }
        val localAudio = local.audioFiles.filter { MoonlightRefs.isSafeRef(it.ref) }.associateBy { it.ref }
        val remoteAudio = remote.audioFiles.filter { MoonlightRefs.isSafeRef(it.ref) }.associateBy { it.ref }
        val pullAudio = ArrayList<SyncAudioEntry>()
        val pushAudio = ArrayList<SyncAudioEntry>()
        for (ref in referencedRefs.sorted()) {
            val l = localAudio[ref]
            val r = remoteAudio[ref]
            if (l == null && r != null) pullAudio.add(r)
            else if (l != null && r == null) pushAudio.add(l)
        }

        val summary = SyncPlanSummary(
            downloadToPcCount = pullAudio.size,
            downloadToPcBytes = pullAudio.sumOf { it.sizeBytes },
            uploadToPeerCount = pushAudio.size,
            uploadToPeerBytes = pushAudio.sumOf { it.sizeBytes },
            playlistPullCount = pullPlaylists.size,
            playlistPushCount = pushPlaylists.size,
            playlistDeletePcCount = deleteLocalPlaylists.size,
            playlistDeletePeerCount = deleteRemotePlaylists.size,
            conflicts = conflicts,
        )

        return SyncDiffPlan(
            peerDeviceId = remote.deviceId,
            localManifest = local,
            remoteManifest = remote,
            pullAudio = pullAudio,
            pushAudio = pushAudio,
            trashLocalAudioRefs = emptyList(),
            trashRemoteAudioRefs = emptyList(),
            pullCovers = emptyList(),
            pushCovers = emptyList(),
            pullPlaylists = pullPlaylists,
            pushPlaylists = pushPlaylists,
            deleteLocalPlaylists = deleteLocalPlaylists,
            deleteRemotePlaylists = deleteRemotePlaylists,
            mergedLikes = emptyList(),
            mergedRecents = emptyList(),
            mergedEdits = emptyList(),
            mergedSettingsJson = null,
            mergedPodcasts = emptyList(),
            conflicts = conflicts,
            summary = summary,
        )
    }

    /**
     * Losslessly merges two conflicting playlist JSON manifests (union of songs preserving order,
     * union of exclusions, latest metadata/chapters).
     */
    fun mergePlaylistJson(
        localRaw: String,
        remoteRaw: String,
        excludedRefs: Set<String> = emptySet(),
    ): String {
        val lObj = JSONObject(localRaw)
        val rObj = JSONObject(remoteRaw)
        val mergedSongs = JSONArray()
        val seenRefs = HashSet<String>()

        fun appendSongs(arr: JSONArray?) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val ref = item.optString("ref")
                if (!MoonlightRefs.isSafeRef(ref) || ref in excludedRefs || !seenRefs.add(ref)) continue
                mergedSongs.put(JSONObject(item.toString()))
            }
        }
        appendSongs(lObj.optJSONArray("songs"))
        appendSongs(rObj.optJSONArray("songs"))

        val mergedExcluded = JSONArray()
        val exSeen = HashSet<String>()
        for (src in listOf(lObj.optJSONArray("excluded"), rObj.optJSONArray("excluded"))) {
            if (src == null) continue
            for (i in 0 until src.length()) {
                val r = src.optString(i)
                if (MoonlightRefs.isSafeRef(r) && exSeen.add(r)) mergedExcluded.put(r)
            }
        }

        val lTime = SyncManifestBuilder.parseIsoTimestampMs(lObj.optString("updatedAt"))
        val rTime = SyncManifestBuilder.parseIsoTimestampMs(rObj.optString("updatedAt"))
        val primary = if (rTime > lTime) JSONObject(rObj.toString()) else JSONObject(lObj.toString())
        primary.put("songs", mergedSongs)
        if (mergedExcluded.length() > 0) primary.put("excluded", mergedExcluded)
        return primary.toString(2)
    }

    private fun summarizePlaylist(entry: SyncPlaylistEntry): String {
        val count = try {
            JSONObject(entry.rawJson).optJSONArray("songs")?.length() ?: 0
        } catch (_: Exception) {
            0
        }
        return "$count song(s)"
    }
}
