package com.scell.moonlight.network

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * YouTube Music InnerTube WEB_REMIX search, artist browse, continuation, radio, and home shelves
 * (ported from YtMusicBrowse.kt).
 */
object YtMusicBrowse {
    const val SEARCH_URL = "https://music.youtube.com/youtubei/v1/search?prettyPrint=false"
    const val BROWSE_URL = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false"
    const val NEXT_URL = "https://music.youtube.com/youtubei/v1/next?prettyPrint=false"
    const val ARTISTS_PARAM = "EgWKAQIgAWoKEAMQBBAJEAoQBQ%3D%3D"
    const val SONGS_PARAM = "EgWKAQIIAWoKEAMQBBAJEAoQBQ%3D%3D"

    val remixVersion: String
        get() = "1." + SimpleDateFormat("yyyyMMdd", Locale.US)
            .format(Date(System.currentTimeMillis() - 86_400_000L)) + ".01.00"

    data class Artist(val name: String, val id: String, val avatarUrl: String?)
    data class Section(val title: String, val id: String, val type: String = "", val params: String? = null)
    data class YtmTrack(
        val title: String,
        val artist: String,
        val album: String?,
        val duration: String?,
        val videoId: String,
        val coverUrl: String?,
    )

    data class AlbumItem(
        val title: String,
        val subtitle: String?,
        val id: String,
        val params: String? = null,
        val coverUrl: String?,
    )

    data class TracksPage(
        val tracks: List<YtmTrack>,
        val continuation: String?,
        val albums: List<AlbumItem> = emptyList(),
    )

    data class SearchResult(
        val artists: List<Artist> = emptyList(),
        val tracks: List<YtmTrack> = emptyList(),
        val didYouMean: String? = null,
    )

    data class Shelf(val title: String, val tracks: List<YtmTrack>)

    private fun clientJson(): JSONObject = JSONObject().put(
        "client",
        JSONObject()
            .put("clientName", "WEB_REMIX")
            .put("clientVersion", remixVersion)
            .put("hl", "en")
            .put("gl", "US"),
    )

