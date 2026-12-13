package com.scell.moonlight.desktop.audio

import com.scell.moonlight.model.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VlcAudioEngineStubTest {
    @Test
    fun volumeGuardPreventsPlaybackAtZeroVolume() {
        val engine = VlcAudioEngineStub()
        val track = Track(id = "1", uri = "file:///demo.mp3", ref = "Songs/demo.mp3", title = "Demo", durationSec = 180.0)
        engine.setVolume(0f)
        engine.load(track, autoPlay = false)
        engine.play()
        assertFalse(engine.state.isPlaying)

        engine.setVolume(0.75f)
        engine.play()
        assertTrue(engine.state.isPlaying)
        assertEquals(180_000L, engine.state.durationMs)
    }
}
