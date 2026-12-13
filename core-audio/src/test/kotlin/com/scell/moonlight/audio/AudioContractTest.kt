package com.scell.moonlight.audio

import kotlin.test.Test
import kotlin.test.assertEquals

class AudioContractTest {
    @Test
    fun defaultPlaybackStateIsStoppedWithNormalSpeed() {
        val state = PlaybackState()
        assertEquals(RepeatMode.OFF, state.repeatMode)
        assertEquals(1.0f, state.speed)
        assertEquals(false, state.isPlaying)
    }
}
