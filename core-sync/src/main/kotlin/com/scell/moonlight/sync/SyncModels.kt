package com.scell.moonlight.sync

import kotlinx.serialization.Serializable

@Serializable
data class SyncDeviceInfo(
    val deviceId: String,
    val deviceName: String,
    val platform: String = "windows",
    val protocolVersion: Int = SyncProtocol.PROTOCOL_VERSION,
    val appVersion: String = "2.0.0",
)

@Serializable
data class PairingPayload(
    val v: Int = SyncProtocol.PROTOCOL_VERSION,
    val deviceId: String,
    val deviceName: String,
    val host: String,
    val port: Int,
    val certSha256: String,
    val pin: String,
    val expiresAtMs: Long,
)

@Serializable
data class PairRequest(
    val deviceId: String,
    val deviceName: String,
    val platform: String = "android",
    val pin: String,
)

@Serializable
data class PairResponse(
    val deviceId: String,
    val deviceName: String,
    val token: String,
    val certSha256: String,
    val protocolVersion: Int = SyncProtocol.PROTOCOL_VERSION,
)

@Serializable
data class PairedDeviceRecord(
    val deviceId: String,
    val deviceName: String,
    val platform: String = "android",
    val tokenSha256: String,
    val pairedAtMs: Long,
    val lastSyncAtMs: Long = 0L,
)

@Serializable
data class SyncAudioEntry(
    val ref: String,
    val sizeBytes: Long,
    val mtimeMs: Long,
    val sha256: String,
)

@Serializable
data class SyncCoverEntry(
    val fileName: String,
    val sizeBytes: Long,
    val sha256: String,
)

@Serializable
data class SyncPlaylistEntry(
    val id: String,
    val name: String,
    val updatedAtMs: Long,
    val updatedAtIso: String = "",
    val sha256: String,
    val rawJson: String,
)

@Serializable
data class SyncDeletedPlaylist(
    val id: String,
    val deletedAtMs: Long,
)

@Serializable
data class SyncDeletedSong(
    val ref: String,
    val deletedAtMs: Long,
)

@Serializable
data class SyncLikeEntry(
    val ref: String,
    val likedAtMs: Long,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val playlist: String = "",
    val length: String = "",
)

@Serializable
data class SyncRecentEntry(
    val ref: String,
    val playedAtMs: Long,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val playlist: String = "",
    val length: String = "",
)

@Serializable
data class SyncSongEditEntry(
    val key: String,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
)

@Serializable
data class SyncPodcastProgress(
    val videoId: String,
    val positionSec: Int = 0,
    val finished: Boolean = false,
    val updatedAtMs: Long = 0L,
)

@Serializable
data class SyncPodcastChannel(
    val id: String,
    val name: String,
    val auto: Boolean = false,
    val wifiOnly: Boolean = true,
    val keep: Int = 0,
    val speed: Double = 1.0,
    val seen: List<String> = emptyList(),
    val listened: List<String> = emptyList(),
    val progress: List<SyncPodcastProgress> = emptyList(),
)

@Serializable
data class SyncManifest(
    val protocolVersion: Int = SyncProtocol.PROTOCOL_VERSION,
    val deviceId: String,
    val deviceName: String,
    val generatedAtMs: Long,
    val audioFiles: List<SyncAudioEntry> = emptyList(),
    val playlistCovers: List<SyncCoverEntry> = emptyList(),
    val playlists: List<SyncPlaylistEntry> = emptyList(),
    val deletedPlaylists: List<SyncDeletedPlaylist> = emptyList(),
    val deletedSongs: List<SyncDeletedSong> = emptyList(),
    val likes: List<SyncLikeEntry> = emptyList(),
    val recents: List<SyncRecentEntry> = emptyList(),
    val songEdits: List<SyncSongEditEntry> = emptyList(),
    val settingsJson: String? = null,
    val podcastChannels: List<SyncPodcastChannel> = emptyList(),
)

@Serializable
enum class SyncConflictKind {
    PLAYLIST,
    SONG_EDIT,
}

@Serializable
enum class SyncResolution {
    KEEP_LOCAL,
    KEEP_REMOTE,
    MERGE_BOTH,
}

@Serializable
data class SyncConflict(
    val kind: SyncConflictKind,
    val id: String,
    val title: String,
    val localSummary: String,
    val remoteSummary: String,
    val localTimestampMs: Long,
    val remoteTimestampMs: Long,
)

@Serializable
data class SyncDeletedApplyRequest(
    val deletedSongs: List<SyncDeletedSong> = emptyList(),
    val deletedPlaylistIds: List<SyncDeletedPlaylist> = emptyList(),
    val clearedDeletedSongs: List<String> = emptyList(),
)

