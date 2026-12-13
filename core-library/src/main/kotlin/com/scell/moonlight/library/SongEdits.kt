package com.scell.moonlight.library

import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Non-destructive metadata overlay stored in <root>/song-edits.json (ported from SongEdits.kt).
 */
class SongEdits(private val file: File) {

    data class Edit(
        val title: String = "",
        val artist: String = "",
        val album: String = "",
    )

    companion object {
        const val MAX_LEN = 200
        private val controlChars = Regex("[\\u0000-\\u001f]")

        fun keyFor(f: File): String = f.name.lowercase(Locale.ROOT) + "|" + f.length()
    }

    private var cache: JSONObject? = null

    private fun parse(f: File): JSONObject? = try {
        if (f.isFile && f.length() > 0L && f.length() <= 5_000_000L) {
            JSONObject(f.readText(Charsets.UTF_8)).optJSONObject("edits")
        } else {
            null
        }
    } catch (_: Exception) {
        null
    }

    @Synchronized
    private fun load(): JSONObject {
        cache?.let { return it }
        val loaded = parse(file) ?: parse(File(file.path + ".bak")) ?: JSONObject()
        cache = loaded
        return loaded
    }

    @Synchronized
    fun get(f: File): Edit? {
        val obj = load().optJSONObject(keyFor(f)) ?: return null
        return Edit(
            title = obj.optString("title"),
            artist = obj.optString("artist"),
            album = obj.optString("album"),
        )
    }

    @Synchronized
    fun allKeys(): Set<String> = load().keySet().toSet()

    @Synchronized
    fun allEntries(): Map<String, Edit> {
        val edits = load()
        val out = LinkedHashMap<String, Edit>()
        for (key in edits.keySet()) {
            val obj = edits.optJSONObject(key) ?: continue
            out[key] = Edit(
                title = obj.optString("title"),
                artist = obj.optString("artist"),
                album = obj.optString("album"),
            )
        }
        return out
    }

    @Synchronized
    fun replaceAll(entries: Map<String, Edit>): Boolean {
        val previous = cache
        val next = JSONObject()
        for ((key, edit) in entries) {
            if (key.isBlank() || key.length > 300) continue
            val entry = JSONObject()
            clean(edit.title).let { if (it.isNotEmpty()) entry.put("title", it) }
            clean(edit.artist).let { if (it.isNotEmpty()) entry.put("artist", it) }
            clean(edit.album).let { if (it.isNotEmpty()) entry.put("album", it) }
            if (entry.length() > 0) next.put(key, entry)
        }
        cache = next
        if (write(next)) return true
        cache = previous
        return false
    }

    private fun clean(s: String?): String = (s ?: "").replace(controlChars, " ").trim().take(MAX_LEN)

    @Synchronized
    fun set(f: File, title: String?, artist: String?, album: String?): Boolean {
        val edits = load()
        val key = keyFor(f)
        val entry = JSONObject()
        clean(title).let { if (it.isNotEmpty()) entry.put("title", it) }
        clean(artist).let { if (it.isNotEmpty()) entry.put("artist", it) }
        clean(album).let { if (it.isNotEmpty()) entry.put("album", it) }
        val previous = edits.optJSONObject(key)
        if (entry.length() == 0) edits.remove(key) else edits.put(key, entry)
        if (write(edits)) return true
        if (previous == null) edits.remove(key) else edits.put(key, previous)
        return false
    }

    @Synchronized
    fun removeKey(key: String): Boolean {
        val edits = load()
        if (!edits.has(key)) return true
        val previous = edits.opt(key)
        edits.remove(key)
        if (write(edits)) return true
        edits.put(key, previous)
        return false
    }

    @Synchronized
    fun clear(f: File): Boolean = set(f, null, null, null)

    private fun write(edits: JSONObject): Boolean {
        return try {
            file.parentFile?.mkdirs()
            if (file.isFile && parse(file) != null) {
                file.copyTo(File(file.path + ".bak"), overwrite = true)
            }
            val text = JSONObject().put("v", 1).put("edits", edits).toString(2)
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
}
