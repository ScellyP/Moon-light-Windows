package com.scell.moonlight.audio

import com.scell.moonlight.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.min

/**
 * Full desktop playback orchestrator matching Moonlight Android (PlayerController.kt):
 * owns [PlayQueue], [SleepTimer], A-B repeat, equal-power crossfade triggers, volume guard,
 * errorStreak auto-skip, resume persistence, and OS media session updates.
 */
class PlaybackController(
    private val backend: AudioBackend,
    private val resumeStore: ResumeStore? = null,
    private val mediaSession: MediaSessionBridge? = null,
    private val sleepTimer: SleepTimer = SleepTimer(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val trackCoverLoader: (Track) -> ByteArray? = { null },
    private val streamUrlResolver: suspend (Track) -> String? = { null },
    private val onInvalidateStream: (String) -> Boolean = { false },
    private val gainResolver: (Track) -> Gain = { Gain(1f, 0f) },
    private val speedResolver: (Track) -> Float = { 1.0f },
    private val onTrackStarted: (Track) -> Unit = {},
    private val onTrackFinished: (Track) -> Unit = {},
) {
    data class Gain(val volumeScale: Float, val boostDb: Float)

    private val queue = PlayQueue()
    private val _state = MutableStateFlow(
        PlaybackState(
            backendAvailable = backend.isAvailable(),
            volume = resumeStore?.load()?.volume ?: 0.8f,
        ),
    )
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private var tracksById: Map<String, Track> = emptyMap()
    private var tracksByRef: Map<String, Track> = emptyMap()
    private var externalTrackLookup: (String) -> Track? = { null }

    var crossfadeSeconds: Int = 0
    var pauseAtZeroVolume: Boolean = false

    private var userVolume: Float = _state.value.volume
    private var gainScale: Float = 1f
    private var currentGain: Gain = Gain(1f, 0f)
    private var resumeSeekPending: Pair<String, Long>? = null
    private var loadToken: Long = 0L
    @Volatile
    private var loadingStream: Boolean = false
    @Volatile
    private var loadPending: Boolean = false
    private var xfArmedFor: String? = null
    private var xfBusy: Boolean = false
    private var errorStreak: Int = 0
    private var tickerJob: Job? = null
    private var statusClearJob: Job? = null
    private var statusClearToken: Long = 0L
    private var saveTick: Int = 0

    init {
        backend.setListener(
            object : AudioBackendListener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    _state.value = _state.value.copy(isPlaying = isPlaying)
                    if (isPlaying) {
                        errorStreak = 0
                        startTicker()
                    } else {
                        stopTicker()
                        saveResume()
                    }
                    mediaSession?.updatePlaybackState(isPlaying, _state.value.positionMs, _state.value.durationMs)
                }

                override fun onDurationChanged(durationMs: Long) {
                    if (durationMs > 0L) {
                        _state.value = _state.value.copy(durationMs = durationMs)
                    }
                }

                override fun onEnded() {
                    handleEnded()
                }

                override fun onError(message: String) {
                    handlePlayerError(message)
                }
            },
        )
        mediaSession?.setCallbacks(
            onPlayPause = { togglePlay() },
            onNext = { next() },
            onPrevious = { previous() },
            onStop = { pause() },
        )
    }

    fun setExternalTrackLookup(lookup: (String) -> Track?) {
        externalTrackLookup = lookup
    }

    private fun findTrack(id: String): Track? = tracksById[id] ?: externalTrackLookup(id)

    fun setLibrary(tracks: List<Track>) {
        tracksById = tracks.associateBy { it.id }
        tracksByRef = tracks.associateBy { it.ref }
        restoreResumeIfNeeded()
    }

    fun trackById(id: String): Track? = findTrack(id)

    fun play(ids: List<String>, startId: String) {
        if (refuseAtZeroVolume()) return
        queue.buildFrom(ids, startId)
        if (!queue.shuffle) queue.jumpTo(startId)
        queue.current?.let { load(it, autoPlay = true) }
    }

    fun playFrom(ids: List<String>, startId: String, positionMs: Long) {
        resumeSeekPending = startId to positionMs.coerceAtLeast(0L)
        play(ids, startId)
    }

    fun startShuffle(ids: List<String>) {
        if (refuseAtZeroVolume()) return
        val first = queue.startNewShuffle(ids, _state.value.currentTrack?.id) ?: return
        publishQueue()
        load(first, autoPlay = true)
    }

    fun togglePlay() {
        if (loadingStream && !_state.value.isPlaying) return
        if (_state.value.isPlaying) {
            pause()
        } else {
            if (refuseAtZeroVolume()) return
            val pending = resumeSeekPending
            val cur = _state.value.currentTrack
            if (cur != null && pending != null && pending.first == cur.id && backend.durationMs() <= 0L) {
                load(cur.id, autoPlay = true)
            } else if (cur != null && (backend.durationMs() > 0L || backend.positionMs() > 0L)) {
                backend.play()
                _state.value = _state.value.copy(isPlaying = backend.isPlaying())
            } else {
                queue.current?.let { load(it, autoPlay = true) }
            }
        }
    }

    fun pause() {
        backend.cancelCrossfade()
        backend.pause()
        _state.value = _state.value.copy(isPlaying = false)
        saveResume()
    }

    fun next() {
        if (refuseAtZeroVolume()) return
        val id = queue.advance(ignoreRepeatOne = true) ?: return
        load(id, autoPlay = true)
    }

    fun previous() {
        val pos = currentPositionMs()
        if (pos > 3000L) {
            seekTo(0L)
            return
        }
        if (refuseAtZeroVolume()) return
        queue.previous()?.let { load(it, autoPlay = true) }
    }

    fun playQueueIndex(index: Int) {
        if (index == queue.index) return
        if (refuseAtZeroVolume()) return
        queue.seekIndex(index)?.let { load(it, autoPlay = true) }
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceIn(0L, _state.value.durationMs.coerceAtLeast(positionMs.coerceAtLeast(0L)))
        backend.cancelCrossfade()
        backend.seekTo(clamped)
        _state.value = _state.value.copy(positionMs = clamped)
        mediaSession?.updatePlaybackState(_state.value.isPlaying, clamped, _state.value.durationMs)
    }

    fun setVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        val wentToZero = clamped <= 0f && userVolume > 0f
        userVolume = clamped
        _state.value = _state.value.copy(
            volume = clamped,
            statusMessage = if (clamped > 0f && _state.value.statusMessage == "Volume is 0") null else _state.value.statusMessage,
        )
        applyEffectiveVolume()
        if (wentToZero && pauseAtZeroVolume && _state.value.isPlaying) {
            pause()
        }
        saveResume()
    }

    fun toggleShuffle() {
        queue.setShuffle(!queue.shuffle, _state.value.currentTrack?.id)
        publishQueue()
    }

    fun cycleRepeat() {
        queue.cycleRepeat()
        publishQueue()
    }

    fun loopSong(id: String, contextIds: List<String>): Boolean {
        val looping = _state.value.currentTrack?.id == id && _state.value.repeatMode == RepeatMode.ONE
        if (looping) {
            queue.setRepeat(RepeatMode.OFF)
            publishQueue()
            return false
        }
        if (_state.value.currentTrack?.id != id) {
            play(if (id in contextIds) contextIds else listOf(id), id)
        }
        queue.setRepeat(RepeatMode.ONE)
        publishQueue()
        return true
    }

    fun addNext(id: String): Boolean {
        if (findTrack(id) == null) return false
        val ok = queue.addNext(id)
        publishQueue()
        return ok
    }

    fun moveInQueue(from: Int, to: Int): Boolean {
        val ok = queue.move(from, to)
        if (ok) publishQueue()
        return ok
    }

    fun removeFromQueue(id: String): Boolean {
        val ok = queue.remove(id)
        if (ok) publishQueue()
        return ok
    }

    fun cycleLoop() {
        val pos = currentPositionMs()
        val s = _state.value
        when {
            s.loopStartMs == null -> _state.value = s.copy(loopStartMs = pos)
            s.loopEndMs == null -> if (pos > s.loopStartMs + 500L) _state.value = s.copy(loopEndMs = pos)
            else -> _state.value = s.copy(loopStartMs = null, loopEndMs = null)
        }
    }

    fun clearLoop() {
        _state.value = _state.value.copy(loopStartMs = null, loopEndMs = null)
    }

    fun setSleepTimer(minutes: Int) {
        sleepTimer.set(minutes)
        _state.value = _state.value.copy(sleepMinutes = sleepTimer.minutes)
        applyEffectiveVolume()
    }

    fun refreshGain() {
        val track = _state.value.currentTrack ?: return
        scope.launch {
            val g = gainResolver(track)
            if (_state.value.currentTrack?.id == track.id) {
                currentGain = g
                gainScale = g.volumeScale.coerceIn(0f, 1f)
                backend.setBoostDb(g.boostDb)
                applyEffectiveVolume()
            }
        }
    }

    fun refreshSpeed() {
        val track = _state.value.currentTrack ?: return
        val speed = speedResolver(track).coerceIn(0.75f, 2.0f)
        backend.setSpeed(speed)
        _state.value = _state.value.copy(speed = speed)
    }

    @Synchronized
    private fun setStatusMessage(message: String?, autoClearMs: Long = 4000L) {
        statusClearJob?.cancel()
        val token = ++statusClearToken
        _state.value = _state.value.copy(statusMessage = message)
        if (message != null && autoClearMs > 0L) {
            statusClearJob = scope.launch {
                delay(autoClearMs)
                clearStatusMessageIfToken(token, message)
            }
        }
    }

    @Synchronized
    private fun clearStatusMessageIfToken(token: Long, message: String) {
        if (statusClearToken == token && _state.value.statusMessage == message) {
            _state.value = _state.value.copy(statusMessage = null)
        }
    }

    fun clearStatusMessage() {
        setStatusMessage(null, autoClearMs = 0L)
    }

    fun release() {
        stopTicker()
        statusClearJob?.cancel()
        saveResume()
        backend.release()
        mediaSession?.release()
        scope.cancel()
    }

    private fun refuseAtZeroVolume(): Boolean {
        if (userVolume <= 0f) {
            setStatusMessage("Volume is 0", autoClearMs = 3500L)
            return true
        }
        return false
    }

    private fun effectiveLinearVolume(): Float {
        val sleepMult = sleepTimer.fadeMultiplier()
        return (userVolume * gainScale * sleepMult).coerceIn(0f, 1f)
    }

    private fun applyEffectiveVolume() {
        val vol = effectiveLinearVolume()
        if (backend.isCrossfading()) {
            backend.setCrossfadeInVolume(vol)
        } else {
            backend.setVolume(vol)
        }
    }

    private fun currentPositionMs(): Long =
        backend.positionMs().takeIf { it >= 0L } ?: _state.value.positionMs

    private fun load(id: String, autoPlay: Boolean) {
        val track = findTrack(id) ?: return
        val isOnline = track.id.startsWith("yt:")
        enterTrack(track)
        if (isOnline) {
            backend.cancelCrossfade()
            backend.pause()
        }
        loadingStream = isOnline
        loadPending = true
        _state.value = _state.value.copy(loading = isOnline)
        setStatusMessage(null, autoClearMs = 0L)

        val token = ++loadToken
        scope.launch {
            val streamUrl = if (isOnline) streamUrlResolver(track) else null
            val art = trackCoverLoader(track)
            val gain = gainResolver(track)
            val speed = speedResolver(track).coerceIn(0.75f, 2.0f)

            if (token != loadToken) return@launch
            loadPending = false
            loadingStream = false
            if (isOnline && streamUrl == null) {
                _state.value = _state.value.copy(
                    loading = false,
                    isPlaying = false,
                )
                setStatusMessage("Could not stream \"${track.title}\"")
                return@launch
            }

            currentGain = gain
            gainScale = gain.volumeScale.coerceIn(0f, 1f)
            val seekMs = resumeSeekPending?.let { (rid, ms) -> if (rid == track.id) ms else 0L } ?: 0L
            resumeSeekPending = null

            backend.cancelCrossfade()
            _state.value = _state.value.copy(
                loading = false,
                speed = speed,
                positionMs = seekMs,
            )
            mediaSession?.updateMetadata(track, art)
            backend.load(
                uri = streamUrl ?: track.uri,
                volumeLinear = effectiveLinearVolume(),
                boostDb = gain.boostDb,
                speed = speed,
                startPositionMs = seekMs,
                autoPlay = autoPlay,
            )
            if (token == loadToken && !backend.isAvailable()) {
                _state.value = _state.value.copy(isPlaying = false)
            }
            mediaSession?.updatePlaybackState(_state.value.isPlaying, seekMs, _state.value.durationMs)
        }
    }

    private fun enterTrack(track: Track) {
        xfArmedFor = null
        val durationMs = (track.durationSec * 1000.0).toLong().coerceAtLeast(0L)
        _state.value = _state.value.copy(
            currentTrack = track,
            positionMs = 0L,
            durationMs = durationMs,
            loopStartMs = null,
            loopEndMs = null,
        )
        queue.noteStarted(track.id)
        publishQueue()
        saveResume()
        onTrackStarted(track)
    }

    private fun publishQueue() {
        _state.value = _state.value.copy(
            shuffleEnabled = queue.shuffle,
            repeatMode = queue.repeat,
            queueIndex = queue.index,
            queueIds = queue.order,
        )
        saveResume()
    }

    private fun handleEnded() {
        if (loadPending) return
        val cur = _state.value.currentTrack
        val dur = backend.durationMs().takeIf { it > 0L } ?: _state.value.durationMs
        val pos = currentPositionMs()
        if (cur != null && (dur <= 0L || pos >= dur - 3000L)) {
            onTrackFinished(cur)
        }
        if (sleepTimer.minutes == SleepTimer.END_OF_TRACK) {
            sleepTimer.clear()
            _state.value = _state.value.copy(sleepMinutes = SleepTimer.OFF, isPlaying = false)
            return
        }
        val nextId = queue.advance()
        if (nextId == null) {
            _state.value = _state.value.copy(isPlaying = false)
            return
        }
        load(nextId, autoPlay = true)
    }

    private fun handlePlayerError(message: String) {
        val cur = _state.value.currentTrack?.id
        if (cur != null && cur.startsWith("yt:") && onInvalidateStream(cur)) {
            load(cur, autoPlay = true)
            return
        }
        if (++errorStreak > maxOf(queue.order.size, 1)) {
            errorStreak = 0
            backend.stop()
            _state.value = _state.value.copy(isPlaying = false)
            setStatusMessage(message)
            return
        }
        val nextId = queue.advance(ignoreRepeatOne = true)
        if (nextId == null) {
            backend.stop()
            _state.value = _state.value.copy(isPlaying = false)
            setStatusMessage(message)
            return
        }
        load(nextId, autoPlay = true)
    }

    private fun startTicker() {
        if (tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            while (isActive && _state.value.isPlaying) {
                val pos = currentPositionMs().coerceAtLeast(0L)
                val dur = backend.durationMs().takeIf { it > 0L } ?: _state.value.durationMs
                _state.value = _state.value.copy(positionMs = pos, durationMs = dur)

                applySleepTimer(pos)
                applyLoop(pos)
                maybeCrossfade(pos, dur)

                if (++saveTick >= 16) {
                    saveTick = 0
                    saveResume()
                }
                delay(300L)
            }
        }
    }

    private fun stopTicker() {
        tickerJob?.cancel()
        tickerJob = null
    }

    private fun applySleepTimer(pos: Long) {
        val left = sleepTimer.remainingMs() ?: return
        if (left <= 0L) {
            backend.cancelCrossfade()
            backend.pause()
            sleepTimer.clear()
            backend.setVolume(effectiveLinearVolume())
            _state.value = _state.value.copy(
                sleepMinutes = SleepTimer.OFF,
                isPlaying = false,
                positionMs = pos,
            )
        } else if (left <= SleepTimer.FADE_MS && !backend.isCrossfading()) {
            backend.setVolume(effectiveLinearVolume())
        }
    }

    private fun applyLoop(pos: Long) {
        val a = _state.value.loopStartMs ?: return
        val b = _state.value.loopEndMs ?: return
        if (pos >= b) {
            backend.seekTo(a)
            _state.value = _state.value.copy(positionMs = a)
        }
    }

    private fun maybeCrossfade(pos: Long, durationMs: Long) {
        val secs = crossfadeSeconds
        val cur = _state.value.currentTrack ?: return
        if (secs <= 0 || xfBusy || xfArmedFor == cur.id || !_state.value.isPlaying || durationMs <= 0L) return
        if (queue.repeat == RepeatMode.ONE || sleepTimer.minutes == SleepTimer.END_OF_TRACK || _state.value.loopEndMs != null) return
        val sec = min(secs.toDouble(), durationMs / 2000.0)
        sleepTimer.remainingMs()?.let { if (it < ((sec + 20.0) * 1000.0).toLong()) return }
        val remainingMs = durationMs - pos
        if (remainingMs <= 0L || remainingMs > ((sec + 0.5) * 1000.0).toLong()) return
        val nextId = queue.peekNext() ?: return
        val next = findTrack(nextId) ?: return
        if (next.id.startsWith("yt:") || cur.id.startsWith("yt:")) return

        xfArmedFor = cur.id
        xfBusy = true
        val token = ++loadToken
        val outVol = effectiveLinearVolume()
        scope.launch {
            val art = trackCoverLoader(next)
            val inGain = gainResolver(next)
            val speed = speedResolver(next).coerceIn(0.75f, 2.0f)
            xfBusy = false
            if (token != loadToken || _state.value.currentTrack?.id != cur.id) return@launch
            val id = queue.advance() ?: return@launch
            val now = findTrack(id) ?: return@launch
            enterTrack(now)
            currentGain = inGain
            gainScale = inGain.volumeScale.coerceIn(0f, 1f)
            val inVol = effectiveLinearVolume()
            backend.crossfadeTo(
                uri = now.uri,
                seconds = sec,
                outVolumeLinear = outVol,
                inVolumeLinear = inVol,
                boostDb = inGain.boostDb,
                speed = speed,
            )
            mediaSession?.updateMetadata(now, art)
            mediaSession?.updatePlaybackState(true, 0L, _state.value.durationMs)
        }
    }

    private fun saveResume() {
        val store = resumeStore ?: return
        val cur = _state.value.currentTrack
        val snap = queue.snapshot()
        fun keepLocal(list: List<String>) = list.filter { !it.startsWith("yt:") }
        store.save(
            ResumeStore.SavedSession(
                currentId = cur?.takeUnless { it.id.startsWith("yt:") }?.id,
                currentRef = cur?.takeUnless { it.id.startsWith("yt:") }?.ref,
                positionMs = _state.value.positionMs,
                volume = userVolume,
                original = keepLocal(snap.original),
                order = keepLocal(snap.order),
                played = keepLocal(snap.played),
                shuffle = snap.shuffle,
                repeat = snap.repeat,
            ),
        )
    }

    private fun restoreResumeIfNeeded() {
        if (_state.value.currentTrack != null) return
        val saved = resumeStore?.load() ?: return
        val track = saved.currentId?.let { tracksById[it] }
            ?: saved.currentRef?.let { tracksByRef[it] }
            ?: return
        val valid = tracksById.keys
        if (saved.order.isNotEmpty() && track.id in saved.order) {
            queue.restore(
                PlayQueue.Snapshot(saved.original, saved.order, saved.played, saved.shuffle, saved.repeat),
                valid,
                track.id,
            )
        } else {
            queue.buildFrom(listOf(track.id), track.id)
            queue.jumpTo(track.id)
        }
        val dur = (track.durationSec * 1000.0).toLong().coerceAtLeast(0L)
        resumeSeekPending = track.id to saved.positionMs.coerceIn(0L, dur.coerceAtLeast(saved.positionMs))
        _state.value = _state.value.copy(
            currentTrack = track,
            positionMs = saved.positionMs,
            durationMs = dur,
            volume = saved.volume,
            shuffleEnabled = queue.shuffle,
            repeatMode = queue.repeat,
            queueIndex = queue.index,
            queueIds = queue.order,
        )
        mediaSession?.updateMetadata(track, trackCoverLoader(track))
        mediaSession?.updatePlaybackState(false, saved.positionMs, dur)
    }
}
