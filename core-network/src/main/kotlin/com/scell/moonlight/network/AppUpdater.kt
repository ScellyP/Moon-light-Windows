package com.scell.moonlight.network

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

/**
 * GitHub Releases updater checking ScellyP/Moon-light-Windows releases, comparing semver tags,
 * selecting .msi/.exe installer assets, and verifying SHA-256 checksums on download.
 */
object AppUpdater {
    const val DEFAULT_REPO = "ScellyP/Moon-light-Windows"
    private val SEMVER_RE = Regex("^v?(\\d+)\\.(\\d+)\\.(\\d+)")

    data class ReleaseAsset(
        val name: String,
        val downloadUrl: String,
        val size: Long,
        val sha256: String?,
    )

    data class ReleaseInfo(
        val tag: String,
        val name: String,
        val body: String,
        val htmlUrl: String,
        val asset: ReleaseAsset?,
        /** .exe installer from the same release, used when the .msi cannot be run on this system. */
        val fallbackAsset: ReleaseAsset? = null,
    )

    fun parseSemver(version: String): Triple<Int, Int, Int>? {
        val m = SEMVER_RE.find(version.trim()) ?: return null
        val maj = m.groupValues[1].toIntOrNull() ?: return null
        val min = m.groupValues[2].toIntOrNull() ?: return null
        val pat = m.groupValues[3].toIntOrNull() ?: return null
        return Triple(maj, min, pat)
    }

    fun isNewer(candidateTag: String, currentVersion: String): Boolean {
        val a = parseSemver(candidateTag) ?: return false
        val b = parseSemver(currentVersion) ?: return false
        if (a.first != b.first) return a.first > b.first
        if (a.second != b.second) return a.second > b.second
        return a.third > b.third
    }

    fun parseLatestReleaseJson(jsonText: String): ReleaseInfo? {
        return try {
            val obj = JSONObject(jsonText)
            val tag = obj.optString("tag_name").ifBlank { return null }
            val name = obj.optString("name").ifBlank { tag }
            val body = obj.optString("body")
            val htmlUrl = obj.optString("html_url")
            val assetsArr = obj.optJSONArray("assets")

            var chosen: ReleaseAsset? = null
            var fallback: ReleaseAsset? = null
            if (assetsArr != null) {
                val parsed = (0 until assetsArr.length()).mapNotNull { i ->
                    val a = assetsArr.optJSONObject(i) ?: return@mapNotNull null
                    val assetName = a.optString("name").ifBlank { return@mapNotNull null }
                    val url = a.optString("browser_download_url").ifBlank { return@mapNotNull null }
                    val size = a.optLong("size", 0L)
                    val digestRaw = a.optString("digest").trim()
                    val sha = if (digestRaw.startsWith("sha256:", true)) {
                        digestRaw.substringAfter(':').lowercase()
                    } else {
                        null
                    }
                    ReleaseAsset(assetName, url, size, sha)
                }
                chosen = parsed.firstOrNull { it.name.endsWith(".msi", true) }
                    ?: parsed.firstOrNull { it.name.endsWith(".exe", true) }
                    ?: parsed.firstOrNull { it.name.endsWith(".zip", true) }
                if (chosen?.name?.endsWith(".msi", true) == true) {
                    fallback = parsed.firstOrNull { it.name.endsWith(".exe", true) }
                }
            }
            ReleaseInfo(tag, name, body, htmlUrl, chosen, fallback)
        } catch (_: Exception) {
            null
        }
    }

    /** msiexec exit codes meaning "this system can't install the package" (vs. user cancel / success). */
    private val MSI_UNSUPPORTED_CODES = setOf(1603, 1619, 1620, 1624, 1633, 1639, 1640)

    /**
     * Starts the installer. For .msi runs `msiexec /i` and waits a few seconds: a quick failure exit code
     * (or missing msiexec) is reported as failure so the caller can fall back to the .exe installer.
     * If msiexec is still running after the grace period the install UI is up and we return success.
     */
    fun launchInstaller(file: File): Result<Unit> = try {
        if (file.name.endsWith(".msi", true)) {
            val sysRoot = System.getenv("SystemRoot") ?: "C:\\Windows"
            val msiexec = File(sysRoot, "System32\\msiexec.exe")
            if (!msiexec.isFile) {
                Result.failure(IllegalStateException("msiexec.exe not found (Windows Installer unavailable)"))
            } else {
                val proc = ProcessBuilder(msiexec.absolutePath, "/i", file.absolutePath, "/passive", "/norestart")
                    .redirectErrorStream(true).start()
                if (proc.waitFor(4, java.util.concurrent.TimeUnit.SECONDS)) {
                    val code = proc.exitValue()
                    when {
                        code == 0 || code == 1641 || code == 3010 || code == 1602 -> Result.success(Unit)
                        code in MSI_UNSUPPORTED_CODES -> Result.failure(IllegalStateException("MSI install not supported (exit $code)"))
                        else -> Result.failure(IllegalStateException("msiexec exited with code $code"))
                    }
                } else {
                    Result.success(Unit)
                }
            }
        } else {
            ProcessBuilder(file.absolutePath).start()
            Result.success(Unit)
        }
    } catch (e: Exception) {
        Result.failure(e)
    }

    fun checkLatest(repo: String = DEFAULT_REPO): Result<ReleaseInfo?> {
        val url = "https://api.github.com/repos/$repo/releases/latest"
        return try {
            val conn = (URI.create(url).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 12_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Moonlight-Updater")
            }
            try {
                val code = conn.responseCode
                if (code == 404) return Result.success(null)
                if (code !in 200..299) return Result.failure(IllegalStateException("GitHub API returned HTTP $code"))
                val text = conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
                Result.success(parseLatestReleaseJson(text))
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun downloadAndVerify(
        asset: ReleaseAsset,
        destDir: File,
        onProgress: (Float) -> Unit = {},
    ): Result<File> {
        return try {
            destDir.mkdirs()
            val outFile = File(destDir, asset.name)
            val part = File(destDir, "${asset.name}.part")
            val conn = (URI.create(asset.downloadUrl).toURL().openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 60_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Moonlight-Updater")
            }
            try {
                if (conn.responseCode !in 200..299) {
                    return Result.failure(IllegalStateException("Download failed: HTTP ${conn.responseCode}"))
                }
                val total = conn.contentLengthLong.takeIf { it > 0L } ?: asset.size
                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                val buf = ByteArray(64 * 1024)
                conn.inputStream.use { inp ->
                    FileOutputStream(part).buffered().use { out ->
                        while (true) {
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            downloaded += n
                            if (total > 0L) onProgress((downloaded.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
                if (asset.size > 0L && downloaded != asset.size) {
                    part.delete()
                    return Result.failure(IllegalStateException("Downloaded size mismatch ($downloaded vs ${asset.size})"))
                }
                if (!asset.sha256.isNullOrBlank()) {
                    val actual = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!actual.equals(asset.sha256, ignoreCase = true)) {
                        part.delete()
                        return Result.failure(IllegalStateException("SHA-256 checksum mismatch"))
                    }
                }
                if (outFile.exists()) outFile.delete()
                if (!part.renameTo(outFile)) {
                    part.copyTo(outFile, overwrite = true)
                    part.delete()
                }
                Result.success(outFile)
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
