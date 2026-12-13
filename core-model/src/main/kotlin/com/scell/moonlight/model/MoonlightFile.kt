package com.scell.moonlight.model

import java.io.File
import java.io.StringReader

/**
 * Pure-JVM parser and builder for `.moonlight` playlist link files (MoonlightFile.kt).
 */
object MoonlightFile {
    data class Item(val link: String, val videoId: String?, val title: String, val artist: String)
    data class Parsed(val name: String, val description: String, val items: List<Item>)

    const val MAX_BYTES = 2_000_000L
    private val idPattern = Regex(
        "(?:youtube\\.com/watch\\?[^#\\s]*\\bv=|youtu\\.be/|youtube\\.com/shorts/)([\\w-]{11})",
        RegexOption.IGNORE_CASE,
    )

    fun extractYouTubeId(url: String?): String? = url?.let { idPattern.find(it)?.groupValues?.get(1) }

    fun looksRight(text: String): Boolean {
        val head = text.take(4000)
        return head.contains("# Moonlight playlist links", true) ||
            Regex("(?m)^#\\s*name\\s*:", RegexOption.IGNORE_CASE).containsMatchIn(head)
    }

    fun parse(text: String, fallbackName: String = "Playlist"): Parsed? {
        if (!looksRight(text)) return null
        var name = ""
        var description = ""
        var label = ""
        val items = ArrayList<Item>()
        val seen = HashSet<String>()
        for (raw in StringReader(text).readLines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#")) {
                val body = line.removePrefix("#").trim()
                val n = Regex("^name\\s*:\\s*(.+)$", RegexOption.IGNORE_CASE).find(body)
                val d = Regex("^description\\s*:\\s*(.+)$", RegexOption.IGNORE_CASE).find(body)
                when {
                    n != null -> if (name.isEmpty()) name = n.groupValues[1].trim()
                    d != null -> if (description.isEmpty()) description = d.groupValues[1].trim()
                    body.startsWith("Moonlight playlist", true) ||
                        body.startsWith("songs:", true) ||
                        body.startsWith("One link per line", true) -> Unit
                    else -> label = body
                }
                continue
            }
            val link = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
                .find(line)?.value?.trimEnd(')', ']', '>', ',', '.') ?: continue
            if (!seen.add(link)) continue
            val cut = label.lastIndexOf(" - ")
            val title = if (cut > 0) label.substring(0, cut).trim() else label
            val artist = if (cut > 0) label.substring(cut + 3).trim() else ""
            items.add(Item(link, extractYouTubeId(link), title, artist))
            label = ""
        }
        val clean = SongNames.cleanFolder(
            name.ifEmpty { fallbackName.removeSuffix(".bin").removeSuffix(".moonlight") },
        ).ifEmpty { "Playlist" }
        return Parsed(clean, description, items)
    }

    fun readFile(file: File): Parsed? {
        if (!file.isFile || file.length() > MAX_BYTES) return null
        return try {
            parse(file.readText(Charsets.UTF_8), file.name)
        } catch (_: Exception) {
            null
        }
    }

    /** Builds `.moonlight` file contents using each local track's embedded WOAS/purl source URL. */
    fun build(
        name: String,
        description: String,
        tracks: List<Track>,
        sourceUrlReader: (File) -> String? = { Id3Tag.readSourceUrl(it) },
    ): Pair<String, Int> {
        fun one(s: String) = s.replace(Regex("\\s+"), " ").trim()
        val body = StringBuilder()
        var withLink = 0
        val seen = HashSet<String>()
        for (t in tracks) {
            val rawUrl = try {
                sourceUrlReader(File(t.id))
            } catch (_: Exception) {
                null
            } ?: continue
            val url = Chapters.plainUrl(rawUrl)
            if (!Regex("^https?://\\S+$").matches(url) || !seen.add(url)) continue
            withLink++
            val label = one(t.title) + if (t.artist.isNotBlank()) " - " + one(t.artist) else ""
            body.append("# ").append(label).append('\n').append(url).append("\n\n")
        }
        val head = StringBuilder("# Moonlight playlist links\n# name: ${one(name)}\n")
        if (description.isNotBlank()) head.append("# description: ${one(description)}\n")
        head.append("# songs: ${tracks.size} ($withLink with a source link)\n# One link per line. Lines that start with # are notes.\n\n")
        return head.append(body).toString() to withLink
    }
}
