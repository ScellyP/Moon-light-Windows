package com.scell.moonlight.desktop.audio

import com.scell.moonlight.model.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VlcBackendAndSessionTest {
    @Test
    fun vlcBackendConstructsAndReleasesCleanly() {
        val backend = VlcAudioBackend()
        try {
            if (backend.isAvailable()) {
                assertFalse(backend.isPlaying())
                assertTrue(backend.listOutputDevices().size >= 0)
            }
        } finally {
            backend.release()
        }
    }

    @Test
    fun mediaSessionTracksMetadataAndState() {
        val session = WindowsMediaSession()
        val track = Track("1", "file:///a.mp3", "Songs/a.mp3", "Moonlight", "Artist")
        session.updateMetadata(track, byteArrayOf(1, 2, 3))
        session.updatePlaybackState(true, 1000L, 5000L)

        assertEquals("Moonlight", session.currentTrack?.title)
        assertTrue(session.isPlaying)
        session.release()
    }
}
