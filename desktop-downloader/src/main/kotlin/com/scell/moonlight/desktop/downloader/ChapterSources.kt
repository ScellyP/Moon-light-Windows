package com.scell.moonlight.desktop.downloader

import com.scell.moonlight.model.Chapters
import java.io.File
import java.security.MessageDigest

/**
 * Keeps full source MP3s of chapter-split videos in <root>/ChapterSources (not scanned as songs)
 * so individual chapters can be re-trimmed along the full timeline (ported from ChapterSources.kt).
 */
class ChapterSources(private val dir: File) {

    companion object {
        private val FILE_RE = Regex("[0-9a-f]{40}\\.mp3(\\.part)?")

        fun nameFor(url: String): String {
            val plain = Chapters.plainUrl(url)
            val hex = MessageDigest.getInstance("SHA-1")
                .digest(plain.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            return "$hex.mp3"
        }
    }

    fun fileFor(name: String): File = File(dir, name)

    fun keep(staged: File, url: String): String? {
        if (!staged.isFile || staged.length() <= 0L) return null
        return try {
            dir.mkdirs()
            val name = nameFor(url)
            val target = File(dir, name)
            val part = File(dir, "$name.part")
            staged.copyTo(part, overwrite = true)
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
            name
        } catch (_: Exception) {
            null
        }
    }

    fun prune(inUse: Set<String>) {
        if (!dir.isDirectory) return
        dir.listFiles()?.forEach { f ->
            if (FILE_RE.matches(f.name) && f.name !in inUse) {
                try {
                    f.delete()
                } catch (_: Exception) {
                }
            }
        }
    }
}
