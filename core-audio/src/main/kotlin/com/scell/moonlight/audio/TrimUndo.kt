package com.scell.moonlight.audio

import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * 7-day MP3 trim undo store in <libraryRoot>/.undo (ported from TrimUndo.kt).
 */
class TrimUndo(private val dir: File, private val now: () -> Long = { System.currentTimeMillis() }) {

    data class Info(val madeAt: Long, val rangeStartMs: Long, val rangeEndMs: Long)

    companion object {
        const val KEEP_MS = 7L * 24 * 60 * 60 * 1000
    }

    private fun key(file: File): String =
        MessageDigest.getInstance("SHA-1")
            .digest(file.absolutePath.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(24)

    private fun audioFor(file: File) = File(dir, key(file) + ".mp3")
    private fun noteFor(file: File) = File(dir, key(file) + ".txt")

    fun keep(file: File, rangeStartMs: Long = -1, rangeEndMs: Long = -1): Boolean = try {
        dir.mkdirs()
        prune()
        val audio = audioFor(file)
        val temp = File(dir, audio.name + ".part")
        file.copyTo(temp, overwrite = true)
        if (temp.length() != file.length()) {
            temp.delete()
            false
        } else {
            if (audio.exists()) audio.delete()
            if (!temp.renameTo(audio)) {
                temp.delete()
                false
            } else {
                noteFor(file).writeText("${now()}|$rangeStartMs|$rangeEndMs")
                true
            }
        }
    } catch (_: Exception) {
        false
    }

    fun info(file: File): Info? = try {
        val note = noteFor(file)
        val audio = audioFor(file)
        if (!note.isFile || !audio.isFile) {
            null
        } else {
            val p = note.readText().trim().split('|')
            val info = Info(p[0].toLong(), p.getOrNull(1)?.toLongOrNull() ?: -1, p.getOrNull(2)?.toLongOrNull() ?: -1)
            if (now() - info.madeAt > KEEP_MS) null else info
        }
    } catch (_: Exception) {
        null
    }

    fun discard(file: File) {
        try {
            audioFor(file).delete()
            noteFor(file).delete()
        } catch (_: Exception) {
        }
    }

    @Throws(IOException::class)
    fun restore(file: File): Info {
        val info = info(file) ?: throw IOException("There is nothing to undo.")
        val audio = audioFor(file)
        val folder = file.absoluteFile.parentFile ?: throw IOException("The song has no folder.")
        val temp = File(folder, ".undo_" + System.nanoTime() + ".part")
        val aside = File(folder, ".undo_" + System.nanoTime() + ".bak")
        try {
            audio.copyTo(temp, overwrite = true)
            if (temp.length() != audio.length() || temp.length() <= 0) throw IOException("The kept copy could not be read.")
            if (!file.renameTo(aside)) throw IOException("The song could not be replaced.")
            if (!temp.renameTo(file)) {
                aside.renameTo(file)
                throw IOException("The song could not be replaced.")
            }
            aside.delete()
        } finally {
            if (temp.exists()) temp.delete()
        }
        discard(file)
        return info
    }

    fun prune() {
        try {
            val limit = now() - KEEP_MS
            dir.listFiles()?.forEach { f ->
                if (f.name.endsWith(".part")) {
                    f.delete()
                    return@forEach
                }
                if (f.name.endsWith(".txt")) {
                    val made = try {
                        f.readText().substringBefore('|').trim().toLong()
                    } catch (_: Exception) {
                        0L
                    }
                    if (made < limit) {
                        f.delete()
                        File(dir, f.name.removeSuffix(".txt") + ".mp3").delete()
                    }
                } else if (f.name.endsWith(".mp3") && !File(dir, f.name.removeSuffix(".mp3") + ".txt").exists()) {
                    f.delete()
                }
            }
        } catch (_: Exception) {
        }
    }
}