    private fun postJson(url: String, body: JSONObject, headers: Map<String, String>? = null): JSONObject {
        val conn = (URI.create(url).toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 15_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("User-Agent", headers?.get("User-Agent") ?: YtMusicAuth.USER_AGENT)
            setRequestProperty("Origin", headers?.get("Origin") ?: YtMusicAuth.DEFAULT_ORIGIN)
            setRequestProperty("Referer", headers?.get("Referer") ?: "${YtMusicAuth.DEFAULT_ORIGIN}/")
            headers?.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            YtMusicAuth.checkStatus(code)
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val text = stream.bufferedReader(Charsets.UTF_8).readText()
            JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }

    fun searchArtist(query: String, headers: Map<String, String>? = null): List<Artist> {
        val body = JSONObject()
            .put("context", clientJson())
            .put("query", query)
            .put("params", ARTISTS_PARAM)
        return parseSearchArtists(postJson(SEARCH_URL, body, headers))
    }

    fun searchSongs(query: String, headers: Map<String, String>? = null): List<YtmTrack> {
        val body = JSONObject()
            .put("context", clientJson())
            .put("query", query)
            .put("params", SONGS_PARAM)
        return parseSearchSongs(postJson(SEARCH_URL, body, headers))
    }

    fun search(query: String, headers: Map<String, String>? = null): SearchResult {
        var artistsList: List<Artist> = emptyList()
        var songsList: List<YtmTrack> = emptyList()
        val t1 = thread(start = true) {
            artistsList = try {
                searchArtist(query, headers)
            } catch (_: Exception) {
                emptyList()
            }
        }
        val t2 = thread(start = true) {
            songsList = try {
                searchSongs(query, headers)
            } catch (_: Exception) {
                emptyList()
            }
        }
        val generalBody = JSONObject().put("context", clientJson()).put("query", query)
        val general = parseGeneralSearch(postJson(SEARCH_URL, generalBody, headers))
        t1.join()
        t2.join()
        return mergeResults(general, artistsList, songsList)
    }

    fun mergeResults(general: SearchResult, artists: List<Artist>, songs: List<YtmTrack>): SearchResult =
        SearchResult(
            artists = (general.artists + artists).distinctBy { it.id },
            tracks = (general.tracks + songs).distinctBy { it.videoId },
            didYouMean = general.didYouMean,
        )

    fun artistSections(artistId: String, headers: Map<String, String>? = null): List<Section> {
        val body = JSONObject().put("context", clientJson()).put("browseId", artistId)
        return parseSections(postJson(BROWSE_URL, body, headers))
    }

    fun sectionTracks(
        sectionId: String,
        continuation: String? = null,
        headers: Map<String, String>? = null,
        params: String? = null,
    ): TracksPage {
        return if (continuation.isNullOrBlank()) {
            val body = JSONObject().put("context", clientJson()).put("browseId", sectionId)
            if (!params.isNullOrBlank()) body.put("params", params)
            parseTracks(postJson(BROWSE_URL, body, headers))
        } else {
            val url = "https://music.youtube.com/youtubei/v1/browse?continuation=${URLEncoder.encode(continuation, "UTF-8")}&prettyPrint=false"
            val body = JSONObject().put("context", clientJson())
            parseContinuation(postJson(url, body, headers))
        }
    }

    fun radio(videoId: String, headers: Map<String, String>? = null): List<YtmTrack> {
        val body = JSONObject()
            .put("context", clientJson())
            .put("videoId", videoId)
            .put("playlistId", "RDAMVM$videoId")
            .put(
                "watchEndpointMusicSupportedConfigs",
                JSONObject().put(
                    "watchEndpointMusicConfig",
                    JSONObject()
                        .put("hasPersistentPlaylistPanel", true)
                        .put("musicVideoType", "MUSIC_VIDEO_TYPE_ATV"),
                ),
            )
        return parseRadio(postJson(NEXT_URL, body, headers))
    }

    fun homeShelves(headers: Map<String, String>? = null): List<Shelf> {
        val body = JSONObject().put("context", clientJson()).put("browseId", "FEmusic_home")
        return parseHomeShelves(postJson(BROWSE_URL, body, headers))
    }

    // ---- JSON Parsers ---------------------------------------------------------------------------

    fun parseSearchArtists(root: JSONObject): List<Artist> {
        val sections = root.optJSONObject("contents")
            ?.optJSONObject("tabbedSearchResultsRenderer")
            ?.optJSONArray("tabs")
            ?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents") ?: return emptyList()
        val out = ArrayList<Artist>()
        for (i in 0 until sections.length()) {
            val items = sections.optJSONObject(i)?.optJSONObject("musicShelfRenderer")?.optJSONArray("contents") ?: continue
            for (j in 0 until items.length()) {
                val mrir = items.optJSONObject(j)?.optJSONObject("musicResponsiveListItemRenderer") ?: continue
                parseArtistItem(mrir)?.let { out.add(it) }
            }
        }
        return out
    }

    fun parseSearchSongs(root: JSONObject): List<YtmTrack> {
        val sections = root.optJSONObject("contents")
            ?.optJSONObject("tabbedSearchResultsRenderer")
            ?.optJSONArray("tabs")
            ?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents") ?: return emptyList()
        val out = ArrayList<YtmTrack>()
        for (i in 0 until sections.length()) {
            val items = sections.optJSONObject(i)?.optJSONObject("musicShelfRenderer")?.optJSONArray("contents") ?: continue
            for (j in 0 until items.length()) {
                val mrir = items.optJSONObject(j)?.optJSONObject("musicResponsiveListItemRenderer") ?: continue
                parseTrackItem(mrir)?.let { out.add(it) }
            }
        }
        return out
    }

    fun parseGeneralSearch(root: JSONObject): SearchResult {
        val sections = root.optJSONObject("contents")
            ?.optJSONObject("tabbedSearchResultsRenderer")
            ?.optJSONArray("tabs")
            ?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents") ?: return SearchResult()

        val artists = ArrayList<Artist>()
        val tracks = ArrayList<YtmTrack>()
        val seenArtists = HashSet<String>()
        val seenTracks = HashSet<String>()
        var didYouMean: String? = null

        for (i in 0 until sections.length()) {
            val sec = sections.optJSONObject(i) ?: continue
            if (didYouMean == null) {
                didYouMean = extractDidYouMean(sec)
                if (didYouMean == null) {
                    val itemContents = sec.optJSONObject("itemSectionRenderer")?.optJSONArray("contents")
                    if (itemContents != null) {
                        for (k in 0 until itemContents.length()) {
                            didYouMean = extractDidYouMean(itemContents.optJSONObject(k))
                            if (didYouMean != null) break
                        }
                    }
                }
            }

            sec.optJSONObject("musicCardShelfRenderer")?.let { card ->
                val title = allRunsText(card.optJSONObject("title")).orEmpty()
                val subRuns = card.optJSONObject("subtitle")?.optJSONArray("runs")
                val subText = subRuns?.optJSONObject(0)?.optString("text").orEmpty()
                val browseEp = card.optJSONObject("title")
                    ?.optJSONArray("runs")?.optJSONObject(0)
                    ?.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")
                    ?: card.optJSONObject("onTap")?.optJSONObject("browseEndpoint")
                val pageType = pageTypeOf(browseEp)
                val browseId = browseEp?.optString("browseId").orEmpty()
                val thumbUrl = lastThumbUrl(card.optJSONObject("thumbnail"))

                if ((pageType == "MUSIC_PAGE_TYPE_ARTIST" || subText.contains("artist", ignoreCase = true)) &&
                    browseId.isNotBlank() && title.isNotEmpty()
                ) {
                    if (seenArtists.add(browseId)) artists.add(Artist(title, browseId, thumbUrl))
                } else {
                    val videoId = card.optJSONObject("onTap")?.optJSONObject("watchEndpoint")?.optString("videoId")
                        ?.ifBlank { null }
                        ?: card.optJSONObject("title")?.optJSONArray("runs")?.optJSONObject(0)
                            ?.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")?.optString("videoId")
                            ?.ifBlank { null }
                        ?: card.optJSONArray("buttons")?.optJSONObject(0)
                            ?.optJSONObject("buttonRenderer")?.optJSONObject("navigationEndpoint")
                            ?.optJSONObject("watchEndpoint")?.optString("videoId")?.ifBlank { null }
                    if (!videoId.isNullOrBlank() && title.isNotEmpty() && seenTracks.add(videoId)) {
                        val meta = parseRunsMeta(subRuns)
                        tracks.add(YtmTrack(title, meta.artist ?: "Unknown", meta.album, meta.duration, videoId, thumbUrl))
                    }
                }
            }

            sec.optJSONObject("musicShelfRenderer")?.let { shelf ->
                val shelfTitle = shelf.optJSONObject("title")?.optJSONArray("runs")
                    ?.optJSONObject(0)?.optString("text").orEmpty().lowercase()
                val items = shelf.optJSONArray("contents") ?: return@let
                for (j in 0 until items.length()) {
                    val mrir = items.optJSONObject(j)?.optJSONObject("musicResponsiveListItemRenderer") ?: continue
                    val navPageType = pageTypeOf(mrir.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint"))
                    if (shelfTitle.contains("artist") || navPageType == "MUSIC_PAGE_TYPE_ARTIST") {
                        parseArtistItem(mrir)?.let { a -> if (seenArtists.add(a.id)) artists.add(a) }
                    } else {
                        parseTrackItem(mrir)?.let { t -> if (seenTracks.add(t.videoId)) tracks.add(t) }
                    }
                }
            }
        }

        return if (artists.isEmpty() && tracks.isEmpty()) {
            SearchResult(artists = parseSearchArtists(root), tracks = emptyList(), didYouMean = didYouMean)
        } else {
            SearchResult(artists = artists, tracks = tracks, didYouMean = didYouMean)
        }
    }

    fun parseSections(root: JSONObject): List<Section> {
        val tab = root.optJSONObject("contents")
            ?.optJSONObject("singleColumnBrowseResultsRenderer")
            ?.optJSONArray("tabs")
            ?.optJSONObject(0)
            ?.optJSONObject("tabRenderer") ?: return emptyList()
        val fallbackArtistId = tab.optJSONObject("endpoint")?.optJSONObject("browseEndpoint")?.optString("browseId")?.ifBlank { null }
        val contents = tab.optJSONObject("content")?.optJSONObject("sectionListRenderer")?.optJSONArray("contents") ?: return emptyList()
        val out = ArrayList<Section>()

        for (i in 0 until contents.length()) {
            val sec = contents.optJSONObject(i) ?: continue
            sec.optJSONObject("musicShelfRenderer")?.let { shelf ->
                val title = allRunsText(shelf.optJSONObject("title")) ?: "Songs"
                val ep = shelf.optJSONObject("title")?.optJSONArray("runs")?.optJSONObject(0)
                    ?.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")
                    ?: shelf.optJSONObject("bottomEndpoint")?.optJSONObject("browseEndpoint")
                val browseId = ep?.optString("browseId")?.ifBlank { null }
                    ?: if ((shelf.optJSONArray("contents")?.length() ?: 0) > 0) fallbackArtistId else null
                val params = ep?.optString("params")?.ifBlank { null }
                if (!browseId.isNullOrBlank()) out.add(Section(title, browseId, "songs", params))
            }
            sec.optJSONObject("musicCarouselShelfRenderer")?.let { carousel ->
                val header = carousel.optJSONObject("header")?.optJSONObject("musicCarouselShelfBasicHeaderRenderer")
                val title = allRunsText(header?.optJSONObject("title")) ?: "Unknown"
                val ep = header?.optJSONObject("moreContentButton")?.optJSONObject("buttonRenderer")
                    ?.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")
                val browseId = ep?.optString("browseId")?.ifBlank { null }
                val params = ep?.optString("params")?.ifBlank { null }
                val pageType = pageTypeOf(ep)
                val validDiscog = pageType == "MUSIC_PAGE_TYPE_ARTIST_DISCOGRAPHY" || browseId?.startsWith("MPAD") == true
                val validPlaylist = pageType == "MUSIC_PAGE_TYPE_PLAYLIST" || browseId?.startsWith("VL") == true
                if (!browseId.isNullOrBlank() && (validDiscog || validPlaylist)) {
                    val type = when {
                        title.contains("album", ignoreCase = true) -> "albums"
                        title.contains("single", ignoreCase = true) || title.contains("ep", ignoreCase = true) -> "singles"
                        title.contains("video", ignoreCase = true) -> "videos"
                        else -> title.lowercase()
                    }
                    out.add(Section(title, browseId, type, params))
                }
            }
        }
        return out
    }

    fun parseTracks(root: JSONObject): TracksPage {
        val twoCol = root.optJSONObject("contents")?.optJSONObject("twoColumnBrowseResultsRenderer")
        var shelf: JSONObject? = null
        var headerAlbum: String? = null
        var headerArtist: String? = null
        var headerCover: String? = null

        if (twoCol != null) {
            val sec0 = twoCol.optJSONObject("secondaryContents")?.optJSONObject("sectionListRenderer")
                ?.optJSONArray("contents")?.optJSONObject(0)
            shelf = sec0?.optJSONObject("musicPlaylistShelfRenderer") ?: sec0?.optJSONObject("musicShelfRenderer")
            val respHeader = twoCol.optJSONArray("tabs")?.optJSONObject(0)?.optJSONObject("tabRenderer")
                ?.optJSONObject("content")?.optJSONObject("sectionListRenderer")?.optJSONArray("contents")
                ?.optJSONObject(0)?.optJSONObject("musicResponsiveHeaderRenderer")
                ?: root.optJSONObject("header")?.optJSONObject("musicDetailHeaderRenderer")
            if (respHeader != null) {
                headerAlbum = allRunsText(respHeader.optJSONObject("title"))
                val strapRuns = respHeader.optJSONObject("straplineTextOne")?.optJSONArray("runs")
                    ?: respHeader.optJSONObject("subtitle")?.optJSONArray("runs")
                headerArtist = parseRunsMeta(strapRuns).artist
                headerCover = lastThumbUrl(respHeader.optJSONObject("thumbnail"))
            }
        }

        if (shelf == null) {
            val firstContent = root.optJSONObject("contents")?.optJSONObject("singleColumnBrowseResultsRenderer")
                ?.optJSONArray("tabs")?.optJSONObject(0)?.optJSONObject("tabRenderer")
                ?.optJSONObject("content")?.optJSONObject("sectionListRenderer")?.optJSONArray("contents")?.optJSONObject(0)
            shelf = firstContent?.optJSONObject("musicPlaylistShelfRenderer")
                ?: firstContent?.optJSONObject("musicShelfRenderer")
                ?: firstContent?.optJSONObject("gridRenderer")
                ?: firstContent?.optJSONObject("musicGridRenderer")
                ?: firstContent?.optJSONObject("itemSectionRenderer")?.optJSONArray("contents")?.optJSONObject(0)?.let { c ->
                    c.optJSONObject("gridRenderer") ?: c.optJSONObject("musicGridRenderer") ?: c.optJSONObject("musicShelfRenderer")
                }
        }
        if (shelf == null) return TracksPage(emptyList(), null)
        val items = shelf.optJSONArray("contents") ?: shelf.optJSONArray("items") ?: JSONArray()
        val continuations = shelf.optJSONArray("continuations")
        return parseItemsList(items, continuations, headerAlbum, headerArtist, headerCover)
    }

    fun parseContinuation(root: JSONObject): TracksPage {
        val cont = root.optJSONObject("continuationContents")
        val shelf = cont?.optJSONObject("musicPlaylistShelfContinuation")
            ?: cont?.optJSONObject("musicShelfContinuation")
            ?: cont?.optJSONObject("gridContinuation")
            ?: cont?.optJSONObject("musicGridContinuation")
        if (shelf != null) {
            val items = shelf.optJSONArray("contents") ?: shelf.optJSONArray("items") ?: JSONArray()
            return parseItemsList(items, shelf.optJSONArray("continuations"))
        }
        val actions = root.optJSONArray("onResponseReceivedActions") ?: return TracksPage(emptyList(), null)
        for (i in 0 until actions.length()) {
            val items = actions.optJSONObject(i)?.optJSONObject("appendContinuationItemsAction")?.optJSONArray("continuationItems")
            if (items != null) return parseItemsList(items, null)
        }
        return TracksPage(emptyList(), null)
    }

    fun parseRadio(root: JSONObject): List<YtmTrack> {
        val contents = root.optJSONObject("contents")
            ?.optJSONObject("singleColumnMusicWatchNextResultsRenderer")
            ?.optJSONObject("tabbedRenderer")
            ?.optJSONObject("watchNextTabbedResultsRenderer")
            ?.optJSONArray("tabs")?.optJSONObject(0)?.optJSONObject("tabRenderer")
            ?.optJSONObject("content")?.optJSONObject("musicQueueRenderer")
            ?.optJSONObject("content")?.optJSONObject("playlistPanelRenderer")
            ?.optJSONArray("contents") ?: return emptyList()

        val out = ArrayList<YtmTrack>()
        val seen = HashSet<String>()
        for (i in 0 until contents.length()) {
            val item = contents.optJSONObject(i) ?: continue
            val vr = item.optJSONObject("playlistPanelVideoRenderer")
                ?: item.optJSONObject("playlistPanelVideoWrapperRenderer")
                    ?.optJSONObject("primaryRenderer")?.optJSONObject("playlistPanelVideoRenderer")
                ?: continue
            val videoId = vr.optString("videoId").ifBlank { null } ?: continue
            if (!seen.add(videoId)) continue
            val title = allRunsText(vr.optJSONObject("title")) ?: "Unknown"
            val bylineRuns = vr.optJSONObject("longBylineText")?.optJSONArray("runs")
            val metaParts = ArrayList<String>()
            if (bylineRuns != null) {
                for (j in 0 until bylineRuns.length()) {
                    val txt = bylineRuns.optJSONObject(j)?.optString("text")?.trim().orEmpty()
                    if (txt.isNotEmpty() && txt != "•") metaParts.add(txt)
                }
            }
            val artist = metaParts.getOrNull(0) ?: "Unknown"
            val album = metaParts.getOrNull(1)
            val duration = vr.optJSONObject("lengthText")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")?.ifBlank { null }
            val coverUrl = lastThumbUrl(vr.optJSONObject("thumbnail"))
            out.add(YtmTrack(title, artist, album, duration, videoId, coverUrl))
        }
        return out
    }

    fun parseHomeShelves(root: JSONObject): List<Shelf> {
        val contents = root.optJSONObject("contents")
            ?.optJSONObject("singleColumnBrowseResultsRenderer")
            ?.optJSONArray("tabs")?.optJSONObject(0)?.optJSONObject("tabRenderer")
            ?.optJSONObject("content")?.optJSONObject("sectionListRenderer")?.optJSONArray("contents")
            ?: return emptyList()

        val shelves = ArrayList<Shelf>()
        for (i in 0 until contents.length()) {
            val carousel = contents.optJSONObject(i)?.optJSONObject("musicCarouselShelfRenderer") ?: continue
            val title = allRunsText(
                carousel.optJSONObject("header")?.optJSONObject("musicCarouselShelfBasicHeaderRenderer")?.optJSONObject("title"),
            ) ?: continue
            val items = carousel.optJSONArray("contents") ?: continue
            val tracks = ArrayList<YtmTrack>()
            val seen = HashSet<String>()
            for (j in 0 until items.length()) {
                val item = items.optJSONObject(j) ?: continue
                val t = item.optJSONObject("musicResponsiveListItemRenderer")?.let { parseTrackItem(it) }
                    ?: item.optJSONObject("musicTwoRowItemRenderer")?.let { parseTwoRowSong(it) }
                    ?: continue
                if (seen.add(t.videoId)) tracks.add(t)
            }
            if (tracks.isNotEmpty()) shelves.add(Shelf(title, tracks))
        }
        return shelves
    }

    // ---- Helper parsers -------------------------------------------------------------------------

    private fun parseItemsList(
        items: JSONArray,
        continuations: JSONArray?,
        fallbackAlbum: String? = null,
        fallbackArtist: String? = null,
        fallbackCover: String? = null,
    ): TracksPage {
        val tracks = ArrayList<YtmTrack>()
        val albums = ArrayList<AlbumItem>()
        var ctoken = continuations?.optJSONObject(0)?.optJSONObject("nextContinuationData")?.optString("continuation")?.ifBlank { null }

        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            if (ctoken == null) {
                ctoken = item.optJSONObject("continuationItemRenderer")
                    ?.optJSONObject("continuationEndpoint")
                    ?.optJSONObject("continuationCommand")
                    ?.optString("token")?.ifBlank { null }
            }
            item.optJSONObject("musicResponsiveListItemRenderer")?.let { mrir ->
                parseTrackItem(mrir, fallbackAlbum, fallbackArtist, fallbackCover)?.let { tracks.add(it) }
            }
            item.optJSONObject("musicTwoRowItemRenderer")?.let { twoRow ->
                parseAlbumItem(twoRow)?.let { albums.add(it) }
            }
        }
        return TracksPage(tracks, ctoken, albums)
    }

    private fun parseArtistItem(mrir: JSONObject): Artist? {
        val name = mrir.optJSONArray("flexColumns")?.optJSONObject(0)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")?.trim().orEmpty()
        val id = mrir.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")?.optString("browseId").orEmpty()
        if (id.isBlank() || name.isEmpty()) return null
        val avatar = lastThumbUrl(mrir.optJSONObject("thumbnail"))
        return Artist(name, id, avatar)
    }

    private fun parseAlbumItem(twoRow: JSONObject): AlbumItem? {
        val title = allRunsText(twoRow.optJSONObject("title"))?.trim().orEmpty()
        val ep = twoRow.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint") ?: return null
        val id = ep.optString("browseId").ifBlank { null } ?: return null
        if (title.isEmpty()) return null
        val params = ep.optString("params").ifBlank { null }
        val subtitle = allRunsText(twoRow.optJSONObject("subtitle"))?.trim()
        val coverUrl = lastThumbUrl(twoRow.optJSONObject("thumbnailRenderer"))
        return AlbumItem(title, subtitle, id, params, coverUrl)
    }

    private fun parseTwoRowSong(twoRow: JSONObject): YtmTrack? {
        val videoId = twoRow.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")?.optString("videoId")?.ifBlank { null }
            ?: return null
        val title = allRunsText(twoRow.optJSONObject("title")) ?: return null
        val subRuns = twoRow.optJSONObject("subtitle")?.optJSONArray("runs")
        var artist = "Unknown"
        if (subRuns != null) {
            for (i in 0 until subRuns.length()) {
                val txt = subRuns.optJSONObject(i)?.optString("text")?.trim().orEmpty()
                if (txt.isEmpty() || txt == "•" || txt.equals("Song", true) || txt.equals("Video", true)) continue
                artist = txt
                break
            }
        }
        val coverUrl = lastThumbUrl(twoRow.optJSONObject("thumbnailRenderer"))
        return YtmTrack(title, artist, null, null, videoId, coverUrl)
    }

    private fun parseTrackItem(
        mrir: JSONObject,
        fallbackAlbum: String? = null,
        fallbackArtist: String? = null,
        fallbackCover: String? = null,
    ): YtmTrack? {
        val flex = mrir.optJSONArray("flexColumns") ?: return null
        val col0Text = flex.optJSONObject(0)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text")
        val title = allRunsText(col0Text) ?: "Unknown"
        val videoId = mrir.optJSONObject("playlistItemData")?.optString("videoId")?.ifBlank { null }
            ?: col0Text?.optJSONArray("runs")?.optJSONObject(0)
                ?.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")?.optString("videoId")?.ifBlank { null }
            ?: mrir.optJSONObject("overlay")?.optJSONObject("musicItemThumbnailOverlayRenderer")
                ?.optJSONObject("content")?.optJSONObject("musicPlayButtonRenderer")
                ?.optJSONObject("playNavigationEndpoint")?.optJSONObject("watchEndpoint")
                ?.optString("videoId")?.ifBlank { null }
            ?: return null

        var artist: String? = null
        var album: String? = null
        var duration: String? = null

        for (c in 1 until flex.length()) {
            val runs = flex.optJSONObject(c)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text")?.optJSONArray("runs")
            val meta = parseRunsMeta(runs)
            if (artist == null && meta.artist != null) artist = meta.artist
            if (album == null && meta.album != null) album = meta.album
            if (duration == null && meta.duration != null) duration = meta.duration
        }
        if (duration == null) {
            val fixed = mrir.optJSONArray("fixedColumns")
            if (fixed != null) {
                for (i in 0 until fixed.length()) {
                    val runs = fixed.optJSONObject(i)?.optJSONObject("musicResponsiveListItemFixedColumnRenderer")
                        ?.optJSONObject("text")?.optJSONArray("runs")
                    val d = parseRunsMeta(runs).duration
                    if (d != null) {
                        duration = d
                        break
                    }
                }
            }
        }
        val coverUrl = lastThumbUrl(mrir.optJSONObject("thumbnail")) ?: fallbackCover
        return YtmTrack(
            title = title,
            artist = artist ?: fallbackArtist ?: "Unknown",
            album = album ?: fallbackAlbum,
            duration = duration,
            videoId = videoId,
            coverUrl = coverUrl,
        )
    }

    private data class RunsMeta(val artist: String?, val album: String?, val duration: String?)

    private fun parseRunsMeta(runs: JSONArray?): RunsMeta {
        if (runs == null) return RunsMeta(null, null, null)
        val typedArtists = ArrayList<String>()
        var fallbackArtist: String? = null
        var album: String? = null
        var duration: String? = null

        for (i in 0 until runs.length()) {
            val run = runs.optJSONObject(i) ?: continue
            val text = run.optString("text").trim()
            if (text.isEmpty() || text == "•" || text == "&" || text == ",") continue
            val ep = run.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")
            when (pageTypeOf(ep)) {
                "MUSIC_PAGE_TYPE_ARTIST" -> typedArtists.add(text)
                "MUSIC_PAGE_TYPE_ALBUM" -> if (album == null) album = text
                "MUSIC_PAGE_TYPE_USER_CHANNEL" -> if (fallbackArtist == null) fallbackArtist = text
                else -> when {
                    Regex("^\\d+:\\d{2}(:\\d{2})?$").matches(text) -> if (duration == null) duration = text
                    ep?.optString("browseId")?.startsWith("MPRE") == true -> if (album == null) album = text
                    !isMetadataNoise(text) -> if (fallbackArtist == null) fallbackArtist = text
                }
            }
        }
        val artist = if (typedArtists.isNotEmpty()) typedArtists.joinToString(", ") else fallbackArtist
        return RunsMeta(artist, album, duration)
    }

    private fun isMetadataNoise(text: String): Boolean {
        val low = text.lowercase()
        return low in setOf("song", "video", "album", "single", "ep", "playlist", "podcast", "episode", "live", "artist") ||
            low.endsWith(" plays") || low.endsWith(" play") || low.endsWith(" views") || low.endsWith(" view") ||
            Regex("^\\d{4}$").matches(low)
    }

    private fun extractDidYouMean(sec: JSONObject?): String? {
        if (sec == null) return null
        sec.optJSONObject("didYouMeanRenderer")?.optJSONObject("correctedQuery")?.let { q ->
            return allRunsText(q)?.ifBlank { null }
        }
        sec.optJSONObject("showingResultsForRenderer")?.optJSONObject("correctedQuery")?.let { q ->
            return allRunsText(q)?.ifBlank { null }
        }
        return null
    }

    private fun pageTypeOf(ep: JSONObject?): String? =
        ep?.optJSONObject("browseEndpointContextSupportedConfigs")
            ?.optJSONObject("browseEndpointContextMusicConfig")
            ?.optString("pageType")?.ifBlank { null }

    private fun allRunsText(obj: JSONObject?): String? {
        val runs = obj?.optJSONArray("runs") ?: return null
        val sb = StringBuilder()
        for (i in 0 until runs.length()) sb.append(runs.optJSONObject(i)?.optString("text").orEmpty())
        return sb.toString().ifBlank { null }
    }

    private fun lastThumbUrl(thumbObj: JSONObject?): String? {
        val renderer = thumbObj?.optJSONObject("musicThumbnailRenderer") ?: thumbObj ?: return null
        val arr = renderer.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            ?: renderer.optJSONArray("thumbnails") ?: return null
        if (arr.length() == 0) return null
        return arr.optJSONObject(arr.length() - 1)?.optString("url")?.ifBlank { null }
    }
}
