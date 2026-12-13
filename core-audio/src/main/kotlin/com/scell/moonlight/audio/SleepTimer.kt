package com.scell.moonlight.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Sleep timer (Off, 15, 30, 60 min, or End of track) with 20-second linear fade-out.
 * Ported from Moonlight Android (SleepTimer.kt).
 */
class SleepTimer(private val nowMs: () -> Long = { System.currentTimeMillis() }) {
    companion object {
        const val OFF = 0
        const val END_OF_TRACK = -1
        const val FADE_MS = 20_000L
    }

    private val _minutes = MutableStateFlow(OFF)
    val minutesFlow: StateFlow<Int> = _minutes.asStateFlow()

    val minutes: Int get() = _minutes.value
    private var deadlineMs: Long = 0L

    fun set(value: Int) {
        _minutes.value = value
        deadlineMs = if (value > 0) nowMs() + value * 60_000L else 0L
    }

    fun clear() = set(OFF)

    fun remainingMs(): Long? = if (_minutes.value > 0) deadlineMs - nowMs() else null

    fun fadeMultiplier(): Float {
        val left = remainingMs() ?: return 1f
        if (left <= 0L) return 0f
        if (left <= FADE_MS) return (left.toFloat() / FADE_MS).coerceIn(0f, 1f)
        return 1f
    }

    fun label(): String = when (_minutes.value) {
        OFF -> "Off"
        END_OF_TRACK -> "End of track"
        else -> "${_minutes.value} min"
    }
}
