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
    CURATED,
}

data class Playlist(
    val id: String,
    val name: String,
    val description: String = "",
    val artwork: String? = null,
    val privacy: String = "private",
    val source: PlaylistSource = PlaylistSource.USER,
    val createdAt: String = "",
    val updatedAt: String = "",
    val songs: List<PlaylistSong> = emptyList(),
    val excluded: List<String> = emptyList(),
)
