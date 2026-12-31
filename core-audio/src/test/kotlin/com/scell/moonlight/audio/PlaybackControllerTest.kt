package com.scell.moonlight.audio

import com.scell.moonlight.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeAudioBackend : AudioBackend {
    var activeListener: AudioBackendListener? = null
    var lastLoadedUri: String? = null
    var crossfadedUri: String? = null
    var currentVolume: Float = 1f
    var playing: Boolean = false
    var posMs: Long = 0L
    var durMs: Long = 10_000L
    var failNextLoad: Boolean = false

    override fun isAvailable(): Boolean = true
    override fun setListener(listener: AudioBackendListener?) {
        activeListener = listener
    }

    override fun load(
        uri: String,
        volumeLinear: Float,
        boostDb: Float,
        speed: Float,
        startPositionMs: Long,
        autoPlay: Boolean,
    ) {
        if (failNextLoad) {
            activeListener?.onError("decode error")
            return
        }
        lastLoadedUri = uri
        currentVolume = volumeLinear
        posMs = startPositionMs
        playing = autoPlay
        activeListener?.onIsPlayingChanged(autoPlay)
        activeListener?.onDurationChanged(durMs)
    }

    override fun crossfadeTo(
        uri: String,
        seconds: Double,
        outVolumeLinear: Float,
        inVolumeLinear: Float,
        boostDb: Float,
        speed: Float,
    ) {
        crossfadedUri = uri
        lastLoadedUri = uri
        currentVolume = inVolumeLinear
        posMs = 0L
        playing = true
    }

    override fun isCrossfading(): Boolean = false
    override fun setCrossfadeInVolume(volumeLinear: Float) {
        currentVolume = volumeLinear
    }
    override fun cancelCrossfade() = Unit
    override fun play() {
        playing = true
        activeListener?.onIsPlayingChanged(true)
    }
    override fun pause() {
        playing = false
        activeListener?.onIsPlayingChanged(false)
    }
    override fun stop() {
        playing = false
    }
    override fun seekTo(positionMs: Long) {
        posMs = positionMs
    }
    override fun setVolume(volumeLinear: Float) {
        currentVolume = volumeLinear
    }
    override fun setSpeed(speed: Float) = Unit
    override fun setBoostDb(boostDb: Float) = Unit
    override fun isPlaying(): Boolean = playing
    override fun positionMs(): Long = posMs
    override fun durationMs(): Long = durMs
    override fun listOutputDevices(): List<AudioDevice> = emptyList()
    override fun setOutputDevice(deviceId: String?): Boolean = false
    override fun release() = Unit
}

class PlaybackControllerTest {
    @TempDir
    lateinit var tempDir: File

    /** Polls instead of a fixed sleep: the controller's ticker can be late on a busy CI runner. */
    private suspend fun waitFor(timeoutMs: Long = 5_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) delay(25L)
    }

    private fun track(id: String) = Track(
        id = id,
        uri = "file:///music/$id.mp3",
        ref = "Songs/$id.mp3",
        title = "Track $id",
        durationSec = 10.0,
    )

    @Test
    fun enforcesVolumeGuardAndPauseAtZeroVolume() = runBlocking {
        val backend = FakeAudioBackend()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = PlaybackController(backend = backend, scope = scope)
        val tracks = listOf(track("1"), track("2"))
        controller.setLibrary(tracks)

        controller.setVolume(0f)
        controller.play(listOf("1", "2"), "1")
        assertFalse(controller.state.value.isPlaying)
        assertEquals("Volume is 0", controller.state.value.statusMessage)

        controller.setVolume(0.8f)
        controller.play(listOf("1", "2"), "1")
        assertTrue(controller.state.value.isPlaying)
        assertNull(controller.state.value.statusMessage)

        controller.pauseAtZeroVolume = true
        controller.setVolume(0f)
        assertFalse(controller.state.value.isPlaying)
        controller.release()
    }

    @Test
    fun supportsAbLoopCrossfadeErrorStreakAndResumeRestore() = runBlocking {
        val resumeFile = File(tempDir, "resume.json")
        val backend = FakeAudioBackend()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = PlaybackController(
            backend = backend,
            resumeStore = ResumeStore(resumeFile),
            scope = scope,
        )
        val tracks = listOf(track("1"), track("2"))
        controller.setLibrary(tracks)
        controller.play(listOf("1", "2"), "1")

        // A-B loop sets A at 1000ms and B at 3000ms
        backend.posMs = 1000L
        controller.cycleLoop()
        backend.posMs = 3000L
        controller.cycleLoop()
        assertEquals(1000L, controller.state.value.loopStartMs)
        assertEquals(3000L, controller.state.value.loopEndMs)

        // Wait briefly for ticker to loop back to A when pos >= B
        waitFor { backend.posMs == 1000L }
        assertEquals(1000L, backend.posMs)
        controller.cycleLoop() // clear A-B loop

        // Trigger crossfade near end of track 1 -> track 2
        controller.crossfadeSeconds = 4
        backend.posMs = 8000L // remaining 2000ms <= 4500ms window
        waitFor { backend.crossfadedUri != null && controller.state.value.currentTrack?.id == "2" }
        assertEquals("file:///music/2.mp3", backend.crossfadedUri)
        assertEquals("2", controller.state.value.currentTrack?.id)

        // Error streak guard stops after cycling through queue once
        controller.cycleRepeat() // ALL
        backend.failNextLoad = true
        backend.activeListener?.onError("broken")
        assertFalse(controller.state.value.isPlaying)
        controller.release()

        // Restore into a fresh controller
        val backend2 = FakeAudioBackend()
        val restored = PlaybackController(
            backend = backend2,
            resumeStore = ResumeStore(resumeFile),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
        restored.setLibrary(tracks)
        assertEquals("2", restored.state.value.currentTrack?.id)
        restored.release()
    }

    @Test
    fun statusMessagesAutoClear() = runBlocking {
        val backend = FakeAudioBackend()
        val controller = PlaybackController(
            backend = backend,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
        controller.setLibrary(listOf(track("1")))
        controller.setVolume(0f)
        controller.play(listOf("1"), "1")
        assertEquals("Volume is 0", controller.state.value.statusMessage)
        waitFor(timeoutMs = 5_000L) { controller.state.value.statusMessage == null }
        assertNull(controller.state.value.statusMessage)
        controller.release()
    }
}
