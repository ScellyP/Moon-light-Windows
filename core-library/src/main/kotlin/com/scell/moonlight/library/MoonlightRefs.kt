package com.scell.moonlight.library

/**
 * Canonical relative track ref utilities preserving two-way compatibility
 * with Moonlight Android (/storage/emulated/0/Moonlight and /Novel/Audio).
 */
object MoonlightRefs {
    const val PHONE_MOONLIGHT_PREFIX = "/storage/emulated/0/Moonlight/"
    const val PHONE_AUDIO_PREFIX = "/storage/emulated/0/Novel/Audio/"

    fun isSafeRef(ref: String): Boolean {
        if (ref.isEmpty() || ref.length > 1000) return false
        if (ref.startsWith('/') || ref.contains('\\') || ref.contains('\u0000')) return false
        return ref.split('/').all { part -> part.isNotEmpty() && part != "." && part != ".." }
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
}
