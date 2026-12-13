package com.scell.moonlight.network

import java.io.File
import java.security.MessageDigest

/**
 * YouTube Music cookie & SAPISIDHASH authentication builder (ported from YtMusicAuth.kt).
 */
object YtMusicAuth {
    const val COOKIE_FILE_NAME = "youtube_cookies.txt"
    const val DEFAULT_ORIGIN = "https://music.youtube.com"
    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    val AUTH_COOKIES = setOf("SAPISID", "__Secure-3PAPISID", "SID", "__Secure-3PSID")

    sealed class Result {
        data class Success(val headers: Map<String, String>) : Result()
        sealed class Failure(val message: String) : Result() {
            data object MissingCookies : Failure("YouTube Music cookies are not configured.")
            data object SessionExpired : Failure("YouTube Music session expired. Please re-import cookies.")
        }
    }

    class SessionExpiredException(message: String) : Exception(message)

    fun cookieFile(appDataDir: File): File = File(appDataDir, COOKIE_FILE_NAME)

    fun hasCookies(appDataDir: File): Boolean = parseCookieFile(cookieFile(appDataDir)).isNotEmpty()

    fun importCookies(appDataDir: File, sourceFile: File): Boolean {
        if (!sourceFile.isFile || sourceFile.length() <= 0L || sourceFile.length() > 2_000_000L) return false
        val lines = sourceFile.readLines(Charsets.UTF_8)
        if (parseCookieLines(lines).isEmpty()) return false
        appDataDir.mkdirs()
        sourceFile.copyTo(cookieFile(appDataDir), overwrite = true)
        return true
    }

    fun clearCookies(appDataDir: File): Boolean {
        val f = cookieFile(appDataDir)
        return !f.exists() || f.delete()
    }

    fun parseCookieLines(lines: List<String>): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val parts = line.split('\t')
            if (parts.size < 7) continue
            val key = parts[5].trim()
            val value = parts[6].trim()
            if (key.isNotEmpty()) map[key] = value
        }
        return map
    }

    fun parseCookieFile(file: File): Map<String, String> {
        if (!file.isFile || file.length() <= 0L) return emptyMap()
        return try {
            parseCookieLines(file.readLines(Charsets.UTF_8))
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun computeSapisidHash(
        sapisid: String,
        timestampSec: Long = System.currentTimeMillis() / 1000L,
        origin: String = DEFAULT_ORIGIN,
    ): String {
        val payload = "$timestampSec $sapisid $origin".toByteArray(Charsets.UTF_8)
        val hash = MessageDigest.getInstance("SHA-1")
            .digest(payload)
            .joinToString("") { "%02x".format(it) }
        return "SAPISIDHASH ${timestampSec}_$hash"
    }

    fun buildHeaders(appDataDir: File, origin: String = DEFAULT_ORIGIN): Result {
        val cookies = parseCookieFile(cookieFile(appDataDir))
        if (cookies.isEmpty()) return Result.Failure.MissingCookies
        val sapisid = cookies["SAPISID"] ?: cookies["__Secure-3PAPISID"]
        if (sapisid.isNullOrBlank()) return Result.Failure.SessionExpired

        val headers = linkedMapOf(
            "User-Agent" to USER_AGENT,
            "Accept" to "*/*",
            "Accept-Language" to "en-US,en;q=0.9",
            "Content-Type" to "application/json",
            "Origin" to origin,
            "Referer" to "$origin/",
            "X-Origin" to origin,
            "Cookie" to cookies.entries.joinToString("; ") { "${it.key}=${it.value}" },
            "Authorization" to computeSapisidHash(sapisid, origin = origin),
        )
        return Result.Success(headers)
    }

    fun checkStatus(statusCode: Int) {
        if (statusCode == 401 || statusCode == 403) {
            throw SessionExpiredException("YouTube Music returned HTTP $statusCode")
        }
        if (statusCode in 400..599) {
            throw java.io.IOException("YouTube Music returned HTTP $statusCode")
        }
    }
}
