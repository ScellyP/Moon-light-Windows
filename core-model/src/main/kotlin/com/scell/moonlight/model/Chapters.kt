package com.scell.moonlight.model

import org.json.JSONObject
import java.security.MessageDigest

/**
 * Story chapters of a video parsed from yt-dlp JSON, identical to Moonlight Android (Chapters.kt).
 */
object Chapters {
    const val MIN_CHAPTERS = 2

    data class Chapter(val title: String, val startMs: Long, val endMs: Long)

    class Info(val videoTitle: String, val chapters: List<Chapter>) {
        val signature: String get() = signatureOf(chapters)
    }

    fun parse(json: String): Info? {
        val root = try {
            JSONObject(json.trim())
        } catch (_: Exception) {
            return null
        }
        val arr = root.optJSONArray("chapters") ?: return null
        val duration = root.optDouble("duration", Double.NaN)
        val starts = ArrayList<Long>()
        val ends = ArrayList<Long>()
        val titles = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val start = c.optDouble("start_time", Double.NaN)
            if (start.isNaN() || start < 0.0) continue
            starts.add((start * 1000.0).toLong())
            ends.add(
                c.optDouble("end_time", Double.NaN).let { if (it.isNaN()) -1L else (it * 1000.0).toLong() }
            )
            titles.add(c.optString("title").trim())
        }
        val list = ArrayList<Chapter>()
        for (i in starts.indices) {
            val start = starts[i]
            val end = when {
                ends[i] > start -> ends[i]
                i + 1 < starts.size -> starts[i + 1]
                !duration.isNaN() -> (duration * 1000.0).toLong()
                else -> -1L
            }
            if (end <= start) continue
            list.add(Chapter(titles[i].ifEmpty { "Chapter ${list.size + 1}" }, start, end))
        }
        if (list.size < MIN_CHAPTERS) return null
        return Info(root.optString("title").trim(), list)
    }

    fun signatureOf(chapters: List<Chapter>): String {
        val md = MessageDigest.getInstance("SHA-1")
        for (c in chapters) md.update("${c.startMs}|${c.endMs}|${c.title}\n".toByteArray(Charsets.UTF_8))
        return md.digest().joinToString("") { "%02x".format(it) }.take(16)
    }

    private val marker = Regex("[?&]moonlight_chapter=(\\d+)")

    fun sourceFor(url: String, number: Int): String {
        val p = plainUrl(url).substringBefore('#')
        return p + (if ('?' in p) "&" else "?") + "moonlight_chapter=$number"
    }

    fun chapterNumber(source: String?): Int? = source?.let { marker.find(it)?.groupValues?.get(1)?.toIntOrNull() }

    fun plainUrl(source: String): String {
        val hash = source.indexOf('#')
        val frag = if (hash >= 0) source.substring(hash) else ""
        val body = if (hash >= 0) source.substring(0, hash) else source
        val q = body.indexOf('?')
        if (q < 0) return source
        val params = body.substring(q + 1).split('&').filter { it.isNotEmpty() && !it.startsWith("moonlight_chapter=") }
        return body.substring(0, q) + (if (params.isEmpty()) "" else "?" + params.joinToString("&")) + frag
    }

    fun songNames(titles: List<String>, clean: (String) -> String, taken: (String) -> Boolean): List<String> {
        val used = HashSet<String>()
        val out = ArrayList<String>()
        for ((i, t) in titles.withIndex()) {
            val base = clean(t).ifEmpty { "Chapter ${i + 1}" }
            var name = base
            var n = 2
            while (name.lowercase() in used || taken(name)) name = "$base (${n++})"
            used.add(name.lowercase())
            out.add(name)
        }
        return out
    }
}
