package com.scell.moonlight.desktop.downloader

import com.scell.moonlight.audio.Mp3Trim
import com.scell.moonlight.library.SongLibrary
import com.scell.moonlight.model.Chapters
import com.scell.moonlight.model.Id3Tag
import com.scell.moonlight.model.MoonlightFile
import com.scell.moonlight.model.SongNames
import com.scell.moonlight.network.YtMusicAuth
import com.scell.moonlight.network.YtMusicBrowse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.min

/**
 * Full yt-dlp / ffmpeg download & probe engine for Windows matching Moonlight Android's SongDownloader.
 */
class DownloadEngine(
    private val libraryRoot: File,
    private val appDataDir: File,
    private val tools: ToolManager,
    private val onLibraryChanged: () -> Unit = {},
) {
    companion object {
        const val AUDIO_QUALITY = "160K"
        const val PODCAST_AUDIO_QUALITY = "96K"
        const val SONG_MAX_FILESIZE = "60m"
        const val LONG_MAX_FILESIZE = "400m"
        const val FALLBACK_CLIENTS = "youtube:player_client=default,web_embedded,android_vr"

        private val PROGRESS_RE = Regex("""\[download\]\s+(\d+(?:\.\d+)?)%""")
        private val PLAYLIST_URL_RE = Regex(
            """https?://(?:www\.|music\.|m\.)?youtube\.com/playlist\?[^\s]*list=[\w-]+""",
            RegexOption.IGNORE_CASE,
        )
        private val CHAPTER_FILE_RE = Regex("""chapter_(\d{3})\.mp3""", RegexOption.IGNORE_CASE)

        fun detectPlaylistLink(text: String): String? = PLAYLIST_URL_RE.find(text)?.value
    }

    enum class JobState {
        QUEUED,
        PROBING,
        DOWNLOADING,
        PROCESSING,
        DONE,
        FAILED,
        CANCELLED,
    }

    data class DownloadJob(
        val id: String,
        val url: String,
        val title: String,
        val playlistName: String? = null,
        val progress: Float = 0f,
        val state: JobState = JobState.QUEUED,
        val statusText: String = "Queued",
        val error: String? = null,
        val isPodcast: Boolean = false,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _jobs = MutableStateFlow<List<DownloadJob>>(emptyList())
    val jobs: StateFlow<List<DownloadJob>> = _jobs.asStateFlow()

    private val processes = ConcurrentHashMap<String, Process>()
    private val cancelledIds = ConcurrentHashMap.newKeySet<String>()
    @Volatile
    private var nightlyChecked = false

    private val songsDir get() = File(libraryRoot, "Songs")
    private val stagingDir get() = File(songsDir, ".staging")
    private val chapterSources get() = ChapterSources(File(libraryRoot, "ChapterSources"))

    private fun cookiesCopy(tmpDir: File): File? {
        val candidates = listOf(
            YtMusicAuth.cookieFile(appDataDir),
            File(libraryRoot, "cookies.txt"),
        )
        val src = candidates.firstOrNull { it.isFile && it.length() in 1L..2_000_000L } ?: return null
        val dst = File(tmpDir, "cookies.txt")
        src.copyTo(dst, overwrite = true)
        return dst
    }

    fun resolveStreamUrl(videoId: String): String? {
        val exe = tools.findTool("yt-dlp.exe") ?: return null
        val url = "https://www.youtube.com/watch?v=$videoId"
        val tmp = File(stagingDir, "stream_${UUID.randomUUID()}").apply { mkdirs() }
        try {
            fun tryCmd(fallback: Boolean, cookies: Boolean): String? {
                val args = mutableListOf(
                    exe.absolutePath,
                    "--no-playlist",
                    "-f", "bestaudio[ext=m4a]/bestaudio",
                    "--get-url",
                    "--no-warnings",
                )
                if (fallback) {
                    args += listOf("--extractor-args", FALLBACK_CLIENTS)
                }
                if (cookies) {
                    val cf = cookiesCopy(tmp) ?: return null
                    args += listOf("--cookies", cf.absolutePath)
                }
                args += url
                val proc = ProcessBuilder(args).redirectErrorStream(true).start()
                val out = proc.inputStream.bufferedReader(Charsets.UTF_8).readText()
                if (!proc.waitFor(25, TimeUnit.SECONDS) || proc.exitValue() != 0) return null
                return out.lines().map { it.trim() }.firstOrNull { it.startsWith("http") }
            }
            return tryCmd(fallback = false, cookies = false)
                ?: tryCmd(fallback = true, cookies = false)
                ?: tryCmd(fallback = true, cookies = true)
        } finally {
            tmp.deleteRecursively()
        }
    }

    fun fetchPlaylistInfo(playlistUrl: String): Result<MoonlightFile.Parsed> {
        val exe = tools.findTool("yt-dlp.exe")
            ?: return Result.failure(IllegalStateException("yt-dlp.exe is not installed."))
        val tmp = File(stagingDir, "plinfo_${UUID.randomUUID()}").apply { mkdirs() }
        return try {
            fun run(useCookies: Boolean): Pair<Int, String> {
                val args = mutableListOf(
                    exe.absolutePath,
                    "--flat-playlist",
                    "--dump-single-json",
                    "--no-warnings",
                )
                if (useCookies) {
                    cookiesCopy(tmp)?.let { args += listOf("--cookies", it.absolutePath) }
                }
                args += playlistUrl
                val proc = ProcessBuilder(args).redirectErrorStream(true).start()
                val output = proc.inputStream.bufferedReader(Charsets.UTF_8).readText()
                proc.waitFor(60, TimeUnit.SECONDS)
                return proc.exitValue() to output
            }

            var (code, output) = run(useCookies = false)
            if (code != 0) {
                val retry = run(useCookies = true)
                if (retry.first == 0) {
                    code = retry.first
                    output = retry.second
                }
            }
            if (code != 0) {
                return Result.failure(IllegalStateException(SongNames.failureReason(output).ifBlank { "Could not read playlist." }))
            }
            val jsonLine = output.lines().lastOrNull { it.trim().startsWith("{") } ?: output
            val root = JSONObject(jsonLine)
            val title = SongNames.cleanFolder(root.optString("title")).ifEmpty { "Playlist" }
            val entries = root.optJSONArray("entries")
            val items = ArrayList<MoonlightFile.Item>()
            if (entries != null) {
                for (i in 0 until entries.length()) {
                    val e = entries.optJSONObject(i) ?: continue
                    val rawUrl = e.optString("url").ifEmpty { e.optString("webpage_url") }
                    if (rawUrl.isBlank()) continue
                    val link = if (rawUrl.startsWith("http")) rawUrl else "https://www.youtube.com/watch?v=$rawUrl"
                    val vid = MoonlightFile.extractYouTubeId(link)
                    val t = e.optString("title").ifBlank { "YouTube song" }
                    val artist = e.optString("uploader").ifEmpty { e.optString("channel") }.removeSuffix(" - Topic").trim()
                    items.add(MoonlightFile.Item(link, vid, t, artist))
                }
            }
            Result.success(MoonlightFile.Parsed(title, "", items))
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            tmp.deleteRecursively()
        }
    }

    fun probeChapters(url: String): Chapters.Info? {
        val exe = tools.findTool("yt-dlp.exe") ?: return null
        if (url.contains("music.youtube.com", ignoreCase = true)) return null
        val tmp = File(stagingDir, "probe_${UUID.randomUUID()}").apply { mkdirs() }
        return try {
            fun run(useCookies: Boolean): String? {
                val args = mutableListOf(
                    exe.absolutePath,
                    "--no-playlist",
                    "--dump-single-json",
                    "--skip-download",
                    "--no-warnings",
                )
                if (useCookies) {
                    val cf = cookiesCopy(tmp) ?: return null
                    args += listOf("--cookies", cf.absolutePath)
                }
                args += url
                val proc = ProcessBuilder(args).redirectErrorStream(true).start()
                val text = proc.inputStream.bufferedReader(Charsets.UTF_8).readText()
                if (!proc.waitFor(45, TimeUnit.SECONDS) || proc.exitValue() != 0) return null
                return text.lines().lastOrNull { it.trim().startsWith("{") }
            }
            val json = run(useCookies = false) ?: run(useCookies = true) ?: return null
            Chapters.parse(json)
        } catch (_: Exception) {
            null
        } finally {
            tmp.deleteRecursively()
        }
    }

    fun enqueueSong(
        url: String,
        titleOverride: String? = null,
        playlistName: String? = null,
        splitChapters: Boolean = true,
        keepChapterSource: Boolean = true,
    ): String {
        val id = "dl_${UUID.randomUUID()}"
        val job = DownloadJob(
            id = id,
            url = url,
            title = titleOverride?.ifBlank { null } ?: url,
            playlistName = playlistName?.ifBlank { null },
        )
        _jobs.value = listOf(job) + _jobs.value
        scope.launch {
            runSongDownload(id, url, titleOverride, playlistName, splitChapters, keepChapterSource)
        }
        return id
    }

    fun enqueueBatch(tracks: List<YtMusicBrowse.YtmTrack>, playlistName: String?) {
        for (t in tracks) {
            val url = "https://music.youtube.com/watch?v=${t.videoId}"
            enqueueSong(url, titleOverride = t.title, playlistName = playlistName, splitChapters = false, keepChapterSource = false)
        }
    }

    fun enqueuePodcastEpisode(
        videoId: String,
        title: String,
        channelDir: File,
        onComplete: (Result<File>) -> Unit,
    ): String {
        val id = "pod_${UUID.randomUUID()}"
        val url = "https://www.youtube.com/watch?v=$videoId"
        val job = DownloadJob(id = id, url = url, title = title, isPodcast = true)
        _jobs.value = listOf(job) + _jobs.value
        scope.launch {
            val res = runSingleFileDownload(
                jobId = id,
                url = url,
                targetDir = channelDir,
                targetTitle = SongNames.cleanSongName(title).ifEmpty { videoId },
                playlistName = null,
                isPodcast = true,
            )
            onComplete(res)
        }
        return id
    }

    fun cancelJob(id: String) {
        cancelledIds.add(id)
        processes.remove(id)?.destroyForcibly()
        updateJob(id) { it.copy(state = JobState.CANCELLED, statusText = "Cancelled") }
    }

    fun cancelAll() {
        _jobs.value.filter { it.state in setOf(JobState.QUEUED, JobState.PROBING, JobState.DOWNLOADING, JobState.PROCESSING) }
            .forEach { cancelJob(it.id) }
    }

    fun clearFinished() {
        _jobs.value = _jobs.value.filterNot {
            it.state in setOf(JobState.DONE, JobState.FAILED, JobState.CANCELLED)
        }
    }

    private fun runSongDownload(
        jobId: String,
        url: String,
        titleOverride: String?,
        playlistName: String?,
        allowSplitChapters: Boolean,
        keepChapterSource: Boolean,
    ) {
        if (jobId in cancelledIds) return
        val status = tools.status()
        if (status.ytdlp == null) {
            updateJob(jobId) { it.copy(state = JobState.FAILED, statusText = "Failed", error = "yt-dlp.exe not installed") }
            return
        }

        val chapterInfo = if (allowSplitChapters) {
            updateJob(jobId) { it.copy(state = JobState.PROBING, statusText = "Checking chapters...") }
            probeChapters(url)
        } else {
            null
        }

        if (chapterInfo != null) {
            runChapterDownload(jobId, url, chapterInfo, playlistName, keepChapterSource)
        } else {
            val res = runSingleFileDownload(jobId, url, songsDir, titleOverride, playlistName, isPodcast = false)
            if (res.isSuccess) onLibraryChanged()
        }
    }

    private fun runSingleFileDownload(
        jobId: String,
        url: String,
        targetDir: File,
        targetTitle: String?,
        playlistName: String?,
        isPodcast: Boolean,
    ): Result<File> {
        val st = tools.status()
        val ytdlp = st.ytdlp ?: return Result.failure(IllegalStateException("yt-dlp.exe not installed"))
        val runDir = File(stagingDir, jobId).apply { mkdirs() }
        try {
            val ok = executeWithRetries(jobId, ytdlp, st.ffmpeg, url, runDir, chapters = false, isPodcast = isPodcast)
            if (jobId in cancelledIds) return Result.failure(IllegalStateException("Cancelled"))
            if (!ok.first) {
                updateJob(jobId) { it.copy(state = JobState.FAILED, statusText = "Failed", error = ok.second) }
                return Result.failure(IllegalStateException(ok.second))
            }

            updateJob(jobId) { it.copy(state = JobState.PROCESSING, progress = 0.95f, statusText = "Placing track...") }
            val produced = runDir.listFiles()?.firstOrNull { it.isFile && it.extension.equals("mp3", true) && it.length() > 0L }
            if (produced == null) {
                val msg = "No audio file was produced."
                updateJob(jobId) { it.copy(state = JobState.FAILED, statusText = "Failed", error = msg) }
                return Result.failure(IllegalStateException(msg))
            }

            targetDir.mkdirs()
            val lib = SongLibrary(libraryRoot)
            val cleanStem = SongNames.cleanSongName(targetTitle ?: produced.nameWithoutExtension).ifEmpty { "Song" }
            var dest = File(targetDir, "$cleanStem.mp3")
            var suffix = 2
            while (dest.exists()) dest = File(targetDir, "$cleanStem (${suffix++}).mp3")

            val tempTagged = File(runDir, "tagged.mp3")
            try {
                Id3Tag.copyWith(produced, tempTagged, cleanStem, null, url)
                if (tempTagged.isFile && tempTagged.length() > 0L) {
                    tempTagged.copyTo(dest, overwrite = true)
                } else {
                    produced.copyTo(dest, overwrite = true)
                }
            } catch (_: Exception) {
                produced.copyTo(dest, overwrite = true)
            }

            if (!isPodcast && !playlistName.isNullOrBlank()) {
                val ref = lib.refFor(dest)
                if (ref != null) lib.addSong(playlistName, ref, cleanStem, dest.length())
            }

            updateJob(jobId) { it.copy(state = JobState.DONE, progress = 1f, title = cleanStem, statusText = "Completed") }
            return Result.success(dest)
        } finally {
            runDir.deleteRecursively()
        }
    }

    private fun runChapterDownload(
        jobId: String,
        url: String,
        info: Chapters.Info,
        playlistName: String?,
        keepChapterSource: Boolean,
    ) {
        val st = tools.status()
        val ytdlp = st.ytdlp ?: return
        val runDir = File(stagingDir, jobId).apply { mkdirs() }
        try {
            val res = executeWithRetries(jobId, ytdlp, st.ffmpeg, url, runDir, chapters = true, isPodcast = false)
            if (jobId in cancelledIds) return
            if (!res.first) {
                updateJob(jobId) { it.copy(state = JobState.FAILED, statusText = "Failed", error = res.second) }
                return
            }

            updateJob(jobId) { it.copy(state = JobState.PROCESSING, progress = 0.92f, statusText = "Aligning chapters...") }
            val chapterFiles = runDir.listFiles()
                ?.mapNotNull { f ->
                    val m = CHAPTER_FILE_RE.matchEntire(f.name) ?: return@mapNotNull null
                    m.groupValues[1].toInt() to f
                }
                ?.sortedBy { it.first }
                ?.map { it.second }
                .orEmpty()

            if (chapterFiles.size != info.chapters.size || chapterFiles.any { !it.isFile || it.length() <= 0L }) {
                updateJob(jobId) { it.copy(state = JobState.FAILED, statusText = "Failed", error = "Chapter split incomplete") }
                return
            }

            val fullMp3 = runDir.listFiles()?.firstOrNull { f ->
                f.isFile && f.extension.equals("mp3", true) && !CHAPTER_FILE_RE.matches(f.name)
            }
            val coverBytes = fullMp3?.let { Id3Tag.readCover(it) }
            val fullMs = fullMp3?.let { Mp3Trim.durationMs(it) } ?: -1L

            if (fullMp3 != null && fullMs > 0L) {
                for (i in chapterFiles.indices) {
                    val f = chapterFiles[i]
                    val c = info.chapters[i]
                    val end = min(c.endMs, fullMs)
                    val want = end - c.startMs
                    if (want < 1000L) continue
                    val got = Mp3Trim.durationMs(f)
                    if (got <= 0L || abs(got - want) > 1500L) {
                        val fixed = File(runDir, "${f.name}.fix")
                        try {
                            Mp3Trim.trim(fullMp3, fixed, c.startMs, end)
                            if (fixed.isFile && fixed.length() > 0L) {
                                f.delete()
                                fixed.renameTo(f)
                            }
                        } catch (_: Exception) {
                            fixed.delete()
                        }
                    }
                }
            }

            val lib = SongLibrary(libraryRoot)
            lib.ensureSongsDir()
            val plName = SongNames.cleanFolder(playlistName ?: info.videoTitle).ifEmpty { "Chapters" }
            val existingNames = songsDir.list()?.map { it.removeSuffix(".mp3").lowercase() }?.toSet().orEmpty()
            val names = Chapters.songNames(
                titles = info.chapters.map { it.title },
                clean = { SongNames.cleanSongName(it) },
                taken = { it.lowercase() in existingNames },
            )

            val offsets = LinkedHashMap<String, LongArray>()
            for (i in chapterFiles.indices) {
                val stem = names[i]
                val dest = File(songsDir, "$stem.mp3")
                Id3Tag.copyWith(chapterFiles[i], dest, stem, coverBytes, Chapters.sourceFor(url, i + 1))
                val ref = lib.refFor(dest) ?: continue
                lib.addSong(plName, ref, stem, dest.length())
                offsets[ref] = longArrayOf(info.chapters[i].startMs, info.chapters[i].endMs)
            }

            val sourceName = if (keepChapterSource && fullMp3 != null && fullMs > 0L) {
                chapterSources.keep(fullMp3, url)
            } else {
                null
            }
            lib.setChapters(plName, url, info.signature, offsets, sharedCover = true, source = sourceName)
            val referencedSources = lib.readPlaylists().mapNotNull { it.chapters?.source }.toSet()
            chapterSources.prune(referencedSources)
            onLibraryChanged()
            updateJob(jobId) {
                it.copy(
                    state = JobState.DONE,
                    progress = 1f,
                    title = "$plName (${chapterFiles.size} chapters)",
                    statusText = "Completed",
                )
            }
        } catch (e: Exception) {
            updateJob(jobId) { it.copy(state = JobState.FAILED, statusText = "Failed", error = e.message ?: "Chapter error") }
        } finally {
            runDir.deleteRecursively()
        }
    }

    private fun executeWithRetries(
        jobId: String,
        ytdlp: File,
        ffmpeg: File?,
        url: String,
        runDir: File,
        chapters: Boolean,
        isPodcast: Boolean,
    ): Pair<Boolean, String> {
        fun cleanDir() {
            runDir.listFiles()?.forEach { it.deleteRecursively() }
        }

        var res = runOnce(jobId, ytdlp, ffmpeg, url, runDir, chapters, isPodcast, fallbackClients = false, useCookies = false)
        if (res.first || jobId in cancelledIds) return res

        if (!nightlyChecked) {
            nightlyChecked = true
            if (tools.updateYtDlp(nightly = true)) {
                cleanDir()
                res = runOnce(jobId, ytdlp, ffmpeg, url, runDir, chapters, isPodcast, fallbackClients = false, useCookies = false)
                if (res.first || jobId in cancelledIds) return res
            }
        }

        val errLow = res.second.lowercase()
        val isBot = "not a bot" in errLow || "sign in to confirm" in errLow
        val needsAccount = isBot || "sign in" in errLow || "log in" in errLow ||
            ("age" in errLow && "restrict" in errLow) || "confirm your age" in errLow ||
            "members-only" in errLow || "private video" in errLow || "members only" in errLow

        if (isBot) {
            cleanDir()
            res = runOnce(jobId, ytdlp, ffmpeg, url, runDir, chapters, isPodcast, fallbackClients = true, useCookies = false)
            if (res.first || jobId in cancelledIds) return res
        }

        if (needsAccount && cookiesCopy(runDir) != null) {
            cleanDir()
            res = runOnce(jobId, ytdlp, ffmpeg, url, runDir, chapters, isPodcast, fallbackClients = false, useCookies = true)
            if (res.first || jobId in cancelledIds) return res
            cleanDir()
            res = runOnce(jobId, ytdlp, ffmpeg, url, runDir, chapters, isPodcast, fallbackClients = true, useCookies = true)
        }
        return res
    }

    private fun runOnce(
        jobId: String,
        ytdlp: File,
        ffmpeg: File?,
        url: String,
        runDir: File,
        chapters: Boolean,
        isPodcast: Boolean,
        fallbackClients: Boolean,
        useCookies: Boolean,
    ): Pair<Boolean, String> {
        val args = mutableListOf(
            ytdlp.absolutePath,
            "--no-playlist",
            "--newline",
            "--progress",
            "--encoding", "utf-8",
            "-f", "bestaudio",
            "-x",
            "--audio-format", "mp3",
            "--audio-quality", if (isPodcast) PODCAST_AUDIO_QUALITY else AUDIO_QUALITY,
            "--embed-metadata",
            "--embed-thumbnail",
            "--convert-thumbnails", "jpg",
            "--trim-filenames", "180",
            "--max-filesize", if (isPodcast || chapters) LONG_MAX_FILESIZE else SONG_MAX_FILESIZE,
            "-P", "home:${runDir.absolutePath}",
            "-P", "temp:${runDir.absolutePath}",
            "-o", "%(title)s.%(ext)s",
            "--no-warnings",
        )
        if (ffmpeg != null) {
            args += listOf("--ffmpeg-location", ffmpeg.parentFile.absolutePath)
        }
        if (chapters) {
            args += listOf("--split-chapters", "-o", "chapter:chapter_%(section_number)03d.%(ext)s")
        }
        if (useCookies) {
            cookiesCopy(runDir)?.let { args += listOf("--cookies", it.absolutePath) }
        }
        if (fallbackClients) {
            args += listOf("--extractor-args", FALLBACK_CLIENTS)
        }
        args += listOf("--", url)

        val pb = ProcessBuilder(args).redirectErrorStream(true)
        pb.environment()["PYTHONUTF8"] = "1"
        val proc = pb.start()
        processes[jobId] = proc

        val outputLines = StringBuilder()
        updateJob(jobId) { it.copy(state = JobState.DOWNLOADING, statusText = "Downloading...") }
        proc.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                outputLines.append(line).append('\n')
                PROGRESS_RE.find(line)?.groupValues?.get(1)?.toFloatOrNull()?.let { pct ->
                    updateJob(jobId) {
                        it.copy(
                            state = JobState.DOWNLOADING,
                            progress = (pct / 100f).coerceIn(0f, 0.92f),
                            statusText = "Downloading ${pct.toInt()}%",
                        )
                    }
                }
            }
        }
        val code = proc.waitFor()
        processes.remove(jobId)
        return (code == 0) to SongNames.failureReason(outputLines.toString())
    }

    private fun updateJob(id: String, transform: (DownloadJob) -> DownloadJob) {
        _jobs.value = _jobs.value.map { if (it.id == id) transform(it) else it }
    }
}
