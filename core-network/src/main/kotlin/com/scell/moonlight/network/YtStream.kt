package com.scell.moonlight.network

import com.scell.moonlight.model.Track
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves direct YouTube audio stream URLs via ANDROID_VR (Quest 3) /youtubei/v1/player,
 * caching links for 4 hours and falling back to yt-dlp (ported from YtStream.kt).
 */
class YtStream(
    private val fallbackResolver: (String) -> String? = { null },
) {
    companion object {
        const val PREFIX = "yt:"
        const val LINK_LIFETIME_MS = 4L * 60 * 60 * 1000L
        const val VR_VERSION = "1.60.19"
        const val VR_AGENT =
            "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
        const val PLAYER_URL = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"

        fun isOnline(id: String?): Boolean = id != null && id.startsWith(PREFIX)
        fun videoIdOf(id: String): String = id.removePrefix(PREFIX)

        fun toTrack(item: YtMusicBrowse.YtmTrack): Track {
            val id = "$PREFIX${item.videoId}"
            val sec = parseDurationSec(item.duration)
            return Track(
                id = id,
                uri = id,
                ref = id,
                title = item.title,
                artist = item.artist,
                album = item.album ?: "",
                durationSec = sec,
                artists = listOf(item.artist),
            )
        }

        private fun parseDurationSec(dur: String?): Double {
            if (dur.isNullOrBlank()) return 0.0
            val parts = dur.trim().split(':').mapNotNull { it.toLongOrNull() }
            if (parts.isEmpty()) return 0.0
            var total = 0L
            for (p in parts) total = total * 60L + p
            return total.toDouble()
        }

        fun pickBestAudioUrl(playerJson: JSONObject): String? {
            if (playerJson.optJSONObject("playabilityStatus")?.optString("status") != "OK") return null
            val formats = playerJson.optJSONObject("streamingData")?.optJSONArray("adaptiveFormats") ?: return null
            var bestUrl: String? = null
            var bestBitrate = -1
            for (i in 0 until formats.length()) {
                val f = formats.optJSONObject(i) ?: continue
                val url = f.optString("url")
                val mime = f.optString("mimeType")
                if (url.isNotEmpty() && mime.startsWith("audio/mp4")) {
                    val br = f.optInt("bitrate", 0)
                    if (br > bestBitrate) {
                        bestBitrate = br
                        bestUrl = url
                    }
                }
            }
            return bestUrl
        }
    }

    private data class CachedLink(val url: String, val at: Long)

    private val links = ConcurrentHashMap<String, CachedLink>()
    private val tracks = ConcurrentHashMap<String, Track>()
    private val coverUrls = ConcurrentHashMap<String, String>()
    private val slowOnly = ConcurrentHashMap.newKeySet<String>()
    private val locks = ConcurrentHashMap<String, Any>()

    fun register(item: YtMusicBrowse.YtmTrack): Track {
        val t = toTrack(item)
        tracks[t.id] = t
        item.coverUrl?.let { coverUrls[t.id] = it }
        return t
    }

    fun track(id: String): Track? = tracks[id]
    fun coverUrl(id: String): String? = coverUrls[id]

    fun hasLink(id: String): Boolean {
        val cached = links[id] ?: return false
        return System.currentTimeMillis() - cached.at < LINK_LIFETIME_MS
    }

    fun invalidate(id: String): Boolean {
        links.remove(id)
        return slowOnly.add(id)
    }

    fun resolve(id: String): String? {
        if (!isOnline(id)) return null
        links[id]?.let { if (System.currentTimeMillis() - it.at < LINK_LIFETIME_MS) return it.url }
        val lock = locks.getOrPut(id) { Any() }
        synchronized(lock) {
            links[id]?.let { if (System.currentTimeMillis() - it.at < LINK_LIFETIME_MS) return it.url }
            val vid = videoIdOf(id)
            val url = if (id !in slowOnly) fastLink(vid) ?: fallbackResolver(vid) else fallbackResolver(vid)
            if (!url.isNullOrBlank()) {
                links[id] = CachedLink(url, System.currentTimeMillis())
            }
            return url
        }
    }

    fun fastLink(videoId: String): String? {
        val payload = JSONObject()
            .put("videoId", videoId)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)
            .put(
                "context",
                JSONObject().put(
                    "client",
                    JSONObject()
                        .put("clientName", "ANDROID_VR")
                        .put("clientVersion", VR_VERSION)
                        .put("deviceMake", "Oculus")
                        .put("deviceModel", "Quest 3")
                        .put("osName", "Android")
                        .put("osVersion", "12L")
                        .put("androidSdkVersion", 32)
                        .put("hl", "en")
                        .put("gl", "US"),
                ),
            )
        return try {
            val conn = (URI.create(PLAYER_URL).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 5000
                readTimeout = 6000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", VR_AGENT)
                setRequestProperty("X-YouTube-Client-Name", "28")
                setRequestProperty("X-YouTube-Client-Version", VR_VERSION)
            }
            try {
                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode != 200) return null
                val text = conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
                pickBestAudioUrl(JSONObject(text))
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            null
        }
    }
}
