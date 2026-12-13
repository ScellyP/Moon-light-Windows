package com.scell.moonlight.audio

import com.scell.moonlight.model.Track

data class AudioDevice(
    val id: String,
    val description: String,
)

data class PlaybackState(
    val currentTrack: Track? = null,
    val isPlaying: Boolean = false,
    val loading: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volume: Float = 0.8f,
    val speed: Float = 1.0f,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val queueIds: List<String> = emptyList(),
    val queueIndex: Int = -1,
    val loopStartMs: Long? = null,
    val loopEndMs: Long? = null,
    val sleepMinutes: Int = SleepTimer.OFF,
    val nextReady: Boolean = true,
    val backendAvailable: Boolean = true,
    val statusMessage: String? = null,
)

interface AudioBackendListener {
    fun onIsPlayingChanged(isPlaying: Boolean)
    fun onDurationChanged(durationMs: Long)
    fun onEnded()
    fun onError(message: String)
}

/**
 * Dual-player audio backend contract implemented by the desktop audio module.
 */
interface AudioBackend {
    fun isAvailable(): Boolean
    fun setListener(listener: AudioBackendListener?)

    fun load(
        uri: String,
        volumeLinear: Float,
        boostDb: Float = 0f,
        speed: Float = 1.0f,
        startPositionMs: Long = 0L,
        autoPlay: Boolean = true,
    )

    fun crossfadeTo(
        uri: String,
        seconds: Double,
        outVolumeLinear: Float,
        inVolumeLinear: Float,
        boostDb: Float = 0f,
        speed: Float = 1.0f,
    )

    fun isCrossfading(): Boolean
    fun setCrossfadeInVolume(volumeLinear: Float)
    fun cancelCrossfade()

    fun play()
    fun pause()
    fun stop()
    fun seekTo(positionMs: Long)
    fun setVolume(volumeLinear: Float)
    fun setSpeed(speed: Float)
    fun setBoostDb(boostDb: Float)

    fun isPlaying(): Boolean
    fun positionMs(): Long
    fun durationMs(): Long

    fun listOutputDevices(): List<AudioDevice>
    fun setOutputDevice(deviceId: String?): Boolean

    fun release()
}

/**
 * OS media session / hardware media key bridge (Windows SMTC + global hotkeys).
 */
interface MediaSessionBridge {
    fun setCallbacks(
        onPlayPause: () -> Unit,
        onNext: () -> Unit,
        onPrevious: () -> Unit,
        onStop: () -> Unit,
    )

    fun updateMetadata(track: Track?, artBytes: ByteArray?)
    fun updatePlaybackState(isPlaying: Boolean, positionMs: Long, durationMs: Long)
    fun release()
}