@Serializable
data class SyncDeletedApplyResponse(
    val recordedDeletedSongs: Int = 0,
    val removedSongRefs: Int = 0,
    val deletedPlaylists: Int = 0,
    val clearedDeletedSongs: Int = 0,
)

@Serializable
data class SyncMetadataApplyRequest(
    val playlists: List<SyncPlaylistEntry> = emptyList(),
    val deletedPlaylistIds: List<SyncDeletedPlaylist> = emptyList(),
    val deletedSongs: List<SyncDeletedSong> = emptyList(),
    val likes: List<SyncLikeEntry>? = null,
    val recents: List<SyncRecentEntry>? = null,
    val songEdits: List<SyncSongEditEntry>? = null,
    val settingsJson: String? = null,
    val podcastChannels: List<SyncPodcastChannel>? = null,
    val deleteAudioRefs: List<String> = emptyList(),
)

@Serializable
data class SyncMetadataApplyResponse(
    val appliedPlaylists: Int = 0,
    val deletedPlaylists: Int = 0,
    val trashedAudioFiles: Int = 0,
    val deletedSongsRecorded: Int = 0,
    val snapshotDir: String = "",
)

@Serializable
data class SyncUploadResult(
    val ref: String,
    val sizeBytes: Long,
    val sha256: String,
    val verified: Boolean,
)

@Serializable
data class SyncPlanSummary(
    val downloadToPcCount: Int = 0,
    val downloadToPcBytes: Long = 0L,
    val uploadToPeerCount: Int = 0,
    val uploadToPeerBytes: Long = 0L,
    val trashOnPcCount: Int = 0,
    val trashOnPeerCount: Int = 0,
    val coversToPullCount: Int = 0,
    val coversToPushCount: Int = 0,
    val playlistPullCount: Int = 0,
    val playlistPushCount: Int = 0,
    val playlistDeletePcCount: Int = 0,
    val playlistDeletePeerCount: Int = 0,
    val likesCount: Int = 0,
    val recentsCount: Int = 0,
    val editsCount: Int = 0,
    val podcastsCount: Int = 0,
    val conflicts: List<SyncConflict> = emptyList(),
)

data class SyncDiffPlan(
    val peerDeviceId: String,
    val localManifest: SyncManifest,
    val remoteManifest: SyncManifest,
    val pullAudio: List<SyncAudioEntry>,
    val pushAudio: List<SyncAudioEntry>,
    val trashLocalAudioRefs: List<String>,
    val trashRemoteAudioRefs: List<String>,
    val pullCovers: List<SyncCoverEntry>,
    val pushCovers: List<SyncCoverEntry>,
    val pullPlaylists: List<SyncPlaylistEntry>,
    val pushPlaylists: List<SyncPlaylistEntry>,
    val deleteLocalPlaylists: List<SyncDeletedPlaylist>,
    val deleteRemotePlaylists: List<SyncDeletedPlaylist>,
    val mergedLikes: List<SyncLikeEntry>,
    val mergedRecents: List<SyncRecentEntry>,
    val mergedEdits: List<SyncSongEditEntry>,
    val mergedSettingsJson: String?,
    val mergedPodcasts: List<SyncPodcastChannel>,
    val conflicts: List<SyncConflict>,
    val summary: SyncPlanSummary,
)

@Serializable
data class SyncDeviceBaseline(
    val deviceId: String,
    val lastSyncAtMs: Long = 0L,
    val audioHashesByRef: Map<String, String> = emptyMap(),
    val playlistHashesById: Map<String, String> = emptyMap(),
    val coverHashesByFile: Map<String, String> = emptyMap(),
    val editKeys: Map<String, String> = emptyMap(),
)

data class SyncPairingSession(
    val pin: String,
    val expiresAtMs: Long,
    val qrPayloadJson: String,
    val qrSize: Int,
    val qrBits: BooleanArray,
    val failedAttempts: Int = 0,
    val locked: Boolean = false,
)

data class SyncServerStatus(
    val running: Boolean = false,
    val deviceId: String = "",
    val deviceName: String = "",
    val port: Int = SyncProtocol.DEFAULT_PORT,
    val hostAddresses: List<String> = emptyList(),
    val certSha256: String = "",
    val mdnsActive: Boolean = false,
    val pairedDevices: List<PairedDeviceRecord> = emptyList(),
    val pairingSession: SyncPairingSession? = null,
    val activeConnections: Int = 0,
    val lastSyncMessage: String = "",
    val lastError: String? = null,
    val lastScheduledCheckAtMs: Long = 0L,
    val nextScheduledCheckAtMs: Long = 0L,
)
