package com.scell.moonlight.network

import java.net.HttpURLConnection
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * YouTube podcast channel resolution, Atom feed parsing, Shorts filtering, and retention math
 * (ported from PodcastFeed.kt).
 */
object PodcastFeed {
    private const val ID_BODY = "[A-Za-z0-9_-]{22}"
    private val BARE_ID = Regex("^UC$ID_BODY$")
    private val INPUT_CHANNEL_URL = Regex("youtube\\.com/channel/(UC$ID_BODY)")
    private val HANDLE = Regex("^@[A-Za-z0-9._-]{2,60}$")
    private val YT_LINK = Regex("^(https?://)?((www|m|music)\\.)?(youtube\\.com|youtu\\.be)(/.*)?$", RegexOption.IGNORE_CASE)
    private val PAGE_RSS = Regex("feeds/videos\\.xml\\?channel_id=(UC$ID_BODY)")
    private val PAGE_FIELDS = listOf(
        Regex("\"channelId\"\\s*:\\s*\"(UC$ID_BODY)\""),
        Regex("\"externalId\"\\s*:\\s*\"(UC$ID_BODY)\""),
        Regex("itemprop=\"channelId\"\\s+content=\"(UC$ID_BODY)\""),
    )
    private val OG_IMAGE = Regex("<meta\\s+property=\"og:image\"\\s+content=\"([^\"]+)\"")
    private val LENGTH_SECONDS = Regex("\"lengthSeconds\"\\s*:\\s*\"(\\d{1,6})\"")
    private val ENTRY_RE = Regex("<entry>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL)
    private val TITLE_RE = Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL)
    private val VIDEO_ID_RE = Regex("<yt:videoId>([A-Za-z0-9_-]{6,20})</yt:videoId>")
    private val PUBLISHED_RE = Regex("<published>(.*?)</published>")

    data class FeedEntry(val videoId: String, val title: String, val publishedMs: Long)
    data class ParsedFeed(val channelTitle: String, val entries: List<FeedEntry>)
    data class EpisodeRef(val videoId: String, val publishedMs: Long, val downloaded: Boolean, val finished: Boolean)

    fun channelIdFromInput(raw: String): String? {
        val t = raw.trim()
        if (BARE_ID.matches(t)) return t
        return INPUT_CHANNEL_URL.find(t)?.groupValues?.get(1)
    }

    fun pageUrlFor(raw: String): String? {
        val t = raw.trim()
        return when {
            BARE_ID.matches(t) -> "https://www.youtube.com/channel/$t"
            HANDLE.matches(t) -> "https://www.youtube.com/$t"
            YT_LINK.matches(t) -> if (t.startsWith("http", ignoreCase = true)) t else "https://$t"
            else -> null
        }
    }

    fun channelIdFromPage(html: String): String? {
        PAGE_RSS.find(html)?.groupValues?.get(1)?.let { return it }
        for (re in PAGE_FIELDS) re.find(html)?.groupValues?.get(1)?.let { return it }
        return null
    }

    fun avatarFromPage(html: String): String? {
        val raw = OG_IMAGE.find(html)?.groupValues?.get(1) ?: return null
        val url = unescapeXml(raw).trim()
        if (!url.startsWith("https://")) return null
        return url.replace(Regex("=s\\d+"), "=s240")
    }

    fun channelFeedUrl(channelId: String): String =
        "https://www.youtube.com/feeds/videos.xml?channel_id=$channelId"

    fun longVideosFeedUrl(channelId: String): String =
        "https://www.youtube.com/feeds/videos.xml?playlist_id=UULF${channelId.removePrefix("UC")}"

    fun thumbnailUrls(videoId: String): List<String> = listOf(
        "https://i.ytimg.com/vi/$videoId/maxresdefault.jpg",
        "https://i.ytimg.com/vi/$videoId/mqdefault.jpg",
    )

    fun parse(xml: String): ParsedFeed {
        val firstEntry = xml.indexOf("<entry>")
        val head = if (firstEntry >= 0) xml.substring(0, firstEntry) else xml
        val channelTitle = unescapeXml(TITLE_RE.find(head)?.groupValues?.get(1)?.trim().orEmpty())

        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val entries = ArrayList<FeedEntry>()
        for (m in ENTRY_RE.findAll(xml)) {
            val block = m.groupValues[1]
            val vid = VIDEO_ID_RE.find(block)?.groupValues?.get(1) ?: continue
            val title = unescapeXml(TITLE_RE.find(block)?.groupValues?.get(1)?.trim().orEmpty()).ifEmpty { vid }
            val pubStr = PUBLISHED_RE.find(block)?.groupValues?.get(1)?.trim().orEmpty()
            val pubMs = try {
                if (pubStr.isEmpty()) 0L else fmt.parse(pubStr)?.time ?: 0L
            } catch (_: Exception) {
                0L
            }
            entries.add(FeedEntry(vid, title, pubMs))
        }
        return ParsedFeed(channelTitle, entries)
    }

    fun toPrune(episodes: List<EpisodeRef>, keep: Int): List<String> {
        if (keep <= 0) return emptyList()
        return episodes
            .filter { it.downloaded }
            .sortedByDescending { it.publishedMs }
            .drop(keep)
            .filter { it.finished }
            .map { it.videoId }
    }

    fun lengthFromWatchHtml(html: String): Int? =
        LENGTH_SECONDS.find(html)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }

    fun httpGet(url: String, page: Boolean = false): String? {
        return try {
            val conn = (URI.create(url).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 15_000
                if (page) {
                    setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36",
                    )
                    setRequestProperty("Accept-Language", "en-US,en;q=0.8")
                    setRequestProperty("Cookie", "CONSENT=YES+1; SOCS=CAI")
                }
            }
            try {
                if (conn.responseCode !in 200..299) null else conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            null
        }
    }

    fun isShort(videoId: String): Boolean {
        return try {
            val conn = (URI.create("https://www.youtube.com/shorts/$videoId").toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 6_000
                readTimeout = 6_000
            }
            try {
                conn.responseCode == 200
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            false
        }
    }

    fun fetchEntries(channelId: String): Pair<String, List<FeedEntry>>? {
        val longXml = httpGet(longVideosFeedUrl(channelId))
        if (longXml != null) {
            val parsed = parse(longXml)
            return parsed.channelTitle to parsed.entries
        }
        val normalXml = httpGet(channelFeedUrl(channelId)) ?: return null
        val parsed = parse(normalXml)
        return parsed.channelTitle to parsed.entries.filterNot { isShort(it.videoId) }
    }

    fun unescapeXml(s: String): String = s
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
}
