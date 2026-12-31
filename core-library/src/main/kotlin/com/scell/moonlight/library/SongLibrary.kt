package com.scell.moonlight.library

import com.scell.moonlight.model.MoonlightInfo
import com.scell.moonlight.model.Playlist
import com.scell.moonlight.model.PlaylistChapters
import com.scell.moonlight.model.PlaylistSong
import com.scell.moonlight.model.PlaylistSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Storage foundation for <root>/Songs, <root>/Audio, and <root>/playlists/<id>.json,
 * compatible with Moonlight Android (SongLibrary.kt).
 */
class SongLibrary(
    private val audioRoot: File,
    private val songsRoot: File,
    private val playlistsDir: File,
) {
    constructor(libraryRoot: File) : this(
        audioRoot = File(libraryRoot, "Audio"),
        songsRoot = File(libraryRoot, "Songs"),
        playlistsDir = File(libraryRoot, "playlists"),
    )

    companion object {
        const val SONGS_PREFIX = "Songs"
        const val AUDIO_PREFIX = "Audio"
        const val UNSORTED_PLAYLIST = "Unsorted"
        const val FORMAT = MoonlightInfo.PLAYLIST_FORMAT
        const val VERSION = MoonlightInfo.PLAYLIST_SCHEMA_VERSION
        const val MAX_MANIFEST_BYTES = 2_000_000L
        const val MAX_SONGS = 20_000

        private val ID_RE = Regex("^[a-z0-9][a-z0-9-]{0,79}$")
        private val CHAPTER_SRC_RE = Regex("[0-9a-f]{40}\\.mp3")

        fun isUnsortedName(name: String): Boolean =
            name.trim().equals(UNSORTED_PLAYLIST, ignoreCase = true)

        fun slug(name: String): String {
            val folded = Normalizer.normalize(name.trim(), Normalizer.Form.NFD)
                .replace(Regex("\\p{M}+"), "")
                .lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9]+"), "-")
                .trim('-')
                .take(60)
                .trim('-')
            return if (folded.isNotEmpty()) folded
            else "p-" + Integer.toHexString(name.trim().lowercase(Locale.ROOT).hashCode())
        }

        fun isSafeRef(ref: String?): Boolean = MoonlightRefs.isSafeRef(ref)

        private fun nowIso(): String =
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.ROOT).format(Date())
    }

    val songsDir: File get() = songsRoot

    fun ensureSongsDir(): Boolean = songsRoot.isDirectory || songsRoot.mkdirs() || songsRoot.isDirectory

    private fun under(root: File, file: File): String? = try {
        val r = root.canonicalFile
        val f = file.canonicalFile
        if (f.path.startsWith(r.path + File.separator)) f.toRelativeString(r).replace(File.separatorChar, '/') else null
    } catch (_: Exception) {
        null
    }

    fun refFor(file: File): String? =
        under(songsRoot, file)?.let { "$SONGS_PREFIX/$it" } ?: under(audioRoot, file)?.let { "$AUDIO_PREFIX/$it" }

    fun fileFor(ref: String): File? {
        if (!isSafeRef(ref)) return null
        val slash = ref.indexOf('/')
        val head = if (slash > 0) ref.substring(0, slash) else ""
        val rest = if (slash > 0) ref.substring(slash + 1) else ref
        val candidates = when (head) {
            SONGS_PREFIX -> listOf(File(songsRoot, rest), File(audioRoot, ref))
            AUDIO_PREFIX -> listOf(File(audioRoot, rest), File(audioRoot, ref))
            else -> listOf(File(audioRoot, ref))
        }
        for (c in candidates) {
            val inside = under(songsRoot, c) != null || under(audioRoot, c) != null
            if (inside && c.isFile) return c.canonicalFile
        }
        val first = candidates.first()
        return if (under(songsRoot, first) != null || under(audioRoot, first) != null) first else null
    }

    private fun fileOf(id: String) = File(playlistsDir, "$id.json")

    private fun deletedSongsFile() = File(playlistsDir, ".deleted-songs.json")

    /** Reads deleted-song tombstones (`ref -> deletedAtMs`) persisted next to the playlist manifests. */
    @Synchronized
    fun readDeletedSongs(): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        for (candidate in listOf(deletedSongsFile(), File(deletedSongsFile().path + ".bak"))) {
            if (!candidate.isFile || candidate.length() !in 1..MAX_MANIFEST_BYTES) continue
            try {
                val obj = JSONObject(candidate.readText(Charsets.UTF_8))
                for (key in obj.keys()) {
                    if (!isSafeRef(key)) continue
                    val ts = obj.optLong(key, 0L)
                    if (ts > 0L) out[key] = ts
                }
                return out
            } catch (_: Exception) {
            }
        }
        return out
    }

    private fun writeDeletedSongs(map: Map<String, Long>): Boolean {
        return try {
            playlistsDir.mkdirs()
            val target = deletedSongsFile()
            if (target.isFile && target.length() > 0L) {
                try {
                    target.copyTo(File(target.path + ".bak"), overwrite = true)
                } catch (_: Exception) {
                }
            }
            val obj = JSONObject()
            for (k in map.keys.sorted()) {
                val ts = map[k] ?: continue
                if (isSafeRef(k) && ts > 0L) obj.put(k, ts)
            }
            val text = obj.toString(2)
            val tmp = File(target.path + ".tmp")
            tmp.writeText(text, Charsets.UTF_8)
            try {
                java.nio.file.Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: Exception) {
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    target.writeText(text, Charsets.UTF_8)
                    tmp.delete()
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    @Synchronized
    fun recordDeletedSong(ref: String, deletedAtMs: Long = System.currentTimeMillis()): Boolean {
        if (!isSafeRef(ref) || deletedAtMs <= 0L) return false
        val current = readDeletedSongs().toMutableMap()
        val prev = current[ref] ?: 0L
        if (deletedAtMs <= prev) return false
        current[ref] = deletedAtMs
        return writeDeletedSongs(current)
    }

    @Synchronized
    fun recordDeletedSongs(entries: Map<String, Long>): Int {
        if (entries.isEmpty()) return 0
        val current = readDeletedSongs().toMutableMap()
        var recorded = 0
        for ((ref, ts) in entries) {
            if (!isSafeRef(ref) || ts <= 0L) continue
            val prev = current[ref] ?: 0L
            if (ts > prev) {
                current[ref] = ts
                recorded++
            }
        }
        if (recorded > 0 && !writeDeletedSongs(current)) return 0
        return recorded
    }

    @Synchronized
    fun clearDeletedSong(ref: String): Boolean {
        if (!isSafeRef(ref)) return false
        val current = readDeletedSongs().toMutableMap()
        if (current.remove(ref) == null) return false
        return writeDeletedSongs(current)
    }

    private fun parse(f: File): JSONObject? = try {
        if (!f.isFile || f.length() > MAX_MANIFEST_BYTES) null
        else JSONObject(f.readText(Charsets.UTF_8)).takeIf {
            it.optString("format") == FORMAT && validId(it.optString("id"))
        }
    } catch (_: Exception) {
        null
    }

    private fun validId(id: String) = ID_RE.matches(id)

    @Synchronized
    fun read(id: String): JSONObject? {
        if (!validId(id)) return null
        val main = fileOf(id)
        return parse(main) ?: parse(File(playlistsDir, "$id.json.bak"))
    }

    @Synchronized
    fun readAll(): List<JSONObject> {
        val names = playlistsDir.list() ?: return emptyList()
        val ids = names.filter { it.endsWith(".json") || it.endsWith(".json.bak") }
            .map { it.removeSuffix(".bak").removeSuffix(".json") }
            .filter { validId(it) }
            .distinct()
            .sorted()
        return ids.mapNotNull { read(it) }
    }

    @Synchronized
    fun readPlaylists(): List<Playlist> = readAll().map { toModel(it) }

    fun toModel(m: JSONObject): Playlist {
        val legacy = m.optJSONObject("legacy")
        val songsArr = m.optJSONArray("songs") ?: JSONArray()
        val songs = buildList {
            for (i in 0 until songsArr.length()) {
                val s = songsArr.optJSONObject(i) ?: continue
                val ref = s.optString("ref")
                if (!isSafeRef(ref)) continue
                val sz = s.optLong("size", 0L).takeIf { it > 0L }
                add(PlaylistSong(ref = ref, title = s.optString("title"), size = sz))
            }
        }
        val exArr = m.optJSONArray("excluded")
        val excluded = buildList {
            if (exArr != null) {
                for (i in 0 until exArr.length()) {
                    val r = exArr.optString(i)
                    if (isSafeRef(r)) add(r)
                }
            }
        }
        val ch = m.optJSONObject("chapters")?.let { c ->
            val offObj = c.optJSONObject("offsets")
            val offsets = LinkedHashMap<String, Pair<Long, Long>>()
            if (offObj != null) {
                for (k in offObj.keys()) {
                    val arr = offObj.optJSONArray(k)
                    if (arr != null && arr.length() == 2) {
                        offsets[k] = arr.optLong(0) to arr.optLong(1)
                    }
                }
            }
            PlaylistChapters(
                url = c.optString("url"),
                sig = c.optString("sig"),
                sharedCover = c.optBoolean("sharedCover", true),
                source = c.optString("source").ifBlank { null },
                offsets = offsets,
            )
        }
        val art = m.optString("artwork").takeIf { it.isNotBlank() && !m.isNull("artwork") }
        return Playlist(
            id = m.optString("id"),
            name = m.optString("name"),
            description = m.optString("description"),
            artwork = art,
            privacy = m.optString("privacy", "private"),
            source = PlaylistSource.fromWire(m.optString("source")),
            legacyFolder = legacy?.optString("folder")?.ifBlank { null },
            legacyCuratedId = legacy?.optString("curatedId")?.ifBlank { null },
            createdAt = m.optString("createdAt"),
            updatedAt = m.optString("updatedAt"),
            songs = songs,
            excluded = excluded,
            chapters = ch,
        )
    }

    @Synchronized
    fun membership(): Map<String, List<String>> {
        val map = LinkedHashMap<String, MutableList<String>>()
        for (m in readAll()) {
            if (m.optString("source") == "curated") continue
            val name = m.optString("name")
            if (name.isBlank()) continue
            val songs = m.optJSONArray("songs") ?: continue
            for (i in 0 until songs.length()) {
                val ref = songs.optJSONObject(i)?.optString("ref") ?: continue
                val list = map.getOrPut(ref) { mutableListOf() }
                if (!list.contains(name)) list.add(name)
            }
        }
        return map
    }

    fun sanitize(raw: JSONObject, preserveUpdatedAt: Boolean = false): JSONObject? {
        val id = raw.optString("id")
        val name = raw.optString("name").trim().take(60)
        if (!validId(id) || name.isEmpty()) return null
        val source = raw.optString("source").let { if (it == "folder" || it == "curated") it else "user" }
        val now = nowIso()
        val incomingUpdatedAt = raw.optString("updatedAt").takeIf { preserveUpdatedAt && it.isNotBlank() }
        val clean = JSONObject()
        clean.put("format", FORMAT)
        clean.put("version", VERSION)
        clean.put("id", id)
        clean.put("name", name)
        clean.put("description", raw.optString("description").take(500))
        val art = if (raw.isNull("artwork")) "" else raw.optString("artwork")
        clean.put("artwork", if (isSafeRef(art)) art else JSONObject.NULL)
        clean.put("privacy", if (raw.optString("privacy") == "public") "public" else "private")
        clean.put("source", source)
        val legacy = raw.optJSONObject("legacy")
        clean.put(
            "legacy",
            if (legacy == null) {
                JSONObject.NULL
            } else {
                JSONObject().apply {
                    if (legacy.has("folder")) put("folder", legacy.optString("folder").take(200))
                    if (legacy.has("curatedId")) put("curatedId", legacy.optString("curatedId").take(40))
                }
            },
        )
        clean.put("createdAt", raw.optString("createdAt").ifBlank { now })
        clean.put("updatedAt", incomingUpdatedAt ?: now)

        val songs = JSONArray()
        val seen = HashSet<String>()
        val src = raw.optJSONArray("songs") ?: JSONArray()
        for (i in 0 until minOf(src.length(), MAX_SONGS)) {
            val s = src.optJSONObject(i) ?: continue
            val ref = s.optString("ref")
            if (!isSafeRef(ref) || !seen.add(ref)) continue
            val entry = JSONObject().put("ref", ref).put("title", s.optString("title").take(200))
            val size = s.optLong("size", 0L)
            if (size > 0L) entry.put("size", size)
            songs.put(entry)
        }
        clean.put("songs", songs)

        val excluded = JSONArray()
        val exSeen = HashSet<String>()
        val exSrc = raw.optJSONArray("excluded") ?: JSONArray()
        for (i in 0 until minOf(exSrc.length(), MAX_SONGS)) {
            val r = exSrc.optString(i)
            if (isSafeRef(r) && exSeen.add(r)) excluded.put(r)
        }
        if (excluded.length() > 0) clean.put("excluded", excluded)

        raw.optJSONObject("chapters")?.let { ch ->
            val meta = JSONObject()
                .put("url", ch.optString("url").take(500))
                .put("sig", ch.optString("sig").take(64))
                .put("sharedCover", ch.optBoolean("sharedCover", true))
            ch.optString("source").takeIf { CHAPTER_SRC_RE.matches(it) }?.let { meta.put("source", it) }
            val off = ch.optJSONObject("offsets")
            val offsets = JSONObject()
            if (off != null) {
                for (k in off.keys()) {
                    val a = off.optJSONArray(k)
                    if (isSafeRef(k) && a != null && a.length() == 2 && offsets.length() < MAX_SONGS) {
                        offsets.put(k, JSONArray().put(a.optLong(0)).put(a.optLong(1)))
                    }
                }
            }
            meta.put("offsets", offsets)
            clean.put("chapters", meta)
        }
        return clean
    }

    @Synchronized
    fun setChapters(
        name: String,
        url: String,
        sig: String,
        offsets: Map<String, LongArray>,
        sharedCover: Boolean = true,
        source: String? = null,
    ): Boolean {
        val m = findByName(name) ?: return false
        val off = JSONObject()
        for ((ref, range) in offsets) off.put(ref, JSONArray().put(range[0]).put(range[1]))
        val meta = JSONObject()
            .put("url", url)
            .put("sig", sig)
            .put("sharedCover", sharedCover)
            .put("offsets", off)
        if (source != null) meta.put("source", source)
        m.put("chapters", meta)
        return save(m, overwrite = true)
    }

    @Synchronized
    fun chapterRangeOf(ref: String): Triple<String, Long, Long>? {
        for (m in readAll()) {
            if (m.optString("source") == "curated") continue
            val a = m.optJSONObject("chapters")?.optJSONObject("offsets")?.optJSONArray(ref) ?: continue
            if (a.length() == 2) return Triple(m.optString("name"), a.optLong(0), a.optLong(1))
        }
        return null
    }

    @Synchronized
    fun setChapterRange(ref: String, startMs: Long, endMs: Long): Boolean {
        var ok = false
        for (m in readAll()) {
            val off = m.optJSONObject("chapters")?.optJSONObject("offsets") ?: continue
            if (!off.has(ref)) continue
            off.put(ref, JSONArray().put(startMs).put(endMs))
            if (save(m, overwrite = true)) ok = true
        }
        return ok
    }

    @Synchronized
    fun setArtwork(name: String, artworkRef: String?): Boolean {
        val m = findByName(name) ?: return false
        if (artworkRef != null && !isSafeRef(artworkRef)) return false
        m.put("artwork", artworkRef ?: JSONObject.NULL)
        return save(m, overwrite = true)
    }

    @Synchronized
    fun save(manifest: JSONObject, overwrite: Boolean, preserveUpdatedAt: Boolean = false): Boolean {
        val clean = sanitize(manifest, preserveUpdatedAt = preserveUpdatedAt) ?: return false
        val id = clean.getString("id")
        return try {
            playlistsDir.mkdirs()
            val target = fileOf(id)
            if (target.exists()) {
                if (!overwrite && parse(target) != null) return true
                if (parse(target) != null) target.copyTo(File(playlistsDir, "$id.json.bak"), overwrite = true)
            }
            val tmp = File(playlistsDir, "$id.json.tmp")
            val text = clean.toString(2)
            tmp.writeText(text, Charsets.UTF_8)
            try {
                java.nio.file.Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: Exception) {
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    target.writeText(text, Charsets.UTF_8)
                    tmp.delete()
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun freeId(prefix: String, name: String): String {
        val base = (prefix + slug(name)).take(70).trim('-')
        var id = base
        var n = 2
        while (fileOf(id).exists() || File(playlistsDir, "$id.json.bak").exists()) id = "$base-${n++}"
        return id
    }

    @Synchronized
    fun findByName(name: String): JSONObject? {
        val key = name.trim().lowercase(Locale.ROOT)
        return readAll().firstOrNull {
            it.optString("source") != "curated" && it.optString("name").trim().lowercase(Locale.ROOT) == key
        }
    }

    @Synchronized
    fun create(name: String, description: String = ""): Boolean {
        val clean = name.trim().take(60)
        if (clean.isEmpty() || findByName(clean) != null) return false
        val m = JSONObject()
            .put("id", freeId("pl-", clean))
            .put("name", clean)
            .put("source", "user")
            .put("description", description.trim().take(500))
            .put("songs", JSONArray())
        return save(m, overwrite = false)
    }

    @Synchronized
    fun deleteByName(name: String): Boolean {
        if (isUnsortedName(name)) return false
        val m = findByName(name) ?: return false
        val source = m.optString("source")
        val songCount = m.optJSONArray("songs")?.length() ?: 0
        if (source != "user" && !(source == "folder" && songCount == 0)) return false
        val id = m.optString("id")
        if (!validId(id)) return false
        return softDeleteId(id)
    }

    @Synchronized
    fun softDeleteById(id: String): Boolean {
        if (!validId(id)) return false
        return softDeleteId(id)
    }

    private fun softDeleteId(id: String): Boolean {
        return try {
            val trash = File(playlistsDir, ".deleted")
            trash.mkdirs()
            val stamp = System.currentTimeMillis()
            var ok = true
            for (suffix in listOf(".json", ".json.bak")) {
                val f = File(playlistsDir, id + suffix)
                if (f.exists() && !f.renameTo(File(trash, "$id-$stamp$suffix"))) ok = false
            }
            ok && !fileOf(id).exists()
        } catch (_: Exception) {
            false
        }
    }

    @Synchronized
    fun rename(oldName: String, newName: String): Boolean {
        if (isUnsortedName(oldName) || isUnsortedName(newName)) return false
        val m = findByName(oldName) ?: return false
        if (m.optString("source") != "user") return false
        val clean = newName.trim().take(60)
        if (clean.isEmpty()) return false
        val other = findByName(clean)
        if (other != null && other.optString("id") != m.optString("id")) return false
        m.put("name", clean)
        return save(m, overwrite = true)
    }

    @Synchronized
    fun setDescription(name: String, text: String): Boolean {
        val m = findByName(name) ?: return false
        m.put("description", text.trim().take(500))
        return save(m, overwrite = true)
    }

    @Synchronized
    fun reorder(name: String, refs: List<String>): Boolean {
        val m = findByName(name) ?: return false
        val songs = m.optJSONArray("songs") ?: return false
        val byRef = LinkedHashMap<String, JSONObject>()
        for (i in 0 until songs.length()) songs.optJSONObject(i)?.let { byRef[it.optString("ref")] = it }
        val out = JSONArray()
        for (r in refs) byRef.remove(r)?.let { out.put(it) }
        for ((_, s) in byRef) out.put(s)
        m.put("songs", out)
        return save(m, overwrite = true)
    }

    @Synchronized
    fun addSong(name: String, ref: String, title: String, size: Long = 0L): Boolean {
        if (!isSafeRef(ref) || name.isBlank()) return false
        val existing = findByName(name)
        val m = existing ?: JSONObject()
            .put("id", freeId("pl-", name))
            .put("name", name.trim().take(60))
            .put("source", "user")
            .put("songs", JSONArray())
        val songs = m.optJSONArray("songs") ?: JSONArray().also { m.put("songs", it) }
        var changed = false
        val ex = m.optJSONArray("excluded")
        if (ex != null) {
            val keep = JSONArray()
            for (i in 0 until ex.length()) {
                if (ex.optString(i) != ref) keep.put(ex.optString(i)) else changed = true
            }
            if (changed) m.put("excluded", keep)
        }
        var present = false
        for (i in 0 until songs.length()) {
            if (songs.optJSONObject(i)?.optString("ref") == ref) present = true
        }
        if (!present) {
            val entry = JSONObject().put("ref", ref).put("title", title.take(200))
            if (size > 0L) entry.put("size", size)
            songs.put(entry)
            changed = true
        }
        if (!changed) {
            clearDeletedSong(ref)
            if (!isUnsortedName(name)) removeSong(UNSORTED_PLAYLIST, ref)
            return true
        }
        val ok = save(m, overwrite = true)
        if (ok) {
            clearDeletedSong(ref)
            if (!isUnsortedName(name)) {
                removeSong(UNSORTED_PLAYLIST, ref)
            }
        }
        return ok
    }

    @Synchronized
    fun removeSong(name: String, ref: String): Boolean {
        val m = findByName(name) ?: return true
        val songs = m.optJSONArray("songs") ?: JSONArray()
        val kept = JSONArray()
        var changed = false
        for (i in 0 until songs.length()) {
            val s = songs.optJSONObject(i)
            if (s != null && s.optString("ref") == ref) changed = true else if (s != null) kept.put(s)
        }
        val folder = m.optJSONObject("legacy")?.optString("folder").orEmpty()
        val inFolder = folder.isNotEmpty() && (ref.startsWith("$AUDIO_PREFIX/$folder/") || ref.startsWith("$SONGS_PREFIX/$folder/"))
        if (inFolder) {
            val ex = m.optJSONArray("excluded") ?: JSONArray().also { m.put("excluded", it) }
            var has = false
            for (i in 0 until ex.length()) if (ex.optString(i) == ref) has = true
            if (!has) {
                ex.put(ref)
                changed = true
            }
        }
        if (!changed) return true
        m.put("songs", kept)
        return save(m, overwrite = true)
    }

    @Synchronized
    fun removeSongEverywhere(
        ref: String,
        recordDeletion: Boolean = true,
        deletedAtMs: Long = System.currentTimeMillis(),
    ): Int {
        var changedFiles = 0
        for (m in readAll()) {
            var changed = false
            val songs = m.optJSONArray("songs")
            val kept = JSONArray()
            if (songs != null) {
                for (i in 0 until songs.length()) {
                    val s = songs.optJSONObject(i)
                    if (s != null && s.optString("ref") == ref) changed = true else if (s != null) kept.put(s)
                }
            }
            val ex = m.optJSONArray("excluded")
            val keptEx = JSONArray()
            if (ex != null) {
                for (i in 0 until ex.length()) {
                    if (ex.optString(i) == ref) changed = true else keptEx.put(ex.optString(i))
                }
            }
            if (!changed) continue
            m.put("songs", kept)
            if (ex != null) m.put("excluded", keptEx)
            if (save(m, overwrite = true)) changedFiles++
        }
        if (recordDeletion && isSafeRef(ref)) {
            recordDeletedSong(ref, deletedAtMs)
        }
        return changedFiles
    }

    @Synchronized
    fun replaceRef(drop: String, keep: String): Int {
        var changedFiles = 0
        for (m in readAll()) {
            var changed = false
            val songs = m.optJSONArray("songs")
            val out = JSONArray()
            val seen = HashSet<String>()
            if (songs != null) {
                for (i in 0 until songs.length()) {
                    val s = songs.optJSONObject(i) ?: continue
                    var ref = s.optString("ref")
                    if (ref == drop) {
                        ref = keep
                        s.put("ref", keep)
                        s.remove("size")
                        changed = true
                    }
                    if (seen.add(ref)) out.put(s) else changed = true
                }
            }
            val ex = m.optJSONArray("excluded")
            if (ex != null) {
                val keptEx = JSONArray()
                for (i in 0 until ex.length()) {
                    if (ex.optString(i) == drop) changed = true else keptEx.put(ex.optString(i))
                }
                if (changed) m.put("excluded", keptEx)
            }
            if (!changed) continue
            m.put("songs", out)
            if (save(m, overwrite = true)) changedFiles++
        }
        return changedFiles
    }

    @Synchronized
    fun exclusions(): Map<String, Set<String>> {
        val out = HashMap<String, Set<String>>()
        for (m in readAll()) {
            val ex = m.optJSONArray("excluded") ?: continue
            val set = HashSet<String>()
            for (i in 0 until ex.length()) set.add(ex.optString(i))
            if (set.isNotEmpty()) out[m.optString("name").trim().lowercase(Locale.ROOT)] = set
        }
        return out
    }

    @Synchronized
    fun migrateFolders(sortedFiles: List<File>): Int {
        val byFolder = LinkedHashMap<String, MutableList<Pair<String, Long>>>()
        for (f in sortedFiles) {
            val inSongs = under(songsRoot, f)
            val inAudio = under(audioRoot, f)
            val prefix: String
            val inside: String
            if (inSongs != null) {
                prefix = SONGS_PREFIX; inside = inSongs
            } else if (inAudio != null) {
                prefix = AUDIO_PREFIX; inside = inAudio
            } else {
                continue
            }
            val slash = inside.indexOf('/')
            if (slash <= 0) continue
            val folder = inside.substring(0, slash)
            if (folder.startsWith(".")) continue
            byFolder.getOrPut(folder) { mutableListOf() }.add("$prefix/$inside" to f.length())
        }
        if (byFolder.isEmpty()) return 0
        val known = readAll()
        var created = 0
        for ((folder, entries) in byFolder) {
            val done = known.any { it.optJSONObject("legacy")?.optString("folder") == folder }
            if (done) continue
            val songs = JSONArray()
            for ((ref, size) in entries) {
                songs.put(JSONObject().put("ref", ref).put("title", File(ref).nameWithoutExtension).put("size", size))
            }
            val m = JSONObject()
                .put("id", freeId("folder-", folder))
                .put("name", folder)
                .put("source", "folder")
                .put("legacy", JSONObject().put("folder", folder))
                .put("songs", songs)
            if (save(m, overwrite = false)) created++
        }
        return created
    }

    @Synchronized
    fun relinkAndBackfill(files: List<File>): Int {
        if (files.isEmpty()) return 0
        val byName = HashMap<String, MutableList<Pair<String, Long>>>()
        val present = HashSet<String>()
        for (f in files) {
            val ref = refFor(f) ?: continue
            present.add(ref)
            byName.getOrPut(f.name.lowercase(Locale.ROOT)) { mutableListOf() }.add(ref to f.length())
        }
        var relinked = 0
        for (m in readAll()) {
            val songs = m.optJSONArray("songs") ?: continue
            val kept = JSONArray()
            val seen = HashSet<String>()
            var changed = false
            for (i in 0 until songs.length()) {
                val s = songs.optJSONObject(i) ?: continue
                var ref = s.optString("ref")
                val size = s.optLong("size", 0L)
                if (ref in present) {
                    if (size == 0L) {
                        val f = fileFor(ref)
                        if (f != null && f.isFile) {
                            s.put("size", f.length())
                            changed = true
                        }
                    }
                } else {
                    val candidates = (byName[ref.substringAfterLast('/').lowercase(Locale.ROOT)] ?: emptyList())
                        .filter { c -> if (size > 0L) c.second == size else c.first.startsWith("$SONGS_PREFIX/") }
                    if (candidates.size == 1) {
                        ref = candidates[0].first
                        s.put("ref", ref)
                        s.put("size", candidates[0].second)
                        changed = true
                        relinked++
                    }
                }
                if (!seen.add(ref)) {
                    changed = true
                    continue
                }
                kept.put(s)
            }
            if (changed) {
                m.put("songs", kept)
                save(m, overwrite = true)
            }
        }
        return relinked
    }

    /**
     * Soft-deletes folder playlists (`source == "folder"`) that contain zero songs
     * and have no remaining audio files in their legacy folder on disk.
     */
    @Synchronized
    fun pruneEmptyFolderPlaylists(sortedFiles: List<File> = emptyList()): Int {
        val foldersWithFiles = HashSet<String>()
        for (f in sortedFiles) {
            val inside = under(songsRoot, f) ?: under(audioRoot, f) ?: continue
            val slash = inside.indexOf('/')
            if (slash <= 0) continue
            val folder = inside.substring(0, slash)
            if (!folder.startsWith(".")) foldersWithFiles.add(folder)
        }
        var pruned = 0
        for (m in readAll()) {
            if (m.optString("source") != "folder") continue
            val songCount = m.optJSONArray("songs")?.length() ?: 0
            if (songCount > 0) continue
            val folder = m.optJSONObject("legacy")?.optString("folder")?.ifBlank { null }
                ?: m.optString("name")
            if (folder in foldersWithFiles) continue
            val id = m.optString("id")
            if (validId(id) && softDeleteId(id)) pruned++
        }
        return pruned
    }

    /**
     * Ensures that [ref] lives in the built-in Unsorted playlist if (and only if) it belongs to
     * zero other non-curated playlists. Called by UI actions such as removing a song from a playlist.
     */
    @Synchronized
    fun ensureUnsortedStateForRef(ref: String, title: String, size: Long = 0L): Boolean {
        if (!isSafeRef(ref)) return false
        val inOtherPlaylist = readAll().any { m ->
            if (m.optString("source") == "curated") return@any false
            if (isUnsortedName(m.optString("name"))) return@any false
            val songs = m.optJSONArray("songs") ?: return@any false
            (0 until songs.length()).any { i -> songs.optJSONObject(i)?.optString("ref") == ref }
        }
        return if (inOtherPlaylist) {
            removeSong(UNSORTED_PLAYLIST, ref)
        } else {
            addSong(UNSORTED_PLAYLIST, ref, title.ifBlank { File(ref).nameWithoutExtension }, size)
        }
    }

    /**
     * Reconciles the built-in Unsorted playlist against [sortedFiles]:
     * - Removes any ref from Unsorted if that ref belongs to at least one other playlist.
     * - Adds any library file that belongs to zero other playlists into Unsorted.
     */
    @Synchronized
    fun reconcileUnsorted(sortedFiles: List<File>): Boolean {
        val assignedRefs = HashSet<String>()
        var unsortedManifest: JSONObject? = null
        for (m in readAll()) {
            if (m.optString("source") == "curated") continue
            val name = m.optString("name")
            if (isUnsortedName(name)) {
                if (unsortedManifest == null) unsortedManifest = m
                continue
            }
            val songs = m.optJSONArray("songs") ?: continue
            for (i in 0 until songs.length()) {
                val r = songs.optJSONObject(i)?.optString("ref").orEmpty()
                if (r.isNotEmpty()) assignedRefs.add(r)
            }
        }

        val m = unsortedManifest ?: JSONObject()
            .put("id", freeId("pl-", UNSORTED_PLAYLIST))
            .put("name", UNSORTED_PLAYLIST)
            .put("source", "user")
            .put("songs", JSONArray())

        val oldSongs = m.optJSONArray("songs") ?: JSONArray()
        val kept = JSONArray()
        val inUnsorted = HashSet<String>()
        var changed = false

        for (i in 0 until oldSongs.length()) {
            val s = oldSongs.optJSONObject(i) ?: continue
            val r = s.optString("ref")
            if (r.isEmpty() || r in assignedRefs || !inUnsorted.add(r)) {
                changed = true
            } else {
                kept.put(s)
            }
        }

        for (f in sortedFiles) {
            val ref = refFor(f) ?: continue
            if (ref !in assignedRefs && inUnsorted.add(ref)) {
                val entry = JSONObject()
                    .put("ref", ref)
                    .put("title", f.nameWithoutExtension.take(200))
                val sz = f.length()
                if (sz > 0L) entry.put("size", sz)
                kept.put(entry)
                changed = true
            }
        }

        if (!changed && unsortedManifest != null) return false
        if (unsortedManifest == null && kept.length() == 0) return false
        m.put("songs", kept)
        return save(m, overwrite = unsortedManifest != null)
    }
}
