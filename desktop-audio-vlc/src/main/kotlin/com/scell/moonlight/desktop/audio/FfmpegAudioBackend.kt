package com.scell.moonlight.desktop.audio

import com.scell.moonlight.audio.AudioBackend
import com.scell.moonlight.audio.AudioBackendListener
import com.scell.moonlight.audio.AudioDevice
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.Mixer
import javax.sound.sampled.SourceDataLine
import kotlin.concurrent.withLock
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Self-contained dual-deck FFmpeg + JavaSound audio backend.
 * Plays local formats (MP3, M4A, AAC, FLAC, OGG, Opus, WAV, WebM) and HTTPS streams
 * without requiring VLC or any external runtime installed on the system.
 */
class FfmpegAudioBackend : AudioBackend {

    companion object {
        private const val SAMPLE_RATE = FfmpegAudioDecoder.SAMPLE_RATE
        private const val CHANNELS = FfmpegAudioDecoder.CHANNELS
        private const val CHUNK_FRAMES = 960 // 20 ms at 48 kHz
        private const val LINE_BUFFER_BYTES = SAMPLE_RATE * CHANNELS * 2 / 10 // 100 ms hardware buffer
        private const val MIN_FADE_MS = 300L

        internal val OUTPUT_FORMAT = AudioFormat(
            AudioFormat.Encoding.PCM_SIGNED,
            SAMPLE_RATE.toFloat(),
            16,
            CHANNELS,
            CHANNELS * 2,
            SAMPLE_RATE.toFloat(),
            false,
        )
    }

    private class FadeState(
        val outVol: Float,
        @Volatile var inVol: Float,
        val outBoostDb: Float,
        val outSpeed: Float,
        val startMs: Long,
        val fadeMs: Long,
    )

    private val available: Boolean = FfmpegAudioDecoder.ensureNativeLoaded()

    private val decodeLock = ReentrantLock()
    private val stateLock = ReentrantLock()
    private val wakeCondition = stateLock.newCondition()

