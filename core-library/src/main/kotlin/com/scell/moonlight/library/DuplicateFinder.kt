package com.scell.moonlight.library

import com.scell.moonlight.model.Chapters
import com.scell.moonlight.model.Track
import java.io.File
import java.text.Normalizer

/**
 * Finds duplicate songs and merges chosen copies into <root>/Duplicates (ported from DuplicateReview.kt).
 */
object DuplicateFinder {
    data class DuplicatePair(val keep: Track, val drop: Track)

    private val accentMarks = Regex("\\p{M}+")
    private val nonWord = Regex("[^\\p{L}\\p{N}]+")
    private val ytIdPattern = Regex(
        "(?:youtube\\.com/watch\\?[^#\\s]*\\bv=|youtu\\.be/|youtube\\.com/shorts/)([\\w-]{11})",
        RegexOption.IGNORE_CASE,
    )

    fun pairKey(a: String, b: String): String = if (a < b) "$a\u0001$b" else "$b\u0001$a"

    private fun norm(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD)
            .replace(accentMarks, "")
            .lowercase()
            .replace(nonWord, " ")
            .trim()

    fun sourceKey(url: String?): String {
        if (url.isNullOrBlank()) return ""
        val m = ytIdPattern.find(url)
        val chapter = Chapters.chapterNumber(url)?.let { ":c$it" } ?: ""
        return (if (m != null) "yt:" + m.groupValues[1] else Chapters.plainUrl(url).trim().lowercase().substringBefore('#')) + chapter
    }

    fun find(
        tracks: List<Track>,
        ignoredPairKeys: Set<String> = emptySet(),
        likedRefs: Set<String> = emptySet(),
        currentTrackId: String? = null,
        sourceUrlReader: (File) -> String? = { LibraryScanner.readSourceUrl(it) },
        isLegacyChapterTrack: (Track) -> Boolean = { false },
        limit: Int = 100,
    ): List<DuplicatePair> {
        val n = tracks.size
        val parent = IntArray(n) { it }
        fun root(i: Int): Int {
            var x = i
            while (parent[x] != x) {
                parent[x] = parent[parent[x]]
                x = parent[x]
            }
            return x
        }
        fun join(a: Int, b: Int) {
            val x = root(a)
            val y = root(b)
            if (x != y) parent[y] = x
        }

        val sources = Array(n) { i ->
            try {
                sourceUrlReader(File(tracks[i].id))
            } catch (_: Exception) {
                null
            }
        }
        val oldChapter = BooleanArray(n) { i ->
            Chapters.chapterNumber(sources[i]) == null && isLegacyChapterTrack(tracks[i])
        }

        val byKey = HashMap<String, MutableList<Int>>()
        tracks.forEachIndexed { i, t ->
            if (t.durationSec <= 0 || oldChapter[i]) return@forEachIndexed
            if (Chapters.chapterNumber(sources[i]) != null) return@forEachIndexed
            val title = norm(t.title)
            if (title.isEmpty()) return@forEachIndexed
            val names = t.artist.split(';').map { norm(it) }.filter { it.isNotEmpty() }.sorted()
            if (names.isEmpty()) return@forEachIndexed
            byKey.getOrPut(title + "\u0001" + names.joinToString("|")) { ArrayList() }.add(i)
        }
        byKey.values.forEach { idx ->
            if (idx.size < 2) return@forEach
            idx.sortBy { tracks[it].durationSec }
            for (k in 1 until idx.size) {
                if (tracks[idx[k]].durationSec - tracks[idx[k - 1]].durationSec <= 2.0) join(idx[k - 1], idx[k])
            }
        }

        val bySource = HashMap<String, MutableList<Int>>()
        tracks.forEachIndexed { i, _ ->
            val key = if (oldChapter[i]) "" else sourceKey(sources[i])
            if (key.isNotEmpty()) bySource.getOrPut(key) { ArrayList() }.add(i)
        }
        bySource.values.forEach { idx ->
            for (k in 1 until idx.size) join(idx[0], idx[k])
        }

        val groups = HashMap<Int, MutableList<Int>>()
        for (i in 0 until n) groups.getOrPut(root(i)) { ArrayList() }.add(i)

        fun score(t: Track): Int =
            (if (t.id == currentTrackId) 1000 else 0) +
                (if (t.ref in likedRefs || t.id in likedRefs) 100 else 0) +
                t.playlists.size

        val out = ArrayList<DuplicatePair>()
        groups.values.forEach { idx ->
            if (idx.size < 2) return@forEach
            val group = idx.map { tracks[it] }.sortedWith(
                compareByDescending<Track> { score(it) }.thenBy { File(it.id).lastModified() },
            )
            val keep = group[0]
            for (d in group.drop(1)) {
                if (d.id == currentTrackId) continue
                if (group.any { it !== d && (pairKey(it.ref, d.ref) in ignoredPairKeys || pairKey(it.id, d.id) in ignoredPairKeys) }) {
                    continue
                }
                if (out.size < limit) out.add(DuplicatePair(keep, d))
            }
        }
        return out
    }

    /** Moves [drop] into <libraryRoot>/Duplicates/ and replaces playlist refs with [keep]. */
    fun mergeDuplicate(libraryRoot: File, library: SongLibrary, keep: Track, drop: Track): Boolean {
        val dropFile = File(drop.id)
        if (!dropFile.isFile) return false
        val dupDir = File(libraryRoot, "Duplicates")
        dupDir.mkdirs()
        var target = File(dupDir, dropFile.name)
        var suffix = 2
        while (target.exists()) {
            target = File(dupDir, "${dropFile.nameWithoutExtension} (${suffix++}).${dropFile.extension}")
        }
        val moved = dropFile.renameTo(target) || run {
            try {
                dropFile.copyTo(target, overwrite = false)
                dropFile.delete()
            } catch (_: Exception) {
                false
            }
        }
        if (!moved) return false
        library.replaceRef(drop.ref, keep.ref)
        return true
    }
}
