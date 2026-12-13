package com.scell.moonlight.model

/**
 * Download & playlist naming rules kept identical to Moonlight Android (SongNames.kt).
 */
object SongNames {
    private val badFolderChars = Regex("[^A-Za-z0-9 _\\-().&',]")
    private val spaces = Regex("\\s+")
    private val webLink = Regex("^https?://\\S+$", RegexOption.IGNORE_CASE)
    private val controlChars = Regex("[\\u0000-\\u001f\\u007f]")
    private val badNameChars = Regex("[\\\\/:*?\"<>|]")

    /** Playlist (folder) name: letters, digits, space and `_ - ( ) . & ' ,` only, at most 60 characters. */
    fun cleanFolder(name: String?): String =
        (name ?: "")
            .replace(badFolderChars, "")
            .replace(spaces, " ")
            .trim()
            .trim('.')
            .trim()
            .take(60)

    fun isWebLink(url: String?): Boolean = url != null && webLink.matches(url)

    /** Song name: control characters become spaces, `\ / : * ? " < > |` are dropped, at most 120 code points. */
    fun cleanSongName(name: String?): String {
        val tidy = (name ?: "")
            .replace(controlChars, " ")
            .replace(badNameChars, "")
            .replace(spaces, " ")
            .trim()
            .trim('.')
            .trim()
        val cut = if (tidy.codePointCount(0, tidy.length) > 120) tidy.offsetByCodePoints(0, 120) else tidy.length
        return tidy.substring(0, cut)
    }

    /**
     * Most useful line of yt-dlp stderr: last "ERROR:" line, else the last non-empty line, up to 300 chars.
     */
    fun failureReason(stderr: String?): String {
        val lines = (stderr ?: "").lines().map { it.trim() }.filter { it.isNotEmpty() }
        val line = lines.lastOrNull { it.startsWith("ERROR:") } ?: lines.lastOrNull() ?: ""
        return line.removePrefix("ERROR:").trim().replace(spaces, " ").take(300)
    }
}
