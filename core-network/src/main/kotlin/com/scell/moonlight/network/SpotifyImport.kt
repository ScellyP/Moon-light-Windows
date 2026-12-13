package com.scell.moonlight.network

import com.scell.moonlight.library.SongSimilarity
import com.scell.moonlight.model.SongNames
import com.scell.moonlight.model.Track
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI

/**
 * Public Spotify playlist & album importer via https://open.spotify.com/embed/... __NEXT_DATA__
 * matched against local library and YouTube Music (ported from SpotifyImport.kt).
 */
object SpotifyImport {
    private val linkPattern = Regex(
        """open\.spotify\.com/(?:intl-[a-z-]+/)?(playlist|album)/([A-Za-z0-9]+)""",
        RegexOption.IGNORE_CASE,
    )
    private val uriPattern = Regex(
        """spotify:(playlist|album):([A-Za-z0-9]+)""",
        RegexOption.IGNORE_CASE,
    )
    private val nextDataPattern = Regex(
        """<script\s+id="__NEXT_DATA__"[^>]*>(.*?)</script>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    data class Item(val title: String, val artist: String)
    data class Parsed(val title: String, val items: List<Item>)
    data class MatchSummary(
        val playlistName: String,
        val totalItems: Int,
        val alreadyOwned: Int,
        val matchedYtm: List<YtMusicBrowse.YtmTrack>,
        val unmatched: List<Item>,
    )

    fun parseLink(input: String): Pair<String, String>? {
        val m = linkPattern.find(input) ?: uriPattern.find(input) ?: return null
        return m.groupValues[1].lowercase() to m.groupValues[2]
    }

    fun parseEmbedHtml(html: String): Parsed? {
        val match = nextDataPattern.find(html) ?: return null
        val jsonText = match.groupValues[1].trim()
        val root = try {
            JSONObject(jsonText)
        } catch (_: Exception) {
            return null
        }
        val entity = findEntity(root) ?: return null
        val list = entity.optJSONArray("trackList") ?: return null
        val name = entity.optString("name").ifEmpty { entity.optString("title") }.ifEmpty { "Spotify playlist" }
        val items = ArrayList<Item>()
        for (i in 0 until list.length()) {
            val t = list.optJSONObject(i) ?: continue
            val title = t.optString("title").ifEmpty { t.optString("name") }.trim()
            if (title.isEmpty()) continue
            val artist = t.optString("subtitle").replace('\u00A0', ' ').trim()
            items.add(Item(title, artist))
        }
        return Parsed(SongNames.cleanFolder(name).ifEmpty { "Spotify" }, items)
    }

    fun fetch(kind: String, id: String): Parsed? {
        val url = "https://open.spotify.com/embed/$kind/$id"
        val conn = (URI.create(url).toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36",
            )
            setRequestProperty("Accept-Language", "en")
        }
        return try {
            if (conn.responseCode !in 200..299) return null
            val html = conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
            parseEmbedHtml(html)
        } finally {
            conn.disconnect()
        }
    }

    private fun findEntity(node: Any?): JSONObject? {
        when (node) {
            is JSONObject -> {
                if (node.optJSONArray("trackList") != null) return node
                for (k in node.keys()) {
                    findEntity(node.opt(k))?.let { return it }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    findEntity(node.opt(i))?.let { return it }
                }
            }
        }
        return null
    }

    fun matchMissing(
        parsed: Parsed,
        localLibrary: List<Track>,
        ytmHeaders: Map<String, String>? = null,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): MatchSummary {
        val simIndex = SongSimilarity.Index(localLibrary)
        var owned = 0
        val matched = ArrayList<YtMusicBrowse.YtmTrack>()
        val unmatched = ArrayList<Item>()
        val seenIds = HashSet<String>()

        parsed.items.forEachIndexed { idx, item ->
            onProgress(idx + 1, parsed.items.size)
            val isOwned = SongSimilarity.find("${item.artist} ${item.title}".trim(), simIndex, 1, 0.95).isNotEmpty() ||
                SongSimilarity.find(item.title, simIndex, 1, 0.95).any { m ->
                    val leadArtist = m.track.artist.substringBefore(';').trim()
                    leadArtist.isBlank() || item.artist.contains(leadArtist, ignoreCase = true)
                }
            if (isOwned) {
                owned++
                return@forEachIndexed
            }
            val hit = try {
                YtMusicBrowse.searchSongs("${item.title} ${item.artist}".trim(), ytmHeaders).firstOrNull()
            } catch (_: Exception) {
                null
            }
            if (hit != null) {
                if (seenIds.add(hit.videoId)) matched.add(hit)
            } else {
                unmatched.add(item)
            }
        }
        return MatchSummary(parsed.title, parsed.items.size, owned, matched, unmatched)
    }
}
