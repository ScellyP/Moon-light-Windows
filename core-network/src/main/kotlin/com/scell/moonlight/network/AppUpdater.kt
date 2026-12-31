package com.scell.moonlight.network

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocketFactory

/**
 * GitHub Releases updater checking ScellyP/Moon-light-Windows releases, comparing semver tags,
 * selecting .msi/.exe installer assets, and verifying SHA-256 checksums on download.
 */
object AppUpdater {
    const val DEFAULT_REPO = "ScellyP/Moon-light-Windows"
    private val SEMVER_RE = Regex("^v?(\\d+)\\.(\\d+)\\.(\\d+)")
    private const val MAX_REDIRECTS = 5
    private const val PER_ADDRESS_CONNECT_TIMEOUT_MS = 5_000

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

    data class ExternalUpdaterLaunchResult(
        val scriptFile: File,
        val statusFile: File,
        val logFile: File,
    )

    data class UpdateResult(
        val status: String,
        val targetVersion: String,
        val exitCode: Int,
        val message: String,
    )

    /** Returns the already-downloaded asset file if it exists locally and passes size + SHA-256 verification. */
    fun findVerifiedExistingAsset(asset: ReleaseAsset, destDir: File): File? {
        val file = File(destDir, asset.name)
        if (!file.isFile) return null
        if (asset.size > 0L && file.length() != asset.size) return null
        if (!asset.sha256.isNullOrBlank()) {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { inp ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = inp.read(buf)
                    if (n < 0) break
                    digest.update(buf, 0, n)
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actual.equals(asset.sha256, ignoreCase = true)) return null
        }
        return file
    }

    fun readAndConsumeUpdateResult(updatesDir: File): UpdateResult? {
        val file = File(updatesDir, "last-update-result.json")
        if (!file.isFile) return null
        val text = try { file.readText(Charsets.UTF_8) } catch (_: Exception) { null }
        try { file.delete() } catch (_: Exception) {}
        if (text.isNullOrBlank()) return null
        return try {
            val obj = JSONObject(text)
            UpdateResult(
                status = obj.optString("status", ""),
                targetVersion = obj.optString("targetVersion", ""),
                exitCode = obj.optInt("exitCode", -1),
                message = obj.optString("message", ""),
            )
        } catch (_: Exception) {
            null
        }
    }

    fun cleanUpdatesDir(updatesDir: File) {
        if (!updatesDir.isDirectory) return
        updatesDir.listFiles()?.forEach { f ->
            val lower = f.name.lowercase()
            if (lower.endsWith(".msi") || lower.endsWith(".exe") || lower.endsWith(".part") || lower.endsWith(".ps1")) {
                try { f.delete() } catch (_: Exception) {}
            }
        }
    }

    fun writeExternalUpdaterScript(updatesDir: File): File {
        updatesDir.mkdirs()
        val scriptBytes = AppUpdater::class.java.getResourceAsStream("/updater/MoonlightUpdater.ps1")
            ?.use { it.readBytes() }
            ?: error("Missing embedded external updater script resource (/updater/MoonlightUpdater.ps1)")
        val scriptFile = File(updatesDir, "MoonlightUpdater.ps1")
        // Prefix UTF-8 BOM so Windows PowerShell 5.1 always interprets UTF-8 cleanly.
        FileOutputStream(scriptFile).use { out ->
            out.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
            out.write(scriptBytes)
        }
        return scriptFile
    }

