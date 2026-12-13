package com.scell.moonlight.desktop.audio

import com.scell.moonlight.audio.AudioBackend
import com.scell.moonlight.audio.AudioBackendListener
import com.scell.moonlight.audio.AudioDevice
import com.sun.jna.NativeLibrary
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import uk.co.caprica.vlcj.player.base.Equalizer
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Dual-player vlcj (libvlc) audio backend supporting local formats, HTTPS streams,
 * equal-power crossfade, preamp boost, speed control, and output device switching.
 */
class VlcAudioBackend(
    extraSearchPaths: List<File> = defaultVlcSearchPaths(),
) : AudioBackend {

    companion object {
        private const val STEP_MS = 40L
        private const val MIN_FADE_MS = 300L
        private const val READY_WAIT_MS = 1500L

        fun defaultVlcSearchPaths(): List<File> {
            val paths = ArrayList<File>()
            val appDir = System.getProperty("jpackage.app-path")?.let { File(it).parentFile }
            if (appDir != null) paths.add(File(appDir, "vlc"))
            System.getenv("APPDATA")?.takeIf { it.isNotBlank() }?.let {
                paths.add(File(it, "Moonlight\\vlc"))
            }
            paths.add(File("C:\\Program Files\\VideoLAN\\VLC"))
            paths.add(File("C:\\Program Files (x86)\\VideoLAN\\VLC"))
            return paths
        }

        fun discoverLibVlc(extraPaths: List<File> = defaultVlcSearchPaths()): Boolean {
            for (dir in extraPaths) {
                if (dir.isDirectory && File(dir, "libvlc.dll").isFile) {
                    NativeLibrary.addSearchPath("libvlc", dir.absolutePath)
                    NativeLibrary.addSearchPath("libvlccore", dir.absolutePath)
                    return true
                }
            }
            return try {
                NativeDiscovery().discover()
            } catch (_: Throwable) {
                false
            }
        }
    }

    private class FadeState(
        val outgoing: MediaPlayer,
        val incoming: MediaPlayer,
        val outVol: Float,
        @Volatile var inVol: Float,
        val requestedMs: Long,
        val createdMs: Long,
        var startMs: Long = -1L,
        var fadeMs: Long = 0L,
    )

    private val executor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "moonlight-vlc-worker").apply { isDaemon = true }
    }

    private val factory: MediaPlayerFactory?
    private var active: MediaPlayer? = null
    private var spare: MediaPlayer? = null
    private var equalizer: Equalizer? = null

    @Volatile
    private var listener: AudioBackendListener? = null
    @Volatile
    private var fading: FadeState? = null
    private var fadeFuture: ScheduledFuture<*>? = null
    @Volatile
    private var currentBoostDb: Float = 0f

    init {
        factory = if (discoverLibVlc(extraSearchPaths)) {
            try {
                MediaPlayerFactory("--no-video", "--quiet").also { f ->
                    equalizer = try {
                        f.equalizer().newEqualizer()
                    } catch (_: Throwable) {
                        null
                    }
                    active = createPlayer(f).also { attachListener(it) }
                }
            } catch (_: Throwable) {
                null
            }
        } else {
            null
        }
    }

    private fun createPlayer(f: MediaPlayerFactory): MediaPlayer = f.mediaPlayers().newMediaPlayer()

    private val eventAdapter = object : MediaPlayerEventAdapter() {
        override fun playing(mediaPlayer: MediaPlayer) {
            if (mediaPlayer === active) listener?.onIsPlayingChanged(true)
        }

        override fun paused(mediaPlayer: MediaPlayer) {
            if (mediaPlayer === active) listener?.onIsPlayingChanged(false)
        }

        override fun stopped(mediaPlayer: MediaPlayer) {
            if (mediaPlayer === active) listener?.onIsPlayingChanged(false)
        }

        override fun lengthChanged(mediaPlayer: MediaPlayer, newLength: Long) {
            if (mediaPlayer === active && newLength > 0L) listener?.onDurationChanged(newLength)
        }

        override fun finished(mediaPlayer: MediaPlayer) {
            if (mediaPlayer === active) {
                executor.execute { listener?.onEnded() }
            }
        }

        override fun error(mediaPlayer: MediaPlayer) {
            if (mediaPlayer === active) {
                executor.execute { listener?.onError("Playback error") }
            }
        }
    }

    private fun attachListener(p: MediaPlayer) {
        p.events().addMediaPlayerEventListener(eventAdapter)
    }

    private fun detachListener(p: MediaPlayer) {
        p.events().removeMediaPlayerEventListener(eventAdapter)
    }

    override fun isAvailable(): Boolean = factory != null && active != null

    override fun setListener(listener: AudioBackendListener?) {
        this.listener = listener
    }

    override fun load(
        uri: String,
        volumeLinear: Float,
        boostDb: Float,
        speed: Float,
        startPositionMs: Long,
        autoPlay: Boolean,
    ) {
        val p = active ?: return
        finishCrossfadeNow()
        currentBoostDb = boostDb
        applyBoost(p, boostDb)
        p.audio().setVolume(toVlcVolume(volumeLinear))
        p.controls().setRate(speed.coerceIn(0.75f, 2.0f))

        val options = if (startPositionMs > 0L) {
            arrayOf(":start-time=${startPositionMs / 1000.0}")
        } else {
            emptyArray()
        }
        if (autoPlay) {
            p.media().play(uri, *options)
        } else {
            p.media().prepare(uri, *options)
        }
    }

    override fun crossfadeTo(
        uri: String,
        seconds: Double,
        outVolumeLinear: Float,
        inVolumeLinear: Float,
        boostDb: Float,
        speed: Float,
    ) {
        val f = factory ?: return
        val out = active ?: return
        finishCrossfadeNow()

        val requestedMs = (seconds * 1000.0).toLong().coerceAtLeast(0L)
        val dur = out.status().length()
        val pos = out.status().time()
        val remaining = if (dur > 0L && pos >= 0L) dur - pos else -1L
        val canFade = requestedMs > 0L && out.status().isPlaying && remaining >= MIN_FADE_MS

        if (!canFade) {
            load(uri, inVolumeLinear, boostDb, speed, 0L, autoPlay = true)
            return
        }

        val inc = spare ?: createPlayer(f).also { spare = it }
        spare = null
        detachListener(out)
        attachListener(inc)
        active = inc

        currentBoostDb = boostDb
        applyBoost(inc, boostDb)
        inc.audio().setVolume(0)
        inc.controls().setRate(speed.coerceIn(0.75f, 2.0f))
        inc.media().play(uri)

        val fade = FadeState(
            outgoing = out,
            incoming = inc,
            outVol = outVolumeLinear.coerceIn(0f, 1f),
            inVol = inVolumeLinear.coerceIn(0f, 1f),
            requestedMs = requestedMs,
            createdMs = System.currentTimeMillis(),
        )
        fading = fade
        fadeFuture = executor.scheduleAtFixedRate({ tickFade() }, 0L, STEP_MS, TimeUnit.MILLISECONDS)
    }

    private fun tickFade() {
        val f = fading ?: return
        val now = System.currentTimeMillis()
        if (f.startMs < 0L) {
            val ready = f.incoming.status().isPlaying
            if (!ready && now - f.createdMs < READY_WAIT_MS) return
            val dur = f.outgoing.status().length()
            val pos = f.outgoing.status().time()
            val left = if (dur > 0L && pos >= 0L) dur - pos else f.requestedMs
            f.fadeMs = min(f.requestedMs, left)
            if (f.fadeMs < MIN_FADE_MS) {
                finishCrossfadeNow()
                return
            }
            f.startMs = now
        }

        val t = ((now - f.startMs).toFloat() / f.fadeMs).coerceIn(0f, 1f)
        val angle = t * (PI / 2.0).toFloat()
        f.incoming.audio().setVolume(toVlcVolume(sin(angle) * f.inVol))
        f.outgoing.audio().setVolume(toVlcVolume(cos(angle) * f.outVol))
        if (t >= 1f) finishCrossfadeNow()
    }

    private fun finishCrossfadeNow() {
        fadeFuture?.cancel(false)
        fadeFuture = null
        val f = fading ?: return
        fading = null
        f.incoming.audio().setVolume(toVlcVolume(f.inVol))
        f.outgoing.audio().setVolume(0)
        try {
            f.outgoing.controls().stop()
        } catch (_: Throwable) {
        }
        spare = f.outgoing
    }

    override fun isCrossfading(): Boolean = fading != null

    override fun setCrossfadeInVolume(volumeLinear: Float) {
        fading?.inVol = volumeLinear.coerceIn(0f, 1f)
    }

    override fun cancelCrossfade() {
        finishCrossfadeNow()
    }

    override fun play() {
        active?.controls()?.play()
    }

    override fun pause() {
        finishCrossfadeNow()
        active?.controls()?.setPause(true)
    }

    override fun stop() {
        finishCrossfadeNow()
        active?.controls()?.stop()
    }

    override fun seekTo(positionMs: Long) {
        finishCrossfadeNow()
        active?.controls()?.setTime(positionMs.coerceAtLeast(0L))
    }

    override fun setVolume(volumeLinear: Float) {
        active?.audio()?.setVolume(toVlcVolume(volumeLinear))
    }

    override fun setSpeed(speed: Float) {
        active?.controls()?.setRate(speed.coerceIn(0.75f, 2.0f))
    }

    override fun setBoostDb(boostDb: Float) {
        currentBoostDb = boostDb
        active?.let { applyBoost(it, boostDb) }
    }

    override fun isPlaying(): Boolean = active?.status()?.isPlaying ?: false

    override fun positionMs(): Long = active?.status()?.time()?.takeIf { it >= 0L } ?: -1L

    override fun durationMs(): Long = active?.status()?.length()?.takeIf { it > 0L } ?: -1L

    override fun listOutputDevices(): List<AudioDevice> {
        val devices = active?.audio()?.outputDevices() ?: return emptyList()
        return devices.mapNotNull { d ->
            val id = d.deviceId ?: return@mapNotNull null
            AudioDevice(id = id, description = d.longName ?: id)
        }
    }

    override fun setOutputDevice(deviceId: String?): Boolean {
        val p = active ?: return false
        return try {
            p.audio().setOutputDevice(null, deviceId)
            true
        } catch (_: Throwable) {
            false
        }
    }

    override fun release() {
        finishCrossfadeNow()
        executor.shutdownNow()
        active?.let {
            detachListener(it)
            try {
                it.controls().stop()
                it.release()
            } catch (_: Throwable) {
            }
        }
        spare?.let {
            try {
                it.controls().stop()
                it.release()
            } catch (_: Throwable) {
            }
        }
        active = null
        spare = null
        factory?.release()
    }

    private fun applyBoost(player: MediaPlayer, boostDb: Float) {
        val eq = equalizer ?: return
        try {
            if (boostDb > 0.05f) {
                eq.setPreamp(boostDb.coerceIn(0f, 12f))
                player.audio().setEqualizer(eq)
            } else {
                player.audio().setEqualizer(null)
            }
        } catch (_: Throwable) {
        }
    }

    private fun toVlcVolume(linear: Float): Int = (linear.coerceIn(0f, 1f) * 100f).roundToInt().coerceIn(0, 100)
}
