package com.scell.moonlight.desktop.downloader

import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * Discovers, installs, and updates yt-dlp.exe and ffmpeg.exe/ffprobe.exe on Windows.
 */
class ToolManager(
    private val libraryRoot: File,
    private val binDir: File = ToolPaths.appDataBinDir().toFile(),
) {
    companion object {
        const val YTDLP_URL = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp.exe"
        const val FFMPEG_ZIP_URL = "https://www.gyan.dev/ffmpeg/builds/ffmpeg-release-essentials.zip"
    }

    data class Status(
        val ytdlp: File?,
        val ffmpeg: File?,
        val ffprobe: File?,
        val ytdlpVersion: String? = null,
        val ffmpegVersion: String? = null,
    ) {
        val ready: Boolean get() = ytdlp != null && ffmpeg != null
    }

    fun status(): Status = Status(
        ytdlp = findTool("yt-dlp.exe"),
        ffmpeg = findTool("ffmpeg.exe"),
        ffprobe = findTool("ffprobe.exe"),
    )

    fun probeVersions(status: Status = status()): Status = status.copy(
        ytdlpVersion = status.ytdlp?.let { readToolVersion(it, "--version") },
        ffmpegVersion = status.ffmpeg?.let { readFfmpegVersion(it) },
    )

    private fun readToolVersion(exe: File, arg: String): String? = try {
        val proc = ProcessBuilder(exe.absolutePath, arg).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().readText().trim()
        if (proc.waitFor(5, TimeUnit.SECONDS) && proc.exitValue() == 0) {
            out.lineSequence().firstOrNull()?.trim()?.take(40)?.ifBlank { null }
        } else {
            null
        }
    } catch (_: Exception) {
        null
    }

    private fun readFfmpegVersion(exe: File): String? {
        val firstLine = readToolVersion(exe, "-version") ?: return null
        val match = Regex("""ffmpeg version\s+([^\s]+)""", RegexOption.IGNORE_CASE).find(firstLine)
        return match?.groupValues?.getOrNull(1)?.take(32) ?: firstLine.take(32)
    }

    fun findTool(exeName: String): File? {
        val localTools = ToolPaths.libraryToolsDir(libraryRoot.toPath()).toFile()
        for (dir in listOf(localTools, binDir)) {
            val f = File(dir, exeName)
            if (f.isFile && f.length() > 0L) return f
        }
        val pathEnv = System.getenv("PATH") ?: return null
        for (entry in pathEnv.split(File.pathSeparatorChar)) {
            val dir = entry.trim().takeIf { it.isNotEmpty() } ?: continue
            val f = File(dir, exeName)
            if (f.isFile && f.length() > 0L) return f
        }
        return null
    }

    fun installYtDlp(onProgress: (Float) -> Unit = {}): Result<File> {
        return try {
            binDir.mkdirs()
            val dest = File(binDir, "yt-dlp.exe")
            downloadToFile(YTDLP_URL, dest, onProgress)
            Result.success(dest)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun installFfmpeg(onProgress: (Float) -> Unit = {}): Result<File> {
        return try {
            binDir.mkdirs()
            val zipFile = File(binDir, "ffmpeg-essentials.zip")
            downloadToFile(FFMPEG_ZIP_URL, zipFile) { p -> onProgress(p * 0.85f) }
            var foundFfmpeg: File? = null
            ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val name = entry.name.substringAfterLast('/')
                    if (name.equals("ffmpeg.exe", true) || name.equals("ffprobe.exe", true)) {
                        val outFile = File(binDir, name.lowercase())
                        val part = File(binDir, "${name.lowercase()}.part")
                        FileOutputStream(part).use { out -> zis.copyTo(out) }
                        if (outFile.exists()) outFile.delete()
                        if (!part.renameTo(outFile)) {
                            part.copyTo(outFile, overwrite = true)
                            part.delete()
                        }
                        if (name.equals("ffmpeg.exe", true)) foundFfmpeg = outFile
                    }
                    zis.closeEntry()
                }
            }
            zipFile.delete()
            onProgress(1f)
            val ff = foundFfmpeg ?: return Result.failure(IllegalStateException("ffmpeg.exe not found in archive"))
            Result.success(ff)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun updateYtDlp(nightly: Boolean = true): Boolean {
        val exe = findTool("yt-dlp.exe") ?: return false
        return try {
            val args = if (nightly) {
                listOf(exe.absolutePath, "--update-to", "nightly")
            } else {
                listOf(exe.absolutePath, "-U")
            }
            val proc = ProcessBuilder(args)
                .redirectErrorStream(true)
                .start()
            proc.inputStream.bufferedReader().readText()
            proc.waitFor(90, TimeUnit.SECONDS) && proc.exitValue() == 0
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Updates yt-dlp.exe to the latest nightly build at most once every [maxAgeMs] (default 6 h).
     */
    fun updateYtDlpIfDue(appDataDir: File, maxAgeMs: Long = 6L * 3600L * 1000L): Boolean {
        if (findTool("yt-dlp.exe") == null) return false
        val stampFile = File(appDataDir, "ytdlp-checked.txt")
        val now = System.currentTimeMillis()
        try {
            if (stampFile.isFile) {
                val last = stampFile.readText(Charsets.UTF_8).trim().toLongOrNull() ?: 0L
                if (now - last < maxAgeMs) return false
            }
        } catch (_: Exception) {
        }
        val ok = updateYtDlp(nightly = true)
        if (ok) {
            try {
                appDataDir.mkdirs()
                stampFile.writeText(now.toString(), Charsets.UTF_8)
            } catch (_: Exception) {
            }
        }
        return ok
    }

    private fun downloadToFile(url: String, dest: File, onProgress: (Float) -> Unit) {
        val part = File(dest.parentFile, "${dest.name}.part")
        var currentUrl = url
        var redirects = 0
        while (redirects < 6) {
            val conn = (URI.create(currentUrl).toURL().openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 60_000
                setRequestProperty("User-Agent", "Moonlight-Desktop")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location") ?: break
                conn.disconnect()
                currentUrl = URI.create(currentUrl).resolve(loc).toString()
                redirects++
                continue
            }
            try {
                if (code !in 200..299) throw IllegalStateException("HTTP $code downloading $currentUrl")
                val total = conn.contentLengthLong
                var downloaded = 0L
                val buf = ByteArray(32 * 1024)
                conn.inputStream.use { input ->
                    FileOutputStream(part).use { out ->
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            downloaded += n
                            if (total > 0) onProgress((downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                }
                if (dest.exists()) dest.delete()
                if (!part.renameTo(dest)) {
                    part.copyTo(dest, overwrite = true)
                    part.delete()
                }
                onProgress(1f)
                return
            } finally {
                conn.disconnect()
            }
        }
        throw IllegalStateException("Too many redirects downloading $url")
    }
}