    private val controlExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "moonlight-audio-control").apply { isDaemon = true }
    }
    private val eventExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "moonlight-audio-events").apply { isDaemon = true }
    }

    private val loadGeneration = AtomicLong(0L)

    @Volatile
    private var listener: AudioBackendListener? = null
    @Volatile
    private var pendingOpeningDecoder: FfmpegAudioDecoder? = null

    private var activeDecoder: FfmpegAudioDecoder? = null
    private var outgoingDecoder: FfmpegAudioDecoder? = null
    private var fadeState: FadeState? = null

    private var playing: Boolean = false
    private var activeVolume: Float = 0.8f
    private var activeBoostDb: Float = 0f
    private var activeSpeed: Float = 1.0f
    private var activeDurationMs: Long = -1L
    private var activePositionMs: Long = -1L

    private var selectedDeviceId: String? = null
    private var deviceSwitchRequested: Boolean = false
    private var released: Boolean = false

    // Owned exclusively by mixerThread
    private var line: SourceDataLine? = null
    private var lineStarted: Boolean = false
    private var framesWrittenToLine: Long = 0L

    private val mixerThread: Thread? = if (available) {
        Thread({ runMixerLoop() }, "moonlight-audio-mixer").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY - 1
            start()
        }
    } else {
        null
    }

    override fun isAvailable(): Boolean = available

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
        if (!available) return
        val gen = loadGeneration.incrementAndGet()
        pendingOpeningDecoder?.abort()

        val clampedVol = volumeLinear.coerceIn(0f, 1f)
        val clampedBoost = boostDb.coerceIn(0f, 12f)
        val clampedSpeed = speed.coerceIn(0.75f, 2.0f)

        controlExecutor.execute {
            if (gen != loadGeneration.get() || isReleased()) return@execute

            // Stop any current playback cleanly before opening next track
            stopAndClearDecks(notifyStop = false)

            val opened = try {
                FfmpegAudioDecoder.open(uri, startPositionMs).also {
                    pendingOpeningDecoder = it
                }
            } catch (t: Throwable) {
                if (gen == loadGeneration.get() && !isReleased()) {
                    emitError(t.message ?: "Playback error")
                }
                return@execute
            }
            pendingOpeningDecoder = null

            if (gen != loadGeneration.get() || isReleased()) {
                opened.close()
                return@execute
            }

            decodeLock.withLock {
                stateLock.withLock {
                    if (gen != loadGeneration.get() || released) {
                        opened.close()
                        return@execute
                    }
                    activeDecoder?.close()
                    outgoingDecoder?.close()
                    outgoingDecoder = null
                    fadeState = null

                    activeDecoder = opened
                    activeVolume = clampedVol
                    activeBoostDb = clampedBoost
                    activeSpeed = clampedSpeed
                    activeDurationMs = opened.durationMs
                    activePositionMs = startPositionMs.coerceAtLeast(0L)
                    playing = autoPlay
                    wakeCondition.signalAll()
                }
            }

            if (opened.durationMs > 0L) {
                emitDurationChanged(opened.durationMs)
            }
            emitIsPlayingChanged(autoPlay)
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
        if (!available) return
        val requestedMs = (seconds * 1000.0).toLong().coerceAtLeast(0L)

        val canFadeNow = stateLock.withLock {
            val cur = activeDecoder
            val rem = if (activeDurationMs > 0L && activePositionMs >= 0L) activeDurationMs - activePositionMs else -1L
            cur != null && playing && requestedMs >= MIN_FADE_MS && rem >= MIN_FADE_MS
        }

        if (!canFadeNow) {
            load(uri, inVolumeLinear, boostDb, speed, 0L, autoPlay = true)
            return
        }

        val gen = loadGeneration.incrementAndGet()
        pendingOpeningDecoder?.abort()

        val clampedOutVol = outVolumeLinear.coerceIn(0f, 1f)
        val clampedInVol = inVolumeLinear.coerceIn(0f, 1f)
        val clampedBoost = boostDb.coerceIn(0f, 12f)
        val clampedSpeed = speed.coerceIn(0.75f, 2.0f)

        controlExecutor.execute {
            if (gen != loadGeneration.get() || isReleased()) return@execute

            val incoming = try {
                FfmpegAudioDecoder.open(uri, 0L).also {
                    pendingOpeningDecoder = it
                }
            } catch (t: Throwable) {
                if (gen == loadGeneration.get() && !isReleased()) {
                    emitError(t.message ?: "Playback error")
                }
                return@execute
            }
            pendingOpeningDecoder = null

            if (gen != loadGeneration.get() || isReleased()) {
                incoming.close()
                return@execute
            }

            decodeLock.withLock {
                stateLock.withLock {
                    if (gen != loadGeneration.get() || released) {
                        incoming.close()
                        return@execute
                    }

                    val oldOut = outgoingDecoder
                    outgoingDecoder = null
                    oldOut?.close()

                    val prev = activeDecoder
                    val rem = if (activeDurationMs > 0L && activePositionMs >= 0L) {
                        activeDurationMs - activePositionMs
                    } else {
                        requestedMs
                    }
                    val fadeMs = min(requestedMs, rem)

                    if (prev != null && playing && fadeMs >= MIN_FADE_MS && !prev.isEof()) {
                        outgoingDecoder = prev
                        fadeState = FadeState(
                            outVol = clampedOutVol,
                            inVol = clampedInVol,
                            outBoostDb = activeBoostDb,
                            outSpeed = activeSpeed,
                            startMs = System.currentTimeMillis(),
                            fadeMs = fadeMs,
                        )
                    } else {
                        prev?.close()
                        fadeState = null
                    }

                    activeDecoder = incoming
                    activeVolume = clampedInVol
                    activeBoostDb = clampedBoost
                    activeSpeed = clampedSpeed
                    activeDurationMs = incoming.durationMs
                    activePositionMs = 0L
                    playing = true
                    wakeCondition.signalAll()
                }
            }

            if (incoming.durationMs > 0L) {
                emitDurationChanged(incoming.durationMs)
            }
            emitIsPlayingChanged(true)
        }
    }

    override fun isCrossfading(): Boolean = stateLock.withLock { fadeState != null }

    override fun setCrossfadeInVolume(volumeLinear: Float) {
        val clamped = volumeLinear.coerceIn(0f, 1f)
        stateLock.withLock {
            activeVolume = clamped
            fadeState?.inVol = clamped
        }
    }

    override fun cancelCrossfade() {
        val hadFade = stateLock.withLock { fadeState != null }
        if (!hadFade) return
        decodeLock.withLock {
            stateLock.withLock {
                val f = fadeState ?: return@withLock
                fadeState = null
                activeVolume = f.inVol
                outgoingDecoder?.close()
                outgoingDecoder = null
            }
        }
    }

    override fun play() {
        val changed = stateLock.withLock {
            if (activeDecoder != null && !playing) {
                playing = true
                wakeCondition.signalAll()
                true
            } else {
                false
            }
        }
        if (changed) emitIsPlayingChanged(true)
    }

    override fun pause() {
        cancelCrossfade()
        val changed = stateLock.withLock {
            if (playing) {
                playing = false
                wakeCondition.signalAll()
                true
            } else {
                false
            }
        }
        if (changed) emitIsPlayingChanged(false)
    }

    override fun stop() {
        loadGeneration.incrementAndGet()
        pendingOpeningDecoder?.abort()
        stopAndClearDecks(notifyStop = true)
    }

    private fun stopAndClearDecks(notifyStop: Boolean) {
        stateLock.withLock {
            activeDecoder?.abort()
            outgoingDecoder?.abort()
        }
        val wasPlaying: Boolean
        decodeLock.withLock {
            stateLock.withLock {
                wasPlaying = playing
                playing = false
                fadeState = null
                activeDecoder?.close()
                activeDecoder = null
                outgoingDecoder?.close()
                outgoingDecoder = null
                activeDurationMs = -1L
                activePositionMs = -1L
                wakeCondition.signalAll()
            }
            flushLineSafely()
        }
        if (notifyStop && wasPlaying) {
            emitIsPlayingChanged(false)
        }
    }

    override fun seekTo(positionMs: Long) {
        cancelCrossfade()
        val target = positionMs.coerceAtLeast(0L)
        decodeLock.withLock {
            val dec = stateLock.withLock { activeDecoder } ?: return
            if (!dec.seekTo(target)) return // seek failed: keep playing where we were instead of faking the position
            stateLock.withLock {
                activePositionMs = target
            }
            flushLineSafely()
        }
    }

    override fun setVolume(volumeLinear: Float) {
        stateLock.withLock {
            activeVolume = volumeLinear.coerceIn(0f, 1f)
        }
    }

    override fun setSpeed(speed: Float) {
        stateLock.withLock {
            activeSpeed = speed.coerceIn(0.75f, 2.0f)
        }
    }

    override fun setBoostDb(boostDb: Float) {
        stateLock.withLock {
            activeBoostDb = boostDb.coerceIn(0f, 12f)
        }
    }

    override fun isPlaying(): Boolean = stateLock.withLock { playing && activeDecoder != null }

    override fun positionMs(): Long = stateLock.withLock { activePositionMs }

    override fun durationMs(): Long = stateLock.withLock { activeDurationMs }

    override fun listOutputDevices(): List<AudioDevice> {
        val lineInfo = DataLine.Info(SourceDataLine::class.java, OUTPUT_FORMAT)
        return try {
            AudioSystem.getMixerInfo().mapNotNull { info ->
                val mixer = try {
                    AudioSystem.getMixer(info)
                } catch (_: Throwable) {
                    null
                } ?: return@mapNotNull null
                if (!mixer.isLineSupported(lineInfo)) return@mapNotNull null
                val desc = info.description?.takeIf { it.isNotBlank() && it != "No Mixer Description" }
                    ?: info.name
                AudioDevice(id = info.name, description = desc)
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    override fun setOutputDevice(deviceId: String?): Boolean {
        val targetInfo = if (deviceId == null) {
            null
        } else {
            val lineInfo = DataLine.Info(SourceDataLine::class.java, OUTPUT_FORMAT)
            val found = AudioSystem.getMixerInfo().firstOrNull { info ->
                info.name == deviceId && try {
                    AudioSystem.getMixer(info).isLineSupported(lineInfo)
                } catch (_: Throwable) {
                    false
                }
            } ?: return false
            found
        }
        stateLock.withLock {
            selectedDeviceId = targetInfo?.name
            deviceSwitchRequested = true
            wakeCondition.signalAll()
        }
        return true
    }

    override fun release() {
        loadGeneration.incrementAndGet()
        pendingOpeningDecoder?.abort()
        val lineToUnblock = stateLock.withLock {
            if (released) return
            released = true
            activeDecoder?.abort()
            outgoingDecoder?.abort()
            playing = false
            wakeCondition.signalAll()
            line
        }
        try {
            lineToUnblock?.flush()
            lineToUnblock?.stop()
        } catch (_: Throwable) {
        }
        try {
            mixerThread?.join(300L)
        } catch (_: InterruptedException) {
        }
        try {
            lineToUnblock?.close()
        } catch (_: Throwable) {
        }
        decodeLock.withLock {
            stateLock.withLock {
                fadeState = null
                activeDecoder?.close()
                activeDecoder = null
                outgoingDecoder?.close()
                outgoingDecoder = null
            }
        }
        controlExecutor.shutdownNow()
        eventExecutor.shutdownNow()
    }

    private fun isReleased(): Boolean = stateLock.withLock { released }

    private fun runMixerLoop() {
        val inFloat = FloatArray(CHUNK_FRAMES * CHANNELS)
        val outFloat = FloatArray(CHUNK_FRAMES * CHANNELS)
        val pcmBytes = ByteArray(CHUNK_FRAMES * CHANNELS * 2)

        try {
            while (true) {
                var dec: FfmpegAudioDecoder? = null
                var outDec: FfmpegAudioDecoder? = null
                var fade: FadeState? = null
                var vol = 0.8f
                var boost = 0f
                var spd = 1.0f
                var switchDev = false
                var devId: String? = null

                var shouldBreak = false
                stateLock.withLock {
                    while (!released && (!playing || activeDecoder == null)) {
                        if (lineStarted) {
                            try {
                                line?.stop()
                            } catch (_: Throwable) {
                            }
                            lineStarted = false
                        }
                        if (deviceSwitchRequested) {
                            closeLineSafely()
                            deviceSwitchRequested = false
                        }
                        wakeCondition.await(50L, TimeUnit.MILLISECONDS)
                    }
                    if (released) {
                        shouldBreak = true
                    } else {
                        dec = activeDecoder
                        outDec = outgoingDecoder
                        fade = fadeState
                        vol = activeVolume
                        boost = activeBoostDb
                        spd = activeSpeed
                        switchDev = deviceSwitchRequested
                        devId = selectedDeviceId
                        if (switchDev) deviceSwitchRequested = false
                    }
                }
                if (shouldBreak) break

                if (switchDev) {
                    closeLineSafely()
                }

                val currentLine = ensureLineOpen(devId)
                if (currentLine == null) {
                    stateLock.withLock {
                        playing = false
                        wakeCondition.signalAll()
                    }
                    emitIsPlayingChanged(false)
                    emitError("No audio output device available")
                    continue
                }
                if (!lineStarted) {
                    currentLine.start()
                    lineStarted = true
                }

                var framesRead = 0
                var reachedEof = false
                var finishFade = false

                decodeLock.withLock {
                    val stillSame = stateLock.withLock { activeDecoder === dec && !released }
                    if (!stillSame || dec == null) {
                        framesRead = -1
                    } else {
                        framesRead = dec!!.readFrames(inFloat, CHUNK_FRAMES, spd)
                        if (framesRead == 0 && dec!!.isEof()) {
                            reachedEof = true
                        } else if (framesRead > 0) {
                            val activeOut = outDec
                            val activeFade = fade
                            if (activeOut != null && activeFade != null) {
                                val elapsed = System.currentTimeMillis() - activeFade.startMs
                                val t = (elapsed.toFloat() / activeFade.fadeMs).coerceIn(0f, 1f)
                                val angle = t * (PI / 2.0).toFloat()
                                val inGain = sin(angle) * activeFade.inVol * dbToLinear(boost)
                                val outGain = cos(angle) * activeFade.outVol * dbToLinear(activeFade.outBoostDb)

                                val outFrames = activeOut.readFrames(outFloat, framesRead, activeFade.outSpeed)
                                val totalSamples = framesRead * CHANNELS
                                val outSamples = outFrames * CHANNELS
                                val useLimiter = boost > 0.05f || activeFade.outBoostDb > 0.05f
                                for (i in 0 until totalSamples) {
                                    val oSample = if (i < outSamples) outFloat[i] * outGain else 0f
                                    val mixed = inFloat[i] * inGain + oSample
                                    inFloat[i] = if (useLimiter) softLimit(mixed) else mixed.coerceIn(-1f, 1f)
                                }
                                if (t >= 1f || activeOut.isEof()) {
                                    finishFade = true
                                }
                            } else {
                                val gain = vol * dbToLinear(boost)
                                val totalSamples = framesRead * CHANNELS
                                val useLimiter = boost > 0.05f
                                for (i in 0 until totalSamples) {
                                    val s = inFloat[i] * gain
                                    inFloat[i] = if (useLimiter) softLimit(s) else s.coerceIn(-1f, 1f)
                                }
                            }

                            val sampleCount = framesRead * CHANNELS
                            floatsToPcm16Le(inFloat, sampleCount, pcmBytes)
                        }
                    }
                }

                if (finishFade) {
                    decodeLock.withLock {
                        stateLock.withLock {
                            val f = fadeState
                            if (f != null) {
                                activeVolume = f.inVol
                                fadeState = null
                            }
                            outgoingDecoder?.close()
                            outgoingDecoder = null
                        }
                    }
                }

                if (framesRead < 0) continue

                if (reachedEof) {
                    try {
                        currentLine.drain()
                    } catch (_: Throwable) {
                    }
                    val endedCurrent = decodeLock.withLock {
                        stateLock.withLock {
                            if (activeDecoder === dec) {
                                playing = false
                                fadeState = null
                                outgoingDecoder?.close()
                                outgoingDecoder = null
                                activeDecoder?.close()
                                activeDecoder = null
                                if (activeDurationMs > 0L) activePositionMs = activeDurationMs
                                wakeCondition.signalAll()
                                true
                            } else {
                                false
                            }
                        }
                    }
                    if (endedCurrent) {
                        emitIsPlayingChanged(false)
                        emitEnded()
                    }
                    continue
                }

                if (framesRead > 0) {
                    val byteCount = framesRead * CHANNELS * 2
                    var written = 0
                    while (written < byteCount && stateLock.withLock { playing && !released && activeDecoder === dec }) {
                        val n = currentLine.write(pcmBytes, written, byteCount - written)
                        if (n <= 0) break
                        written += n
                    }
                    framesWrittenToLine += written / (CHANNELS * 2)

                    val hwQueuedFrames = (framesWrittenToLine - currentLine.longFramePosition).coerceAtLeast(0L)
                    val hwLatencyMs = (hwQueuedFrames * 1000L) / SAMPLE_RATE
                    val curDec = dec
                    if (curDec != null) {
                        stateLock.withLock {
                            if (activeDecoder === curDec) {
                                activePositionMs = (curDec.currentPositionMs - hwLatencyMs).coerceAtLeast(0L)
                            }
                        }
                    }
                }
            }
        } finally {
            closeLineSafely()
        }
    }

    private fun ensureLineOpen(deviceId: String?): SourceDataLine? {
        line?.let { if (it.isOpen) return it }
        val lineInfo = DataLine.Info(SourceDataLine::class.java, OUTPUT_FORMAT)
        return try {
            val newLine = if (deviceId != null) {
                val mixerInfo = AudioSystem.getMixerInfo().firstOrNull { it.name == deviceId }
                if (mixerInfo != null) {
                    AudioSystem.getMixer(mixerInfo).getLine(lineInfo) as SourceDataLine
                } else {
                    AudioSystem.getSourceDataLine(OUTPUT_FORMAT)
                }
            } else {
                AudioSystem.getSourceDataLine(OUTPUT_FORMAT)
            }
            newLine.open(OUTPUT_FORMAT, LINE_BUFFER_BYTES)
            framesWrittenToLine = newLine.longFramePosition
            lineStarted = false
            line = newLine
            newLine
        } catch (_: Throwable) {
            null
        }
    }

    private fun flushLineSafely() {
        try {
            line?.flush()
            line?.let { framesWrittenToLine = it.longFramePosition }
        } catch (_: Throwable) {
        }
    }

    private fun closeLineSafely() {
        val l = line ?: return
        line = null
        lineStarted = false
        framesWrittenToLine = 0L
        try {
            l.stop()
        } catch (_: Throwable) {
        }
        try {
            l.flush()
        } catch (_: Throwable) {
        }
        try {
            l.close()
        } catch (_: Throwable) {
        }
    }

    private fun dbToLinear(db: Float): Float =
        if (db <= 0.001f) 1f else 10.0.pow(db.coerceIn(0f, 12f) / 20.0).toFloat()

    private fun softLimit(x: Float): Float {
        val ax = abs(x)
        if (ax <= 0.9f) return x
        return sign(x) * (0.9f + 0.1f * tanh((ax - 0.9f) / 0.1f))
    }

    private fun floatsToPcm16Le(src: FloatArray, sampleCount: Int, dst: ByteArray) {
        var byteIdx = 0
        for (i in 0 until sampleCount) {
            val v = (src[i].coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767)
            dst[byteIdx++] = (v and 0xFF).toByte()
            dst[byteIdx++] = ((v ushr 8) and 0xFF).toByte()
        }
    }

    private fun emitIsPlayingChanged(isPlaying: Boolean) {
        val l = listener ?: return
        if (!eventExecutor.isShutdown) {
            eventExecutor.execute { l.onIsPlayingChanged(isPlaying) }
        }
    }

    private fun emitDurationChanged(durationMs: Long) {
        val l = listener ?: return
        if (!eventExecutor.isShutdown) {
            eventExecutor.execute { l.onDurationChanged(durationMs) }
        }
    }

    private fun emitEnded() {
        val l = listener ?: return
        if (!eventExecutor.isShutdown) {
            eventExecutor.execute { l.onEnded() }
        }
    }

    private fun emitError(message: String) {
        val l = listener ?: return
        if (!eventExecutor.isShutdown) {
            eventExecutor.execute { l.onError(message) }
        }
    }
}
