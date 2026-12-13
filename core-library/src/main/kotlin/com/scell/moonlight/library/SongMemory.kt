package com.scell.moonlight.library

import com.scell.moonlight.model.Track
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Liked songs and Recently played persisted in <root>/favorites.txt and <root>/recents.txt.
 *
 * Uses canonical refs ("Songs/Name.mp3", "Audio/Folder/Name.mp3") in memory and translates
 * Android absolute paths (/storage/emulated/0/...) on read and write via [MoonlightRefs]
 * so the files remain 100% two-way compatible with Moonlight Android.
 */
class SongMemory(private val rootDir: File) {

    companion object {
        const val MAX_RECENT = 100
        private const val FAV_HEADER =
            "# Moonlight favourites: the songs you liked. One song per line, separated by tabs:\n" +
                "# date liked <TAB> title <TAB> artist <TAB> album <TAB> playlist <TAB> length <TAB> file path\n"
        private const val REC_HEADER =
            "# Moonlight recently played songs, newest first (up to 100). One song per line, separated by tabs:\n" +
                "# date last played <TAB> title <TAB> artist <TAB> album <TAB> playlist <TAB> length <TAB> file path\n"
    }

    data class Row(
        val t: Long,
        val title: String,
        val artist: String,
        val album: String,
        val playlist: String,
        val length: String,
    )

    private val _likedRefs = MutableStateFlow<List<String>>(emptyList())
    val likedRefs: StateFlow<List<String>> = _likedRefs.asStateFlow()

    private val _recentRefs = MutableStateFlow<List<String>>(emptyList())
    val recentRefs: StateFlow<List<String>> = _recentRefs.asStateFlow()

    private val likedAt = HashMap<String, Long>()
    private val playedAt = HashMap<String, Long>()
    private val details = HashMap<String, Row>()
    private var loaded = false

    private fun newDateFormat() = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

    @Synchronized
    fun load(): Boolean {
        if (loaded) return true
        val fav = readRows("favorites.txt") ?: return false
        val rec = readRows("recents.txt") ?: return false
        fav.forEach { (ref, row) ->
            details[ref] = row
            if (row.t > 0L) likedAt[ref] = row.t
        }
        rec.forEach { (ref, row) ->
            details[ref] = row
            if (row.t > 0L) playedAt[ref] = row.t
        }
        loaded = true
        _likedRefs.value = fav.map { it.first }.distinct()
        _recentRefs.value = rec.map { it.first }.distinct().take(MAX_RECENT)
        return true
    }

    @Synchronized
    fun reload(): Boolean {
        loaded = false
        likedAt.clear()
        playedAt.clear()
        details.clear()
        return load()
    }

    fun isLiked(track: Track): Boolean = track.ref in _likedRefs.value

    fun isLikedRef(ref: String): Boolean = ref in _likedRefs.value

    fun likedAtMs(ref: String): Long = likedAt[ref] ?: 0L

    fun lastPlayedAt(ref: String): Long = playedAt[ref] ?: 0L

    fun detailsFor(ref: String): Row? = details[ref]

    @Synchronized
    fun toggleLike(track: Track, trackLookup: (String) -> Track? = { if (it == track.ref) track else null }): Boolean {
        if (track.id.startsWith("yt:") || track.ref.isBlank()) return false
        if (!load()) return false
        val list = _likedRefs.value
        val nowLiked = track.ref !in list
        if (!nowLiked) {
            _likedRefs.value = list - track.ref
            likedAt.remove(track.ref)
        } else {
            _likedRefs.value = list + track.ref
            likedAt[track.ref] = System.currentTimeMillis()
        }
        flush(trackLookup)
        return nowLiked
    }

    @Synchronized
    fun recordPlayed(track: Track, trackLookup: (String) -> Track? = { if (it == track.ref) track else null }) {
        if (track.id.startsWith("yt:") || track.ref.isBlank()) return
        if (!load()) return
        playedAt[track.ref] = System.currentTimeMillis()
        _recentRefs.value = (listOf(track.ref) + _recentRefs.value.filter { it != track.ref }).take(MAX_RECENT)
        flush(trackLookup)
    }

