package com.scell.moonlight.desktop.downloader

import com.scell.moonlight.audio.LoudnessMeter
import com.scell.moonlight.audio.LoudnessStore
import com.scell.moonlight.audio.PlaybackController
import com.scell.moonlight.library.ReplayGainReader
import com.scell.moonlight.model.AppSettings
import com.scell.moonlight.model.Id3Tag
import com.scell.moonlight.model.Track
import com.scell.moonlight.network.YtStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow

/**
 * Windows BS.1770 / EBU R128 loudness analyser using ffmpeg/ffprobe PCM decode + LoudnessStore,
 * plus exact ReplayGain & peak-limiting gain resolution matching Moonlight Android's LoudnessWorker.
 */
class LoudnessWorker(
    val store: LoudnessStore,
    private val tools: ToolManager,
    private val settingsProvider: () -> AppSettings,
    private val tracksProvider: () -> List<Track>,
    private val onGainUpdated: () -> Unit = {},
) {
    data class Progress(
        val running: Boolean = false,
        val done: Int = 0,
        val total: Int = 0,
        val currentName: String = "",
        val analyzedCount: Int = 0,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _progress = MutableStateFlow(Progress(analyzedCount = store.allEntriesCount()))
    val progress: StateFlow<Progress> = _progress.asStateFlow()

    private val inFlight = HashSet<String>()
    private var batchJob: Job? = null

    fun resolveGain(track: Track): PlaybackController.Gain {
        if (YtStream.isOnline(track.id)) return PlaybackController.Gain(1f, 0f)
        val settings = settingsProvider()
        val mode = settings.gainMode.lowercase()
        if (mode == "off") return PlaybackController.Gain(1f, 0f)

        val file = File(track.id)
        if (!file.isFile) return PlaybackController.Gain(1f, 0f)

        val stored = store.get(file)
        if (stored != null) {
            val use = (if (mode == "album") store.albumLoudness(track, tracksProvider()) else null) ?: stored
            var db = LoudnessMeter.targetLufsFor(settings.loudLevel) - use.lufs
            if (settings.preventClipping) {
                val headroom = if (settings.loudLevel.equals("loud", true)) 2.0 else -1.0
                db = min(db, headroom - use.peakDb)
            }
            db = db.coerceIn(-24.0, 12.0)
            return dbToGain(db)
        }

        if (settings.autoAnalyse && !store.hasAttempted(file)) {
            measureSoon(file)
        }

        // ReplayGain fallback
        val rg = ReplayGainReader.read(file)
        val a = rg.albumGainDb
        val t = rg.trackGainDb
        val useAlbum = if (mode == "album") a != null else t == null && a != null
        var db = (if (useAlbum) a else t) ?: return PlaybackController.Gain(1f, 0f)
        val peak = (if (useAlbum) rg.albumPeak else rg.trackPeak)
            ?: (if (useAlbum) rg.trackPeak else rg.albumPeak)
        if (settings.preventClipping && peak != null && peak > 0.0) {
            db = min(db, -20.0 * log10(peak))
        }
        db = db.coerceIn(-24.0, 12.0)
        return dbToGain(db)
    }

    private fun dbToGain(db: Double): PlaybackController.Gain {
        val vol = if (db < 0.0) 10.0.pow(db / 20.0).toFloat().coerceIn(0.01f, 1f) else 1f
        val boost = if (db > 0.0) db.toFloat() else 0f
        return PlaybackController.Gain(vol, boost)
    }

    fun measureSoon(file: File, retryFailed: Boolean = false) {
        if (!file.isFile) return
        val path = file.absolutePath
        synchronized(inFlight) {
            if (!inFlight.add(path)) return
        }
        scope.launch {
            try {
                if (measureOne(file, retryFailed)) {
                    onGainUpdated()
                }
            } finally {
                synchronized(inFlight) { inFlight.remove(path) }
                _progress.value = _progress.value.copy(analyzedCount = store.allEntriesCount())
            }
        }
    }

    fun analyseAll(tracks: List<Track>, retryFailed: Boolean = false) {
        if (batchJob?.isActive == true) return
        batchJob = scope.launch {
            val files = tracks
                .filter { !YtStream.isOnline(it.id) }
                .map { File(it.id) }
                .filter { it.isFile && (store.get(it) == null) && (retryFailed || !store.hasAttempted(it)) }

            val total = files.size
            _progress.value = Progress(running = total > 0, done = 0, total = total, analyzedCount = store.allEntriesCount())
            var updated = false
            for ((idx, file) in files.withIndex()) {
                if (!isActive) break
                _progress.value = _progress.value.copy(done = idx, currentName = file.name)
                if (measureOne(file, retryFailed)) updated = true
            }
            _progress.value = Progress(running = false, done = total, total = total, analyzedCount = store.allEntriesCount())
            if (updated) onGainUpdated()
        }
    }

    fun cancelBatch() {
        batchJob?.cancel()
        batchJob = null
        _progress.value = _progress.value.copy(running = false, currentName = "")
    }

    fun measureOne(file: File, retryFailed: Boolean = false): Boolean {
        if (!file.isFile) return false
        if (store.get(file) != null) return false
        if (!retryFailed && store.hasAttempted(file)) return false

        val isMp3 = file.extension.equals("mp3", ignoreCase = true)
        if (isMp3) {
            val tagged = Id3Tag.readLoudness(file)
            if (tagged != null && tagged[2].toInt() == LoudnessStore.VERSION) {
                store.put(file, LoudnessMeter.Result(tagged[0], tagged[1]))
                return true
            }
        }

        val ffmpeg = tools.findTool("ffmpeg.exe") ?: return false
        val ffprobe = tools.findTool("ffprobe.exe")
        val (rate, ch) = probeFormat(ffprobe, file) ?: (48000 to 2)

        return try {
            val cmd = mutableListOf(ffmpeg.absolutePath, "-v", "error", "-nostdin", "-i", file.absolutePath)
            if (ffprobe == null) {
                cmd.addAll(listOf("-ar", "48000", "-ac", "2"))
            }
            cmd.addAll(listOf("-f", "s16le", "-acodec", "pcm_s16le", "pipe:1"))
            val proc = ProcessBuilder(cmd).redirectErrorStream(false).start()
            val result = proc.inputStream.use { LoudnessMeter.measurePcm16Le(rate, ch, it) }
            val finished = proc.waitFor(120, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                store.putFailed(file)
                return false
            }
            if (proc.exitValue() != 0) {
                store.putFailed(file)
                return false
            }

            if (isMp3 && settingsProvider().writeLoudnessTags) {
                writeMp3LoudnessTags(file, result)
            }
            store.put(file, result)
            true
        } catch (_: Exception) {
            store.putFailed(file)
            false
        }
    }

    private fun probeFormat(ffprobe: File?, file: File): Pair<Int, Int>? {
        if (ffprobe == null || !ffprobe.isFile) return null
        return try {
            val proc = ProcessBuilder(
                ffprobe.absolutePath,
                "-v", "error",
                "-select_streams", "a:0",
                "-show_entries", "stream=sample_rate,channels",
                "-of", "default=nw=1:nk=1",
                file.absolutePath,
            ).redirectErrorStream(true).start()
            val lines = proc.inputStream.bufferedReader(Charsets.UTF_8).readLines()
            if (!proc.waitFor(15, TimeUnit.SECONDS) || proc.exitValue() != 0) return null
            val sr = lines.getOrNull(0)?.trim()?.toIntOrNull()?.coerceIn(8000, 384000) ?: return null
            val ch = lines.getOrNull(1)?.trim()?.toIntOrNull()?.coerceIn(1, 8) ?: return null
            sr to ch
        } catch (_: Exception) {
            null
        }
    }

    private fun writeMp3LoudnessTags(file: File, result: LoudnessMeter.Result) {
        val tmp = File(file.parentFile, "${file.name}.loudness.tmp")
        try {
            val mtime = file.lastModified()
            val origLen = file.length()
            Id3Tag.copyWith(
                src = file,
                dst = tmp,
                title = null,
                cover = null,
                sourceUrl = null,
                loudness = doubleArrayOf(result.lufs, result.peakDb, LoudnessStore.VERSION.toDouble()),
            )
            val check = Id3Tag.readLoudness(tmp) ?: return
            if (abs(check[0] - result.lufs) >= 0.05) return
            if (abs(tmp.length() - origLen) >= 512 * 1024L) return
            if (mtime > 0L) tmp.setLastModified(mtime)
            if (file.delete()) {
                if (!tmp.renameTo(file)) {
                    tmp.copyTo(file, overwrite = true)
                    tmp.delete()
                }
            }
        } catch (_: Exception) {
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }
}