    /**
     * Extracts and launches a detached external updater component outside Moonlight's installation directory.
     * The caller should save state and exit immediately afterward so Windows Installer holds zero file locks.
     */
    fun launchExternalUpdater(
        updatesDir: File,
        installerFile: File,
        targetVersion: String?,
        fallbackAsset: ReleaseAsset?,
        appPid: Long = ProcessHandle.current().pid(),
        appExePath: String? = ProcessHandle.current().info().command().orElse(null),
    ): Result<ExternalUpdaterLaunchResult> = try {
        val os = System.getProperty("os.name") ?: ""
        if (!os.contains("win", ignoreCase = true)) {
            Result.failure(IllegalStateException("External Windows updater is only supported on Windows"))
        } else {
            val scriptFile = writeExternalUpdaterScript(updatesDir)
            val statusFile = File(updatesDir, "last-update-result.json")
            val logFile = File(updatesDir, "updater.log")
            val launcherLog = File(updatesDir, "updater-launch.log")

            val sysRoot = System.getenv("SystemRoot") ?: "C:\\Windows"
            val psExe = File(sysRoot, "System32\\WindowsPowerShell\\v1.0\\powershell.exe")
                .takeIf { it.isFile }?.absolutePath ?: "powershell.exe"

            val args = mutableListOf(
                psExe,
                "-NoProfile",
                "-ExecutionPolicy", "Bypass",
                "-STA",
                "-WindowStyle", "Hidden",
                "-File", scriptFile.absolutePath,
                "-InstallerPath", installerFile.absolutePath,
                "-AppPid", appPid.toString(),
                "-AppExePath", appExePath ?: "",
                "-TargetVersion", targetVersion ?: "",
                "-FallbackUrl", fallbackAsset?.downloadUrl ?: "",
                "-FallbackFile", fallbackAsset?.name ?: "",
                "-FallbackSha256", fallbackAsset?.sha256 ?: "",
                "-StatusFile", statusFile.absolutePath,
                "-LogFile", logFile.absolutePath,
            )

            val proc = ProcessBuilder(args)
                .directory(updatesDir)
                .redirectInput(ProcessBuilder.Redirect.from(File("NUL")))
                .redirectOutput(ProcessBuilder.Redirect.to(launcherLog))
                .redirectErrorStream(true)
                .start()

            if (proc.waitFor(300, java.util.concurrent.TimeUnit.MILLISECONDS) && proc.exitValue() != 0) {
                val detail = try { launcherLog.readText().trim().take(240) } catch (_: Exception) { "" }
                Result.failure(IllegalStateException("External updater exited early (${proc.exitValue()})${if (detail.isNotEmpty()) ": $detail" else ""}"))
            } else {
                Result.success(ExternalUpdaterLaunchResult(scriptFile, statusFile, logFile))
            }
        }
    } catch (e: Exception) {
        Result.failure(e)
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
            val conn = openFollowingRedirects(
                initialUrl = url,
                connectTimeoutMs = 10_000,
                readTimeoutMs = 12_000,
                headers = mapOf(
                    "Accept" to "application/vnd.github+json",
                    "User-Agent" to "Moonlight-Updater",
                ),
            )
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
            val conn = openFollowingRedirects(
                initialUrl = asset.downloadUrl,
                connectTimeoutMs = 15_000,
                readTimeoutMs = 60_000,
                headers = mapOf("User-Agent" to "Moonlight-Updater"),
            )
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

    /**
     * Follows redirects manually and connects across all resolved IPs (IPv4 before IPv6)
     * so a single blackholed CDN/NAT64 IP does not exhaust the connect timeout.
     */
    internal fun openFollowingRedirects(
        initialUrl: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        headers: Map<String, String> = emptyMap(),
    ): HttpURLConnection {
        var current = URI.create(initialUrl).toURL()
        for (hop in 0..MAX_REDIRECTS) {
            val conn = openTryingAllAddresses(current, connectTimeoutMs, readTimeoutMs, headers)
            val code = conn.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IOException("Redirect HTTP $code without Location header")
                }
                val next = URI(current.toString()).resolve(location).toURL()
                if (next.protocol !in setOf("https", "http")) {
                    throw IOException("Unsupported redirect protocol: ${next.protocol}")
                }
                current = next
                continue
            }
            return conn
        }
        throw IOException("Too many redirects ($MAX_REDIRECTS)")
    }

    private fun openTryingAllAddresses(
        url: URL,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        headers: Map<String, String>,
    ): HttpURLConnection {
        val resolved = try {
            InetAddress.getAllByName(url.host)
                .sortedBy { if (it is Inet4Address) 0 else 1 }
        } catch (_: Exception) {
            emptyList()
        }

        if (resolved.size <= 1 || !url.protocol.equals("https", ignoreCase = true)) {
            return configureConnection(url, null, connectTimeoutMs, readTimeoutMs, headers).also {
                it.connect()
            }
        }

        val perAttemptTimeout = minOf(connectTimeoutMs, PER_ADDRESS_CONNECT_TIMEOUT_MS).coerceAtLeast(1_500)
        var lastError: IOException? = null
        for (addr in resolved) {
            val conn = configureConnection(url, addr, perAttemptTimeout, readTimeoutMs, headers)
            try {
                conn.connect()
                return conn
            } catch (e: IOException) {
                conn.disconnect()
                lastError = e
            }
        }
        throw lastError ?: IOException("Failed to connect to ${url.host}")
    }

    private fun configureConnection(
        url: URL,
        pinnedAddress: InetAddress?,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        headers: Map<String, String>,
    ): HttpURLConnection {
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            instanceFollowRedirects = false
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        if (conn is HttpsURLConnection && pinnedAddress != null) {
            val defaultFactory = HttpsURLConnection.getDefaultSSLSocketFactory()
            conn.sslSocketFactory = PinnedAddressSslSocketFactory(pinnedAddress, defaultFactory)
        }
        return conn
    }

    private class PinnedAddressSocket(
        private val pinnedAddress: InetAddress,
    ) : Socket() {
        override fun connect(endpoint: SocketAddress, timeout: Int) {
            val port = (endpoint as InetSocketAddress).port
            super.connect(InetSocketAddress(pinnedAddress, port), timeout)
        }
    }

    private class PinnedAddressSslSocketFactory(
        private val pinnedAddress: InetAddress,
        private val delegate: SSLSocketFactory,
    ) : SSLSocketFactory() {
        override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
        override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites

        override fun createSocket(): Socket = PinnedAddressSocket(pinnedAddress)

        override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket =
            delegate.createSocket(s, host, port, autoClose)

        override fun createSocket(host: String, port: Int): Socket {
            val raw = PinnedAddressSocket(pinnedAddress)
            raw.connect(InetSocketAddress(pinnedAddress, port), PER_ADDRESS_CONNECT_TIMEOUT_MS)
            return delegate.createSocket(raw, host, port, true)
        }

        override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket {
            val raw = PinnedAddressSocket(pinnedAddress)
            raw.bind(InetSocketAddress(localHost, localPort))
            raw.connect(InetSocketAddress(pinnedAddress, port), PER_ADDRESS_CONNECT_TIMEOUT_MS)
            return delegate.createSocket(raw, host, port, true)
        }

        override fun createSocket(host: InetAddress, port: Int): Socket =
            delegate.createSocket(pinnedAddress, port)

        override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
            delegate.createSocket(pinnedAddress, port, localAddress, localPort)
    }
}
