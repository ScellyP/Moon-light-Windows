package com.scell.moonlight.model

/**
 * Core Moonlight desktop metadata and schema constants.
 */
object MoonlightInfo {
    const val APP_NAME = "Moonlight"
    const val PLAYLIST_FORMAT = "moonlight-playlist"
    const val PLAYLIST_SCHEMA_VERSION = 1
}

/**
 * Platform-neutral track representation matching Moonlight Android's Track model.
 */
data class Track(
    val id: String,
    val uri: String,
    val ref: String,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val durationSec: Double = 0.0,
    val playlists: List<String> = emptyList(),
    val albumArtist: String = "",
    val genre: String = "",
    val artists: List<String> = emptyList(),
)

data class PlaylistSong(
    val ref: String,
    val title: String,
    val size: Long? = null,
)

enum class PlaylistSource {
    USER,
    FOLDER,
    CURATED;

    companion object {
        fun fromWire(value: String): PlaylistSource = when (value) {
            "folder" -> FOLDER
            "curated" -> CURATED
            else -> USER
        }
    }
}

data class PlaylistChapters(
    val url: String = "",
    val sig: String = "",
    val sharedCover: Boolean = true,
    val source: String? = null,
    val offsets: Map<String, Pair<Long, Long>> = emptyMap(),
)

data class Playlist(
    val id: String,
    val name: String,
    val description: String = "",
    val artwork: String? = null,
    val privacy: String = "private",
    val source: PlaylistSource = PlaylistSource.USER,
    val legacyFolder: String? = null,
    val legacyCuratedId: String? = null,
    val createdAt: String = "",
    val updatedAt: String = "",
    val songs: List<PlaylistSong> = emptyList(),
    val excluded: List<String> = emptyList(),
    val chapters: PlaylistChapters? = null,
)

/**
 * Desktop settings mirroring Android AppSettings.kt with Spotify Dark defaults
 * (Starfield & Cover Tint remain opt-in in Settings).
 */
data class AppSettings(
    val libraryRoot: String = "",
    val userName: String = "",
    val lightMode: Boolean = false,
    val coverTint: Boolean = true,
    val accentColor: Int = 0, // 0 = Spotify Green (#1DB954) or dynamic cover tint
    val starPattern: String = "off",
    val animatedSky: Boolean = false,
    val randomComets: Boolean = false,
    val crossfadeSeconds: Int = 0,
    val gainMode: String = "off", // off | track | album
    val loudLevel: String = "normal", // quiet (-19) | normal (-14) | loud (-11)
    val preventClipping: Boolean = true,
    val autoAnalyse: Boolean = true,
    val writeLoudnessTags: Boolean = false,
    val pauseAtZeroVolume: Boolean = false,
    val keepChapterSource: Boolean = true,
    val shareMode: String = "file", // file | link | text
    val downloadInDock: Boolean = true,
    val podcastShown: Boolean = true,
    val syncYtm: Boolean = false,
    val lanSyncEnabled: Boolean = false,
    val lanSyncPort: Int = 28443,
    /** Opt-in: yt-dlp + ffmpeg helper tools are only fetched/used once this is enabled. */
    val downloaderEnabled: Boolean = false,
)
