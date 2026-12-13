package com.scell.moonlight.network

import com.scell.moonlight.model.Id3Tag
import com.scell.moonlight.model.Track
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Optional playback history & like synchronization back to YouTube Music (ported from YtSync.kt).
 */
class YtSync(
    private val appDataDir: File,
    private val isEnabled: () -> Boolean,
) {
    companion object {
        private const val BASE = "https://music.youtube.com/youtubei/v1"
        private const val CPN_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        private val VID_RE = Regex("(?:[?&]v=|youtu\\.be/|/shorts/)([A-Za-z0-9_-]{11})")
        private val rng = SecureRandom()
    }

    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "moonlight-ytsync").apply { isDaemon = true }
    }
    private val idOfFile = ConcurrentHashMap<String, String>()

    fun played(track: Track) {
        if (!isEnabled()) return
        io.execute {
            try {
                val headers = (YtMusicAuth.buildHeaders(appDataDir) as? YtMusicAuth.Result.Success)?.headers ?: return@execute
                val vid = videoIdFor(track) ?: return@execute
                val body = JSONObject()
                    .put("context", clientContext())
                    .put("videoId", vid)
                    .put("contentCheckOk", true)
                    .put("racyCheckOk", true)
                val playerJson = postJson("$BASE/player?prettyPrint=false", body, headers) ?: return@execute
                val baseUrl = playerJson.optJSONObject("playbackTracking")
                    ?.optJSONObject("videostatsPlaybackUrl")
                    ?.optString("baseUrl")
                    .orEmpty()
                if (baseUrl.isEmpty()) return@execute

                val cpn = buildString { repeat(16) { append(CPN_CHARS[rng.nextInt(CPN_CHARS.length)]) } }
                val trackUrl = "$baseUrl&ver=2&c=WEB_REMIX&cpn=$cpn&cmt=0&el=detailpage&st=0&et=0"
                val conn = (URI.create(trackUrl).toURL().openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    headers.forEach { (k, v) -> if (!k.equals("Content-Type", true)) setRequestProperty(k, v) }
                }
                try {
                    conn.responseCode
                } finally {
                    conn.disconnect()
                }
            } catch (_: Exception) {
            }
        }
    }

    fun liked(track: Track, nowLiked: Boolean) {
        if (!isEnabled()) return
        io.execute {
            try {
                val headers = (YtMusicAuth.buildHeaders(appDataDir) as? YtMusicAuth.Result.Success)?.headers ?: return@execute
                val vid = videoIdFor(track) ?: return@execute
                val endpoint = if (nowLiked) "$BASE/like/like?prettyPrint=false" else "$BASE/like/removelike?prettyPrint=false"
                val body = JSONObject()
                    .put("context", clientContext())
                    .put("target", JSONObject().put("videoId", vid))
                postJson(endpoint, body, headers)
            } catch (_: Exception) {
            }
        }
    }

    private fun videoIdFor(track: Track): String? {
        if (YtStream.isOnline(track.id)) return YtStream.videoIdOf(track.id)
        idOfFile[track.id]?.let { return it.ifEmpty { null } }
        val url = try {
            Id3Tag.readSourceUrl(File(track.id))
        } catch (_: Exception) {
            null
        }
        val vid = url?.let { VID_RE.find(it)?.groupValues?.get(1) } ?: ""
        idOfFile[track.id] = vid
        return vid.ifEmpty { null }
    }

    private fun clientContext() = JSONObject().put(
        "client",
        JSONObject()
            .put("clientName", "WEB_REMIX")
            .put("clientVersion", YtMusicBrowse.remixVersion)
            .put("hl", "en")
            .put("gl", "US"),
    )

    private fun postJson(url: String, body: JSONObject, headers: Map<String, String>): JSONObject? {
        val conn = (URI.create(url).toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 10_000
            doOutput = true
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return null
            JSONObject(conn.inputStream.bufferedReader(Charsets.UTF_8).readText())
        } finally {
            conn.disconnect()
        }
    }
}
