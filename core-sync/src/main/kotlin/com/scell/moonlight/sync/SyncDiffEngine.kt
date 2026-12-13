package com.scell.moonlight.sync

import com.scell.moonlight.library.MoonlightRefs
import com.scell.moonlight.library.SongMemory
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure 3-way diff & conflict-safe merge engine comparing local and remote [SyncManifest]s
 * against an optional [SyncDeviceBaseline] from the previous sync.
 */
object SyncDiffEngine {

    fun computePlan(
        local: SyncManifest,
        remote: SyncManifest,
        baseline: SyncDeviceBaseline? = null,
    ): SyncDiffPlan {
        val conflicts = ArrayList<SyncConflict>()

        // 1. Audio files (3-way by canonical ref; never deletes on first sync when baseline == null)
        val localAudio = local.audioFiles.filter { MoonlightRefs.isSafeRef(it.ref) }.associateBy { it.ref }
        val remoteAudio = remote.audioFiles.filter { MoonlightRefs.isSafeRef(it.ref) }.associateBy { it.ref }
        val baseAudio = baseline?.audioHashesByRef.orEmpty()

        val pullAudio = ArrayList<SyncAudioEntry>()
        val pushAudio = ArrayList<SyncAudioEntry>()
        val trashLocalAudio = ArrayList<String>()
        val trashRemoteAudio = ArrayList<String>()

        for (ref in (localAudio.keys + remoteAudio.keys).sorted()) {
            val l = localAudio[ref]
            val r = remoteAudio[ref]
            val bHash = baseAudio[ref]
            when {
                l != null && r != null -> {
                    if (l.sha256 != r.sha256) {
                        when {
                            bHash != null && l.sha256 == bHash && r.sha256 != bHash -> pullAudio.add(r)
                            bHash != null && r.sha256 == bHash && l.sha256 != bHash -> pushAudio.add(l)
                            r.mtimeMs > l.mtimeMs -> pullAudio.add(r)
                            else -> pushAudio.add(l)
                        }
                    }
                }
                l == null && r != null -> {
                    if (bHash != null && r.sha256 == bHash) {
                        trashRemoteAudio.add(ref)
                    } else {
                        pullAudio.add(r)
                    }
                }
                l != null && r == null -> {
                    if (bHash != null && l.sha256 == bHash) {
                        trashLocalAudio.add(ref)
                    } else {
                        pushAudio.add(l)
                    }
                }
            }
        }

        // 2. Playlist covers
        val localCovers = local.playlistCovers.associateBy { it.fileName }
        val remoteCovers = remote.playlistCovers.associateBy { it.fileName }
        val baseCovers = baseline?.coverHashesByFile.orEmpty()
        val pullCovers = ArrayList<SyncCoverEntry>()
        val pushCovers = ArrayList<SyncCoverEntry>()
        for (name in (localCovers.keys + remoteCovers.keys).sorted()) {
            val l = localCovers[name]
            val r = remoteCovers[name]
            val bHash = baseCovers[name]
            when {
                l != null && r != null && l.sha256 != r.sha256 -> {
                    if (bHash != null && l.sha256 == bHash) pullCovers.add(r) else pushCovers.add(l)
                }
                l == null && r != null && (bHash == null || r.sha256 != bHash) -> pullCovers.add(r)
                l != null && r == null && (bHash == null || l.sha256 != bHash) -> pushCovers.add(l)
            }
        }

        // 3. Playlists + .deleted/ tombstones
        val localPlaylists = local.playlists.associateBy { it.id }
        val remotePlaylists = remote.playlists.associateBy { it.id }
        val localDeleted = local.deletedPlaylists.associateBy { it.id }
        val remoteDeleted = remote.deletedPlaylists.associateBy { it.id }
        val basePlaylists = baseline?.playlistHashesById.orEmpty()

        val pullPlaylists = ArrayList<SyncPlaylistEntry>()
        val pushPlaylists = ArrayList<SyncPlaylistEntry>()
        val deleteLocalPlaylists = ArrayList<SyncDeletedPlaylist>()
        val deleteRemotePlaylists = ArrayList<SyncDeletedPlaylist>()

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
                            !lChanged && rChanged -> pullPlaylists.add(r)
                            lChanged && !rChanged -> pushPlaylists.add(l)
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
                            }
                        }
                    }
                }
                l == null && r != null -> {
                    if (lDel != null && lDel.deletedAtMs >= r.updatedAtMs) {
                        deleteRemotePlaylists.add(lDel)
                    } else if (bHash != null && r.sha256 == bHash) {
                        deleteRemotePlaylists.add(SyncDeletedPlaylist(id = id, deletedAtMs = lDel?.deletedAtMs ?: System.currentTimeMillis()))
                    } else {
                        pullPlaylists.add(r)
                    }
                }
                l != null && r == null -> {
                    if (rDel != null && rDel.deletedAtMs >= l.updatedAtMs) {
                        deleteLocalPlaylists.add(rDel)
                    } else if (bHash != null && l.sha256 == bHash) {
                        deleteLocalPlaylists.add(SyncDeletedPlaylist(id = id, deletedAtMs = rDel?.deletedAtMs ?: System.currentTimeMillis()))
                    } else {
                        pushPlaylists.add(l)
                    }
                }
            }
        }

        // 4. Likes & Recents (normalized canonical refs, conflict-free union)
        val mergedLikes = mergeLikes(local.likes, remote.likes)
        val mergedRecents = mergeRecents(local.recents, remote.recents)

        // 5. Song edits (3-way per key)
        val localEdits = local.songEdits.associateBy { it.key }
        val remoteEdits = remote.songEdits.associateBy { it.key }
        val baseEdits = baseline?.editKeys.orEmpty()
        val mergedEdits = ArrayList<SyncSongEditEntry>()
        for (key in (localEdits.keys + remoteEdits.keys).sorted()) {
            val l = localEdits[key]
            val r = remoteEdits[key]
            val bSig = baseEdits[key]
            when {
                l != null && r != null -> {
                    val lSig = editSignature(l)
                    val rSig = editSignature(r)
                    when {
                        lSig == rSig -> mergedEdits.add(l)
                        bSig != null && lSig == bSig -> mergedEdits.add(r)
                        bSig != null && rSig == bSig -> mergedEdits.add(l)
                        else -> {
                            conflicts.add(
                                SyncConflict(
                                    kind = SyncConflictKind.SONG_EDIT,
                                    id = key,
                                    title = l.title.ifBlank { r.title.ifBlank { key } },
                                    localSummary = "${l.title} — ${l.artist}".trim(' ', '—'),
                                    remoteSummary = "${r.title} — ${r.artist}".trim(' ', '—'),
                                    localTimestampMs = local.generatedAtMs,
                                    remoteTimestampMs = remote.generatedAtMs,
                                ),
                            )
                            mergedEdits.add(l)
                        }
                    }
                }
                l != null -> if (bSig == null || editSignature(l) != bSig) mergedEdits.add(l)
                r != null -> if (bSig == null || editSignature(r) != bSig) mergedEdits.add(r)
            }
        }

        // 6. Portable settings & podcast channels
        val mergedSettings = when {
            local.settingsJson == null -> remote.settingsJson
            remote.settingsJson == null -> local.settingsJson
            remote.generatedAtMs > local.generatedAtMs -> remote.settingsJson
            else -> local.settingsJson
        }
        val mergedPodcasts = mergePodcasts(local.podcastChannels, remote.podcastChannels)

        val summary = SyncPlanSummary(
            downloadToPcCount = pullAudio.size,
            downloadToPcBytes = pullAudio.sumOf { it.sizeBytes },
            uploadToPeerCount = pushAudio.size,
            uploadToPeerBytes = pushAudio.sumOf { it.sizeBytes },
            trashOnPcCount = trashLocalAudio.size,
            trashOnPeerCount = trashRemoteAudio.size,
            coversToPullCount = pullCovers.size,
            coversToPushCount = pushCovers.size,
            playlistPullCount = pullPlaylists.size,
            playlistPushCount = pushPlaylists.size,
            playlistDeletePcCount = deleteLocalPlaylists.size,
            playlistDeletePeerCount = deleteRemotePlaylists.size,
            likesCount = mergedLikes.size,
            recentsCount = mergedRecents.size,
            editsCount = mergedEdits.size,
            podcastsCount = mergedPodcasts.size,
            conflicts = conflicts,
        )

        return SyncDiffPlan(
            peerDeviceId = remote.deviceId,
            localManifest = local,
            remoteManifest = remote,
            pullAudio = pullAudio,
            pushAudio = pushAudio,
            trashLocalAudioRefs = trashLocalAudio,
            trashRemoteAudioRefs = trashRemoteAudio,
            pullCovers = pullCovers,
            pushCovers = pushCovers,
            pullPlaylists = pullPlaylists,
            pushPlaylists = pushPlaylists,
            deleteLocalPlaylists = deleteLocalPlaylists,
            deleteRemotePlaylists = deleteRemotePlaylists,
            mergedLikes = mergedLikes,
            mergedRecents = mergedRecents,
            mergedEdits = mergedEdits,
            mergedSettingsJson = mergedSettings,
            mergedPodcasts = mergedPodcasts,
            conflicts = conflicts,
            summary = summary,
        )
    }

    /**
     * Losslessly merges two conflicting playlist JSON manifests (union of songs preserving order,
     * union of exclusions, latest metadata/chapters).
     */
    fun mergePlaylistJson(localRaw: String, remoteRaw: String): String {
        val lObj = JSONObject(localRaw)
        val rObj = JSONObject(remoteRaw)
        val mergedSongs = JSONArray()
        val seenRefs = HashSet<String>()

        fun appendSongs(arr: JSONArray?) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val ref = item.optString("ref")
                if (!MoonlightRefs.isSafeRef(ref) || !seenRefs.add(ref)) continue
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

    private fun mergeLikes(local: List<SyncLikeEntry>, remote: List<SyncLikeEntry>): List<SyncLikeEntry> {
        val byRef = LinkedHashMap<String, SyncLikeEntry>()
        for (entry in local + remote) {
            if (!MoonlightRefs.isSafeRef(entry.ref)) continue
            val prev = byRef[entry.ref]
            byRef[entry.ref] = if (prev == null) {
                entry
            } else {
                SyncLikeEntry(
                    ref = entry.ref,
                    likedAtMs = maxOf(prev.likedAtMs, entry.likedAtMs),
                    title = entry.title.ifBlank { prev.title },
                    artist = entry.artist.ifBlank { prev.artist },
                    album = entry.album.ifBlank { prev.album },
                    playlist = entry.playlist.ifBlank { prev.playlist },
                    length = entry.length.ifBlank { prev.length },
                )
            }
        }
        return byRef.values.toList()
    }

    private fun mergeRecents(local: List<SyncRecentEntry>, remote: List<SyncRecentEntry>): List<SyncRecentEntry> {
        val byRef = LinkedHashMap<String, SyncRecentEntry>()
        for (entry in local + remote) {
            if (!MoonlightRefs.isSafeRef(entry.ref)) continue
            val prev = byRef[entry.ref]
            byRef[entry.ref] = if (prev == null) {
                entry
            } else {
                val newer = if (entry.playedAtMs >= prev.playedAtMs) entry else prev
                val older = if (newer === entry) prev else entry
                newer.copy(
                    title = newer.title.ifBlank { older.title },
                    artist = newer.artist.ifBlank { older.artist },
                    album = newer.album.ifBlank { older.album },
                    playlist = newer.playlist.ifBlank { older.playlist },
                    length = newer.length.ifBlank { older.length },
                )
            }
        }
        return byRef.values.sortedByDescending { it.playedAtMs }.take(SongMemory.MAX_RECENT)
    }

    private fun mergePodcasts(
        local: List<SyncPodcastChannel>,
        remote: List<SyncPodcastChannel>,
    ): List<SyncPodcastChannel> {
        val byId = LinkedHashMap<String, SyncPodcastChannel>()
        for (ch in local + remote) {
            if (ch.id.isBlank()) continue
            val prev = byId[ch.id]
            if (prev == null) {
                byId[ch.id] = ch
            } else {
                val progMap = LinkedHashMap<String, SyncPodcastProgress>()
                for (p in prev.progress + ch.progress) {
                    val old = progMap[p.videoId]
                    progMap[p.videoId] = if (old == null) {
                        p
                    } else if (p.updatedAtMs > old.updatedAtMs) {
                        p.copy(finished = p.finished || old.finished)
                    } else {
                        old.copy(
                            positionSec = maxOf(old.positionSec, p.positionSec),
                            finished = old.finished || p.finished,
                        )
                    }
                }
                byId[ch.id] = prev.copy(
                    name = ch.name.ifBlank { prev.name },
                    seen = (prev.seen + ch.seen).distinct().takeLast(150),
                    listened = (prev.listened + ch.listened).distinct().takeLast(60),
                    progress = progMap.values.toList(),
                )
            }
        }
        return byId.values.toList()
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
