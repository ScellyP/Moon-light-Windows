package com.scell.moonlight.desktop.audio

import com.scell.moonlight.audio.AudioEngine
import com.scell.moonlight.audio.PlaybackState
import com.scell.moonlight.model.Track

/**
 * Phase 0 stub for the dual-player vlcj (libvlc) engine wired in Phase 2.
 */
class VlcAudioEngineStub : AudioEngine {
    override var state: PlaybackState = PlaybackState()
        private set

    override fun load(track: Track, autoPlay: Boolean) {
        state = state.copy(
            currentTrack = track,
            isPlaying = autoPlay,
            positionMs = 0L,
            durationMs = (track.durationSec * 1000.0).toLong().coerceAtLeast(0L),
        )
    }

    override fun play() {
        if (state.currentTrack != null && state.volume > 0f) {
            state = state.copy(isPlaying = true)
        }
    }

    override fun pause() {
        state = state.copy(isPlaying = false)
    }

    override fun seekTo(positionMs: Long) {
        state = state.copy(positionMs = positionMs.coerceIn(0L, state.durationMs.coerceAtLeast(0L)))
    }

    override fun setVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        state = state.copy(volume = clamped)
    }

    override fun setSpeed(speed: Float) {
        state = state.copy(speed = speed.coerceIn(0.75f, 2.0f))
    }

    override fun release() {
        state = state.copy(isPlaying = false)
    }
}
