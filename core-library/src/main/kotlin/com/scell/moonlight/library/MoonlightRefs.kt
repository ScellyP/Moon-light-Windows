package com.scell.moonlight.library

import java.io.File

/**
 * Canonical relative track ref utilities preserving two-way compatibility
 * with Moonlight Android (/storage/emulated/0/Moonlight and /Novel/Audio).
 */
object MoonlightRefs {
    const val PHONE_MOONLIGHT_PREFIX = "/storage/emulated/0/Moonlight/"
    const val PHONE_AUDIO_PREFIX = "/storage/emulated/0/Novel/Audio/"

    val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "aac", "flac", "ogg", "opus", "wav", "webm")
    val IMAGE_EXTENSIONS = listOf("jpg", "jpeg", "png", "webp")

    fun isSafeRef(ref: String?): Boolean {
        if (ref.isNullOrBlank() || ref.length > 1000) return false
        if (ref.startsWith('/') || ref.contains('\\') || ref.contains('\u0000')) return false
        return ref.split('/').all { part -> part.isNotEmpty() && part != "." && part != ".." }
    }

    fun refToFile(root: File, ref: String): File? {
        if (!isSafeRef(ref)) return null
        val target = ref.split('/').fold(root) { acc, part -> File(acc, part) }
        val r = try { root.canonicalFile } catch (_: Exception) { root.absoluteFile }
        val t = try { target.canonicalFile } catch (_: Exception) { target.absoluteFile }
        return if (t.path.startsWith(r.path + File.separator)) t else null
    }

    fun fileToRef(root: File, file: File): String? {
        val r = try { root.canonicalFile } catch (_: Exception) { root.absoluteFile }
        val f = try { file.canonicalFile } catch (_: Exception) { file.absoluteFile }
        if (!f.path.startsWith(r.path + File.separator)) return null
        val rel = f.toRelativeString(r).replace(File.separatorChar, '/')
        return rel.takeIf(::isSafeRef)
    }

    fun phonePathToRef(phonePath: String): String? {
        val normalized = phonePath.replace('\\', '/')
        val moonlightIdx = normalized.indexOf("/Moonlight/")
        if (moonlightIdx >= 0) {
            val ref = normalized.substring(moonlightIdx + "/Moonlight/".length)
            return ref.takeIf(::isSafeRef)
        }
        val audioIdx = normalized.indexOf("/Novel/Audio/")
        if (audioIdx >= 0) {
            val ref = "Audio/" + normalized.substring(audioIdx + "/Novel/Audio/".length)
            return ref.takeIf(::isSafeRef)
        }
        return normalized.takeIf(::isSafeRef)
    }

    fun refToPhonePath(ref: String): String? {
        if (!isSafeRef(ref)) return null
        return if (ref.startsWith("Audio/")) {
            PHONE_AUDIO_PREFIX + ref.removePrefix("Audio/")
        } else {
            PHONE_MOONLIGHT_PREFIX + ref
        }
    }

    fun sidecarCover(audioFile: File): File? {
        val parent = audioFile.parentFile ?: return null
        val stem = audioFile.nameWithoutExtension
        for (ext in IMAGE_EXTENSIONS) {
            val candidate = File(parent, "$stem.$ext")
            if (candidate.isFile) return candidate
        }
        return null
    }
}
