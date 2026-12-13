package com.scell.moonlight.library

import java.io.File

/**
 * Custom playlist covers stored as JPEGs in <root>/playlist-covers/ (ported from PlaylistCovers.kt).
 */
class PlaylistCovers(private val dir: File) {

    fun fileFor(key: String): File {
        val safe = key.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(24)
        val base = if (safe.isEmpty()) "playlist" else safe
        return File(dir, "$base-${Integer.toHexString(key.hashCode())}.jpg")
    }

    @Synchronized
    fun get(key: String): ByteArray? = try {
        fileFor(key).takeIf { it.isFile && it.length() > 0L }?.readBytes()
    } catch (_: Exception) {
        null
    }

    @Synchronized
    fun save(key: String, jpeg: ByteArray): Boolean = try {
        dir.mkdirs()
        val target = fileFor(key)
        val tmp = File(dir, target.name + ".tmp")
        tmp.writeBytes(jpeg)
        if (!tmp.renameTo(target)) {
            target.writeBytes(jpeg)
            tmp.delete()
        }
        true
    } catch (_: Exception) {
        false
    }

    @Synchronized
    fun clear(key: String): Boolean = try {
        val f = fileFor(key)
        !f.exists() || f.delete()
    } catch (_: Exception) {
        false
    }
}
