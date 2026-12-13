package com.scell.moonlight.audio

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Atomic JSON persistence for resume position, queue order, shuffle round, and user volume.
 */
class ResumeStore(private val file: File) {

    data class SavedSession(
        val currentId: String?,
        val currentRef: String?,
        val positionMs: Long,
        val volume: Float,
        val original: List<String>,
        val order: List<String>,
        val played: List<String>,
        val shuffle: Boolean,
        val repeat: RepeatMode,
    )

    @Synchronized
    fun load(): SavedSession? {
        val obj = parse(file) ?: parse(File(file.path + ".bak")) ?: return null
        fun list(key: String): List<String> {
            val arr = obj.optJSONArray(key) ?: return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i)
                    if (v.isNotEmpty()) add(v)
                }
            }
        }
        val repeat = try {
            RepeatMode.valueOf(obj.optString("repeat", RepeatMode.OFF.name))
        } catch (_: Exception) {
            RepeatMode.OFF
        }
        return SavedSession(
            currentId = obj.optString("id").ifBlank { null },
            currentRef = obj.optString("ref").ifBlank { null },
            positionMs = obj.optLong("ms", 0L).coerceAtLeast(0L),
            volume = obj.optDouble("volume", 0.8).toFloat().coerceIn(0f, 1f),
            original = list("qOrig"),
            order = list("qOrder"),
            played = list("qPlayed"),
            shuffle = obj.optBoolean("shuffle", false),
            repeat = repeat,
        )
    }

    @Synchronized
    fun save(session: SavedSession): Boolean {
        return try {
            file.parentFile?.mkdirs()
            if (file.isFile && parse(file) != null) {
                file.copyTo(File(file.path + ".bak"), overwrite = true)
            }
            val obj = JSONObject()
                .put("v", 1)
                .put("id", session.currentId ?: "")
                .put("ref", session.currentRef ?: "")
                .put("ms", session.positionMs.coerceAtLeast(0L))
                .put("volume", session.volume.toDouble())
                .put("qOrig", JSONArray(session.original))
                .put("qOrder", JSONArray(session.order))
                .put("qPlayed", JSONArray(session.played))
                .put("shuffle", session.shuffle)
                .put("repeat", session.repeat.name)
            val text = obj.toString(2)
            val tmp = File(file.path + ".tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun parse(f: File): JSONObject? = try {
        if (f.isFile && f.length() in 1L..5_000_000L) JSONObject(f.readText(Charsets.UTF_8)) else null
    } catch (_: Exception) {
        null
    }
}
