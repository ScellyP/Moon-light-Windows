package com.scell.moonlight.audio

import com.scell.moonlight.model.Track

enum class RepeatMode {
    OFF,
    ALL,
    ONE,
}

data class PlaybackState(
    val currentTrack: Track? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volume: Float = 0.8f,
    val speed: Float = 1.0f,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
)

/**
 * Platform audio abstraction implemented by desktop-audio-vlc in Phase 2.
 */
interface AudioEngine {
    val state: PlaybackState
    fun load(track: Track, autoPlay: Boolean = true)
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    fun setVolume(volume: Float)
    fun setSpeed(speed: Float)
    fun release()
}