    @Synchronized
    fun flush(trackLookup: (String) -> Track? = { null }) {
        if (!loaded) return
        val now = System.currentTimeMillis()
        val fav = _likedRefs.value.map { it to rowFor(it, likedAt[it] ?: now, trackLookup) }
        val rec = _recentRefs.value.map { it to rowFor(it, playedAt[it] ?: now, trackLookup) }
        (fav + rec).forEach { (ref, row) -> details[ref] = row }
        write("favorites.txt", FAV_HEADER, fav)
        write("recents.txt", REC_HEADER, rec)
    }

    @Synchronized
    fun replaceFromSync(
        likes: List<Pair<String, Row>>,
        recents: List<Pair<String, Row>>,
    ) {
        val cleanLikes = likes.filter { MoonlightRefs.isSafeRef(it.first) }.distinctBy { it.first }
        val cleanRecents = recents.filter { MoonlightRefs.isSafeRef(it.first) }.distinctBy { it.first }.take(MAX_RECENT)
        likedAt.clear()
        playedAt.clear()
        details.clear()
        cleanLikes.forEach { (ref, row) ->
            details[ref] = row
            if (row.t > 0L) likedAt[ref] = row.t
        }
        cleanRecents.forEach { (ref, row) ->
            details[ref] = row
            if (row.t > 0L) playedAt[ref] = row.t
        }
        loaded = true
        _likedRefs.value = cleanLikes.map { it.first }
        _recentRefs.value = cleanRecents.map { it.first }
        write("favorites.txt", FAV_HEADER, cleanLikes)
        write("recents.txt", REC_HEADER, cleanRecents)
    }

    private fun rowFor(ref: String, t: Long, trackLookup: (String) -> Track?): Row {
        val track = trackLookup(ref)
        val old = details[ref]
        if (track != null) {
            val sec = track.durationSec.roundToInt()
            val len = if (sec > 0) "${sec / 60}:${(sec % 60).toString().padStart(2, '0')}" else ""
            return Row(
                t = t,
                title = track.title.ifBlank { stem(ref) },
                artist = track.artist,
                album = track.album,
                playlist = track.playlists.firstOrNull() ?: "",
                length = len,
            )
        }
        return Row(
            t = t,
            title = old?.title?.ifBlank { null } ?: stem(ref),
            artist = old?.artist ?: "",
            album = old?.album ?: "",
            playlist = old?.playlist ?: "",
            length = old?.length ?: "",
        )
    }

    private fun stem(ref: String) = ref.substringAfterLast('/').substringBeforeLast('.')

    private fun clean(s: String) = s.replace(Regex("[\\u0000-\\u001f]+"), " ").trim()

    private fun write(name: String, header: String, rows: List<Pair<String, Row>>) {
        try {
            rootDir.mkdirs()
            val fmt = newDateFormat()
            val text = StringBuilder(header)
            for ((ref, r) in rows) {
                val diskPath = MoonlightRefs.refToPhonePath(ref) ?: ref
                text.append(
                    listOf(
                        fmt.format(Date(r.t)),
                        clean(r.title),
                        clean(r.artist),
                        clean(r.album),
                        clean(r.playlist),
                        clean(r.length),
                        clean(diskPath),
                    ).joinToString("\t"),
                ).append('\n')
            }
            val target = File(rootDir, name)
            val tmp = File(rootDir, "$name.tmp")
            tmp.writeText(text.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(text.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Exception) {
        }
    }

    private fun readRows(name: String): List<Pair<String, Row>>? {
        return try {
            val f = File(rootDir, name)
            if (!f.exists()) return emptyList()
            val fmt = newDateFormat()
            f.readLines(Charsets.UTF_8).mapNotNull { line ->
                if (line.isBlank() || line.startsWith("#")) return@mapNotNull null
                val p = line.split('\t')
                if (p.size < 7) return@mapNotNull null
                val rawPath = p.drop(6).joinToString("\t").trim()
                if (rawPath.isEmpty()) return@mapNotNull null
                val ref = MoonlightRefs.phonePathToRef(rawPath) ?: return@mapNotNull null
                val t = try {
                    fmt.parse(p[0].trim())?.time ?: 0L
                } catch (_: Exception) {
                    0L
                }
                ref to Row(t, p[1].trim(), p[2].trim(), p[3].trim(), p[4].trim(), p[5].trim())
            }
        } catch (_: Exception) {
            null
        }
    }
}
