package com.scell.moonlight.library

import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.Locale

/**
 * Non-destructive metadata overlay stored in <root>/song-edits.json (ported from SongEdits.kt).
 *
 * Entries remain keyed by `lowercase(filename)|size` when unambiguous (for compatibility with
 * Moonlight Android), while also recording canonical library `ref` and file `sha256` so edits
 * survive both renaming/moving a file and replacing/trimming a file in place.
 */
class SongEdits(private val file: File) {

    data class Edit(
        val title: String = "",
        val artist: String = "",
        val album: String = "",
    )

    data class FileIdentity(
        val file: File,
        val ref: String = "",
        val sha256: String = "",
    )

    companion object {
        const val MAX_LEN = 200
        private const val REF_KEY_PREFIX = "ref:"
        private val controlChars = Regex("[\\u0000-\\u001f]")

        fun keyFor(f: File): String = f.name.lowercase(Locale.ROOT) + "|" + f.length()

        fun sha256Of(f: File): String {
            if (!f.isFile) return ""
            return try {
                val digest = MessageDigest.getInstance("SHA-256")
                val buf = ByteArray(64 * 1024)
                FileInputStream(f).use { input ->
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        digest.update(buf, 0, read)
                    }
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            } catch (_: Exception) {
                ""
            }
        }

        internal fun normalizeRef(ref: String): String =
            ref.trim().replace('\\', '/').trimStart('/').lowercase(Locale.ROOT)

        internal fun refStem(normRef: String): String {
            if (normRef.isEmpty()) return ""
            val slash = normRef.lastIndexOf('/')
            val dot = normRef.lastIndexOf('.')
            return if (dot > slash + 1) normRef.substring(0, dot) else normRef
        }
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

    private fun libraryRoot(): File? = file.parentFile?.let {
        try {
            it.canonicalFile
        } catch (_: Exception) {
            it.absoluteFile
        }
    }

    fun refFor(f: File): String {
        val target = try {
            f.canonicalFile
        } catch (_: Exception) {
            f.absoluteFile
        }
        val root = libraryRoot()
        if (root != null) {
            val prefix = root.path.trimEnd(File.separatorChar) + File.separatorChar
            if (target.path.startsWith(prefix, ignoreCase = true)) {
                return normalizeRef(target.path.substring(prefix.length))
            }
        }
        return normalizeRef(target.path)
    }

    private fun fileExistsForRef(normRef: String): Boolean {
        if (normRef.isEmpty()) return false
        val root = libraryRoot()
        if (root != null) {
            val rel = normRef.replace('/', File.separatorChar)
            val candidate = File(root, rel)
            if (candidate.isFile) return true
            // Try case-preserving match under Songs/Audio if canonical ref had mixed case on case-sensitive FS
            val direct = File(normRef)
            if (direct.isAbsolute && direct.isFile) return true
            return false
        }
        return File(normRef).isFile
    }

    private fun toEdit(obj: JSONObject): Edit = Edit(
        title = obj.optString("title"),
        artist = obj.optString("artist"),
        album = obj.optString("album"),
    )

    private fun hasAnyHash(edits: JSONObject): Boolean {
        for (k in edits.keySet()) {
            val obj = edits.optJSONObject(k) ?: continue
            if (obj.optString("sha256").isNotEmpty()) return true
        }
        return false
    }

    @Synchronized
    fun hasAnyEntries(): Boolean = load().length() > 0

    private fun pickKey(edits: JSONObject, f: File, normRef: String, sha256: String, ignoreKey: String? = null): String {
        val legacy = keyFor(f)
        val existing = edits.optJSONObject(legacy)
        if (existing == null || legacy == ignoreKey) return legacy
        val exRef = normalizeRef(existing.optString("ref"))
        val exSha = existing.optString("sha256")
        val sameIdentity = (exRef.isNotEmpty() && exRef == normRef) ||
            (exRef.isEmpty() && sha256.isNotEmpty() && exSha == sha256)
        return if (sameIdentity) legacy else REF_KEY_PREFIX + normRef
    }

    private fun putIdentity(obj: JSONObject, normRef: String, sha256: String) {
        if (normRef.isNotEmpty()) obj.put("ref", normRef)
        if (sha256.isNotEmpty()) obj.put("sha256", sha256)
    }

    private fun migrateEntry(
        edits: JSONObject,
        oldKey: String,
        f: File,
        normRef: String,
        sha256: String,
    ) {
        val existing = edits.optJSONObject(oldKey) ?: return
        val copy = JSONObject(existing.toString())
        putIdentity(copy, normRef, sha256)
        val newKey = pickKey(edits, f, normRef, sha256, ignoreKey = oldKey)
        if (oldKey != newKey) edits.remove(oldKey)
        edits.put(newKey, copy)
    }

    private fun matchesRefOrLegacy(obj: JSONObject, normRef: String, key: String, refKey: String, legacyKey: String): Boolean {
        val entryRef = normalizeRef(obj.optString("ref"))
        if (key == refKey) return true
        if (entryRef.isNotEmpty()) return entryRef == normRef
        return key == legacyKey
    }

    private fun findByRef(edits: JSONObject, normRef: String, legacyKey: String): String? {
        val refKey = REF_KEY_PREFIX + normRef
        if (edits.optJSONObject(refKey) != null) return refKey
        for (k in edits.keySet()) {
            val obj = edits.optJSONObject(k) ?: continue
            val entryRef = normalizeRef(obj.optString("ref"))
            if (entryRef.isNotEmpty() && entryRef == normRef) return k
        }
        val leg = edits.optJSONObject(legacyKey)
        if (leg != null && normalizeRef(leg.optString("ref")).isEmpty()) return legacyKey
        return null
    }

    @Synchronized
    fun get(f: File): Edit? {
        val edits = load()
        if (edits.length() == 0) return null
        val normRef = refFor(f)
        val legacyKey = keyFor(f)

        // 1. Match by canonical ref (handles unchanged files + in-place replacements/trims) or unowned legacy key.
        val refMatchKey = findByRef(edits, normRef, legacyKey)
        if (refMatchKey != null) {
            val obj = edits.optJSONObject(refMatchKey) ?: return null
            val entryRef = normalizeRef(obj.optString("ref"))
            val entrySha = obj.optString("sha256")
            if (f.isFile && entryRef.isNotEmpty()) {
                val actualSha = if (refMatchKey != legacyKey || entrySha.isEmpty()) sha256Of(f) else ""
                if (refMatchKey != legacyKey || (actualSha.isNotEmpty() && actualSha != entrySha)) {
                    migrateEntry(edits, refMatchKey, f, normRef, actualSha.ifEmpty { entrySha })
                    write(edits)
                }
            }
            return toEdit(obj)
        }

        if (!f.isFile) return null

        // 2. Match by content SHA-256 (handles file renames and folder moves).
        val sha = if (hasAnyHash(edits)) sha256Of(f) else ""
        if (sha.isNotEmpty()) {
            var fallbackKey: String? = null
            for (k in edits.keySet()) {
                val obj = edits.optJSONObject(k) ?: continue
                if (obj.optString("sha256") != sha) continue
                val oldRef = normalizeRef(obj.optString("ref"))
                if (oldRef.isEmpty() || !fileExistsForRef(oldRef)) {
                    val edit = toEdit(obj)
                    migrateEntry(edits, k, f, normRef, sha)
                    write(edits)
                    return edit
                }
                if (fallbackKey == null) fallbackKey = k
            }
            if (fallbackKey != null) {
                return edits.optJSONObject(fallbackKey)?.let(::toEdit)
            }
        }

        // 3. Match by ref stem when replacing with a different audio format (e.g. .mp3 -> .flac) and old file is gone.
        val stem = refStem(normRef)
        if (stem.isNotEmpty()) {
            val stemMatches = ArrayList<String>()
            for (k in edits.keySet()) {
                val obj = edits.optJSONObject(k) ?: continue
                val oldRef = normalizeRef(obj.optString("ref"))
                if (oldRef.isNotEmpty() && refStem(oldRef) == stem && !fileExistsForRef(oldRef)) {
                    stemMatches.add(k)
                }
            }
            if (stemMatches.size == 1) {
                val k = stemMatches[0]
                val obj = edits.optJSONObject(k) ?: return null
                val edit = toEdit(obj)
                migrateEntry(edits, k, f, normRef, sha.ifEmpty { sha256Of(f) })
                write(edits)
                return edit
            }
        }

        // 4. Unambiguous legacy fallback for pre-upgrade entries without ref/sha256 whose old size disappeared.
        val targetName = f.name.lowercase(Locale.ROOT)
        val legacyMatches = ArrayList<String>()
        for (k in edits.keySet()) {
            if (k.startsWith(REF_KEY_PREFIX) || !k.contains('|')) continue
            val obj = edits.optJSONObject(k) ?: continue
            if (normalizeRef(obj.optString("ref")).isNotEmpty() || obj.optString("sha256").isNotEmpty()) continue
            if (k.substringBefore('|') == targetName) legacyMatches.add(k)
        }
        if (legacyMatches.size == 1) {
            val k = legacyMatches[0]
            val obj = edits.optJSONObject(k) ?: return null
            val edit = toEdit(obj)
            migrateEntry(edits, k, f, normRef, sha.ifEmpty { sha256Of(f) })
            write(edits)
            return edit
        }

        return null
    }

    /**
     * Resolves edits across all scanned library files in two passes so simultaneous renames and
     * new files at old paths never steal each other's metadata edits.
     */
    @Synchronized
    fun resolveBatch(items: List<FileIdentity>): Map<File, Edit> {
        val edits = load()
        if (edits.length() == 0 || items.isEmpty()) return emptyMap()

        val normRefs = items.map { normalizeRef(it.ref.ifEmpty { refFor(it.file) }) }
        val legacyKeys = items.map { keyFor(it.file) }
        val shas = items.map { it.sha256 }
        val presentRefs = normRefs.toHashSet()
        val presentLegacyKeys = legacyKeys.toHashSet()

        val result = HashMap<File, Edit>(items.size)
        val matchedItem = BooleanArray(items.size)
        val claimedKeys = HashSet<String>()
        var dirty = false

        // Pass 1A: Exact ref + sha256 match (unchanged files).
        for (i in items.indices) {
            val sha = shas[i]
            if (sha.isEmpty()) continue
            val ref = normRefs[i]
            for (k in edits.keySet()) {
                if (k in claimedKeys) continue
                val obj = edits.optJSONObject(k) ?: continue
                if (normalizeRef(obj.optString("ref")) == ref && obj.optString("sha256") == sha) {
                    result[items[i].file] = toEdit(obj)
                    matchedItem[i] = true
                    claimedKeys.add(k)
                    break
                }
            }
        }

        // Pass 1B: Content sha256 match (handles renames, moves, and copies).
        for (i in items.indices) {
            if (matchedItem[i]) continue
            val sha = shas[i]
            if (sha.isEmpty()) continue
            val ref = normRefs[i]

            var movableKey: String? = null
            var copySourceKey: String? = null
            for (k in edits.keySet()) {
                val obj = edits.optJSONObject(k) ?: continue
                if (obj.optString("sha256") != sha) continue
                if (k !in claimedKeys) {
                    movableKey = k
                    break
                } else if (copySourceKey == null) {
                    copySourceKey = k
                }
            }
            if (movableKey != null) {
                val obj = edits.optJSONObject(movableKey)!!
                result[items[i].file] = toEdit(obj)
                matchedItem[i] = true
                claimedKeys.add(movableKey)
                val preferred = pickKey(edits, items[i].file, ref, sha, ignoreKey = movableKey)
                if (movableKey != preferred || normalizeRef(obj.optString("ref")) != ref) {
                    migrateEntry(edits, movableKey, items[i].file, ref, sha)
                    claimedKeys.add(preferred)
                    dirty = true
                }
            } else if (copySourceKey != null) {
                val obj = edits.optJSONObject(copySourceKey)!!
                result[items[i].file] = toEdit(obj)
                matchedItem[i] = true
            }
        }

        // Pass 2: Canonical ref match (handles in-place replacements, Mp3Trim, and tag rewrites).
        for (i in items.indices) {
            if (matchedItem[i]) continue
            val ref = normRefs[i]
            val refKey = REF_KEY_PREFIX + ref
            var foundKey: String? = if (refKey !in claimedKeys && edits.optJSONObject(refKey) != null) refKey else null
            if (foundKey == null) {
                for (k in edits.keySet()) {
                    if (k in claimedKeys) continue
                    val obj = edits.optJSONObject(k) ?: continue
                    if (normalizeRef(obj.optString("ref")) == ref) {
                        foundKey = k
                        break
                    }
                }
            }
            if (foundKey != null) {
                val obj = edits.optJSONObject(foundKey)!!
                val sha = shas[i].ifEmpty { obj.optString("sha256") }
                result[items[i].file] = toEdit(obj)
                matchedItem[i] = true
                claimedKeys.add(foundKey)
                val preferred = pickKey(edits, items[i].file, ref, sha, ignoreKey = foundKey)
                if (foundKey != preferred || obj.optString("sha256") != sha || normalizeRef(obj.optString("ref")) != ref) {
                    migrateEntry(edits, foundKey, items[i].file, ref, sha)
                    claimedKeys.add(preferred)
                    dirty = true
                }
            }
        }

        // Pass 3: Ref stem match for format replacements (e.g. Song.mp3 -> Song.flac) when old file is gone.
        for (i in items.indices) {
            if (matchedItem[i]) continue
            val ref = normRefs[i]
            val stem = refStem(ref)
            if (stem.isEmpty()) continue
            val matches = ArrayList<String>()
            for (k in edits.keySet()) {
                if (k in claimedKeys) continue
                val obj = edits.optJSONObject(k) ?: continue
                val oldRef = normalizeRef(obj.optString("ref"))
                if (oldRef.isNotEmpty() && refStem(oldRef) == stem && oldRef !in presentRefs && !fileExistsForRef(oldRef)) {
                    matches.add(k)
                }
            }
            if (matches.size == 1) {
                val k = matches[0]
                val obj = edits.optJSONObject(k)!!
                val sha = shas[i].ifEmpty { obj.optString("sha256") }
                result[items[i].file] = toEdit(obj)
                matchedItem[i] = true
                claimedKeys.add(k)
                val preferred = pickKey(edits, items[i].file, ref, sha, ignoreKey = k)
                migrateEntry(edits, k, items[i].file, ref, sha)
                claimedKeys.add(preferred)
                dirty = true
            }
        }

        // Pass 4A: Legacy name|size entries without ref/sha256 -> match and enrich.
        for (i in items.indices) {
            if (matchedItem[i]) continue
            val leg = legacyKeys[i]
            if (leg in claimedKeys) continue
            val obj = edits.optJSONObject(leg) ?: continue
            if (normalizeRef(obj.optString("ref")).isNotEmpty() || obj.optString("sha256").isNotEmpty()) continue
            val ref = normRefs[i]
            val sha = shas[i]
            result[items[i].file] = toEdit(obj)
            matchedItem[i] = true
            claimedKeys.add(leg)
            putIdentity(obj, ref, sha)
            dirty = true
        }

        // Pass 4B: Unambiguous legacy filename-only rescue when old file size disappeared before first scan.
        for (i in items.indices) {
            if (matchedItem[i]) continue
            val targetName = items[i].file.name.lowercase(Locale.ROOT)
            val matchingItemsCount = items.indices.count { !matchedItem[it] && items[it].file.name.lowercase(Locale.ROOT) == targetName }
            if (matchingItemsCount != 1) continue
            val matches = ArrayList<String>()
            for (k in edits.keySet()) {
                if (k in claimedKeys || k.startsWith(REF_KEY_PREFIX) || !k.contains('|')) continue
                if (k in presentLegacyKeys) continue
                val obj = edits.optJSONObject(k) ?: continue
                if (normalizeRef(obj.optString("ref")).isNotEmpty() || obj.optString("sha256").isNotEmpty()) continue
                if (k.substringBefore('|') == targetName) matches.add(k)
            }
            if (matches.size == 1) {
                val k = matches[0]
                val obj = edits.optJSONObject(k)!!
                val ref = normRefs[i]
                val sha = shas[i]
                result[items[i].file] = toEdit(obj)
                matchedItem[i] = true
                claimedKeys.add(k)
                val preferred = pickKey(edits, items[i].file, ref, sha, ignoreKey = k)
                migrateEntry(edits, k, items[i].file, ref, sha)
                claimedKeys.add(preferred)
                dirty = true
            }
        }

        if (dirty) write(edits)
        return result
    }

    @Synchronized
    fun allKeys(): Set<String> = load().keySet().toSet()

    @Synchronized
    fun allEntries(): Map<String, Edit> {
        val edits = load()
        val out = LinkedHashMap<String, Edit>()
        for (key in edits.keySet()) {
            val obj = edits.optJSONObject(key) ?: continue
            out[key] = toEdit(obj)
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
        val cTitle = clean(title)
        val cArtist = clean(artist)
        val cAlbum = clean(album)
        if (cTitle.isEmpty() && cArtist.isEmpty() && cAlbum.isEmpty()) {
            return clear(f)
        }

        val edits = load()
        val normRef = refFor(f)
        val sha = sha256Of(f)
        val legacyKey = keyFor(f)
        val refKey = REF_KEY_PREFIX + normRef

        val oldKeys = edits.keySet().filter { k ->
            val obj = edits.optJSONObject(k) ?: return@filter false
            matchesRefOrLegacy(obj, normRef, k, refKey, legacyKey) ||
                (sha.isNotEmpty() && obj.optString("sha256") == sha &&
                    normalizeRef(obj.optString("ref")).let { it.isNotEmpty() && !fileExistsForRef(it) })
        }

        val entry = JSONObject()
        if (cTitle.isNotEmpty()) entry.put("title", cTitle)
        if (cArtist.isNotEmpty()) entry.put("artist", cArtist)
        if (cAlbum.isNotEmpty()) entry.put("album", cAlbum)
        putIdentity(entry, normRef, sha)

        val targetKey = pickKey(edits, f, normRef, sha, ignoreKey = oldKeys.firstOrNull())
        val snapshot = oldKeys.associateWith { edits.optJSONObject(it) } + (targetKey to edits.optJSONObject(targetKey))
        for (k in oldKeys) if (k != targetKey) edits.remove(k)
        edits.put(targetKey, entry)

        if (write(edits)) return true
        edits.remove(targetKey)
        for ((k, prev) in snapshot) {
            if (prev != null) edits.put(k, prev)
        }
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
    fun clear(f: File, fallbackLegacyKey: String? = null): Boolean {
        val edits = load()
        val normRef = refFor(f)
        val legacyKey = keyFor(f)
        val refKey = REF_KEY_PREFIX + normRef
        val sha = sha256Of(f)

        val toRemove = ArrayList<String>()
        for (k in edits.keySet()) {
            val obj = edits.optJSONObject(k) ?: continue
            val entryRef = normalizeRef(obj.optString("ref"))
            val matches = matchesRefOrLegacy(obj, normRef, k, refKey, legacyKey) ||
                (fallbackLegacyKey != null && k == fallbackLegacyKey && (entryRef.isEmpty() || entryRef == normRef))
            if (matches) toRemove.add(k)
        }
        if (toRemove.isEmpty() && sha.isNotEmpty()) {
            for (k in edits.keySet()) {
                val obj = edits.optJSONObject(k) ?: continue
                if (obj.optString("sha256") != sha) continue
                val entryRef = normalizeRef(obj.optString("ref"))
                if (entryRef.isEmpty() || !fileExistsForRef(entryRef)) toRemove.add(k)
            }
        }
        if (toRemove.isEmpty()) return true
        val snapshot = toRemove.associateWith { edits.opt(it) }
        for (k in toRemove) edits.remove(k)
        if (write(edits)) return true
        for ((k, prev) in snapshot) edits.put(k, prev)
        return false
    }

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
