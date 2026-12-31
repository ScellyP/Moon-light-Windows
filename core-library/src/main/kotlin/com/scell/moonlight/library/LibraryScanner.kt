package com.scell.moonlight.library

import com.scell.moonlight.model.Id3Tag
import com.scell.moonlight.model.Track
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.nio.file.FileSystems
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardWatchEventKinds
import java.nio.file.WatchKey
import java.nio.file.WatchService
import java.nio.file.attribute.BasicFileAttributes
import java.text.Normalizer
import java.util.Locale
import java.util.Timer
import java.util.TimerTask
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.concurrent.thread

/**
 * Desktop library scanner matching Moonlight Android (LibraryScanner.kt) and Windows v1 layout:
 * scans <root>/Audio and <root>/Songs, applies SongEdits overlay, caches tags incrementally,
 * migrates folder playlists, and relinks moved tracks.
 */
class LibraryScanner(
    private val libraryRoot: File,
    private val cacheFile: File,
) {
    private val audioRoot = File(libraryRoot, "Audio")
    private val songsRoot = File(libraryRoot, "Songs")
    private val playlistsDir = File(libraryRoot, "playlists")

    companion object {
        init {
            // Silence verbose jaudiotagger JUL logs on desktop.
            Logger.getLogger("org.jaudiotagger").level = Level.OFF
        }

        private val accentMarks = Regex("\\p{M}+")

        fun distinctArtists(vararg tags: String): List<String> {
            val seen = LinkedHashMap<String, String>()
            for (t in tags) {
                for (part in t.split(';', '\n', '\u0000')) {
                    val name = part.trim()
                    if (name.isEmpty()) continue
                    val key = Normalizer.normalize(name, Normalizer.Form.NFD)
                        .replace(accentMarks, "")
                        .lowercase(Locale.ROOT)
                    if (!seen.containsKey(key)) seen[key] = name
                }
            }
            return seen.values.toList()
        }

        fun readCoverBytes(file: File): ByteArray? {
            MoonlightRefs.sidecarCover(file)?.let { sidecar ->
                val bytes = try {
                    sidecar.readBytes()
                } catch (_: Exception) {
                    null
                }
                if (bytes != null && bytes.isNotEmpty()) return bytes
            }
            Id3Tag.readCover(file)?.takeIf { it.isNotEmpty() }?.let { return it }
            return try {
                AudioFileIO.read(file).tag?.firstArtwork?.binaryData?.takeIf { it.isNotEmpty() }
            } catch (_: Exception) {
                null
            }
        }

        fun readSourceUrl(file: File): String? {
            Id3Tag.readSourceUrl(file)?.let { return it }
            return try {
                val tag = AudioFileIO.read(file).tag ?: return null
                for (key in listOf("SOURCE_URL", "purl")) {
                    val v = tag.getFirst(key)?.trim()
                    if (!v.isNullOrEmpty()) return v
                }
                null
            } catch (_: Exception) {
                null
            }
        }
    }

    fun scan(): List<Track> {
        fun walk(root: File): List<File> = if (!root.isDirectory) {
            emptyList()
        } else {
            root.walkTopDown()
                .filter { it.isFile && MoonlightRefs.AUDIO_EXTENSIONS.contains(it.extension.lowercase(Locale.ROOT)) }
                .filter { f -> f.toRelativeString(root).split(File.separatorChar).none { it.startsWith(".") } }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.toRelativeString(root) })
                .toList()
        }

        val files = (walk(audioRoot) + walk(songsRoot))
            .distinctBy { try { it.canonicalPath } catch (_: Exception) { it.absolutePath } }

        val library = SongLibrary(audioRoot, songsRoot, playlistsDir)
        try {
            library.ensureSongsDir()
            library.migrateFolders(files)
            library.relinkAndBackfill(files)
            library.pruneEmptyFolderPlaylists(files)
            library.reconcileUnsorted(files)
        } catch (_: Exception) {
        }

        val membership = try {
            library.membership()
        } catch (_: Exception) {
            emptyMap()
        }
        val exclusions = try {
            library.exclusions()
        } catch (_: Exception) {
            emptyMap()
        }
        val edits = SongEdits(File(libraryRoot, "song-edits.json"))
        val hasEdits = edits.hasAnyEntries()

        val cache = loadCache(cacheFile)
        val scanned = arrayOfNulls<ScannedFile>(files.size)
        if (files.isNotEmpty()) {
            val pool = Executors.newFixedThreadPool(4)
            files.forEachIndexed { i, f ->
                pool.execute {
                    scanned[i] = try {
                        readScanned(f, library, cache, computeHash = hasEdits)
                    } catch (_: Exception) {
                        null
                    }
                }
            }
            pool.shutdown()
            pool.awaitTermination(15, TimeUnit.MINUTES)
        }
        val items = scanned.filterNotNull()
        val resolvedEdits = if (hasEdits && items.isNotEmpty()) {
            edits.resolveBatch(items.map { SongEdits.FileIdentity(it.file, it.ref, it.sha256) })
        } else {
            emptyMap()
        }
        val results = items.map { buildTrack(it, membership, exclusions, resolvedEdits[it.file]) }
        saveCache(cacheFile, cache, files)
        return results
    }

    private class ScannedFile(
        val file: File,
        val tags: JSONObject,
        val ref: String,
        val sha256: String,
        val inSongs: Boolean,
        val relative: String,
    )

    private fun readScanned(
        f: File,
        library: SongLibrary,
        cache: ConcurrentHashMap<String, JSONObject>,
        computeHash: Boolean,
    ): ScannedFile {
        val size = f.length()
        val modified = f.lastModified()
        val hit = cache[f.absolutePath]
        val tags = if (hit != null && hit.optLong("s", -1L) == size && hit.optLong("m", -1L) == modified) {
            hit
        } else {
            readTags(f).put("s", size).put("m", modified).also { cache[f.absolutePath] = it }
        }
        var sha256 = tags.optString("sha256")
        if (computeHash && sha256.isEmpty()) {
            sha256 = SongEdits.sha256Of(f)
            if (sha256.isNotEmpty()) tags.put("sha256", sha256)
        }

        val inSongs = try {
            f.canonicalPath.startsWith(songsRoot.canonicalPath + File.separator)
        } catch (_: Exception) {
            f.absolutePath.startsWith(songsRoot.absolutePath + File.separator)
        }
        val root = if (inSongs) songsRoot else audioRoot
        val relative = f.toRelativeString(root).replace(File.separatorChar, '/')
        val ref = library.refFor(f) ?: ((if (inSongs) "Songs/" else "Audio/") + relative)
        return ScannedFile(f, tags, ref, sha256, inSongs, relative)
    }

    private fun buildTrack(
        item: ScannedFile,
        membership: Map<String, List<String>>,
        exclusions: Map<String, Set<String>>,
        edit: SongEdits.Edit?,
    ): Track {
        val tags = item.tags
        var title = tags.optString("title")
        var artist = tags.optString("artist")
        var album = tags.optString("album")
        if (edit != null) {
            if (edit.title.isNotEmpty()) title = edit.title
            if (edit.artist.isNotEmpty()) artist = edit.artist
            if (edit.album.isNotEmpty()) album = edit.album
        }

        val albumArtist = tags.optString("albumArtist")

        // Fallback album from Audio/<Folder>/... if tag is empty (matching Windows v1 behavior).
        if (album.isEmpty() && !item.inSongs) {
            val slash = item.relative.indexOf('/')
            if (slash > 0) album = item.relative.substring(0, slash)
        }

        val names = LinkedHashSet<String>()
        val slash = item.relative.indexOf('/')
        if (slash > 0) {
            val folder = item.relative.substring(0, slash)
            if (exclusions[folder.lowercase(Locale.ROOT)]?.contains(item.ref) != true) names.add(folder)
        }
        membership[item.ref]?.let { names.addAll(it) }

        return Track(
            id = item.file.absolutePath,
            uri = item.file.toURI().toString(),
            ref = item.ref,
            title = title.ifEmpty { item.file.nameWithoutExtension },
            artist = artist,
            album = album,
            durationSec = tags.optDouble("dur", 0.0),
            playlists = names.toList(),
            albumArtist = albumArtist,
            genre = tags.optString("genre"),
            artists = distinctArtists(artist, albumArtist),
        )
    }

    private fun readTags(f: File): JSONObject {
        val out = JSONObject()
        try {
            val audioFile = AudioFileIO.read(f)
            val tag = audioFile.tag
            val header = audioFile.audioHeader
            if (tag != null) {
                fun field(key: FieldKey): String = try {
                    tag.getFirst(key)?.trim() ?: ""
                } catch (_: Exception) {
                    ""
                }
                out.put("title", field(FieldKey.TITLE))
                out.put("artist", field(FieldKey.ARTIST))
                out.put("album", field(FieldKey.ALBUM))
                out.put("albumArtist", field(FieldKey.ALBUM_ARTIST))
                out.put("genre", field(FieldKey.GENRE))
            }
            val dur = try {
                header.preciseTrackLength.takeIf { it > 0.0 } ?: header.trackLength.toDouble()
            } catch (_: Exception) {
                0.0
            }
            out.put("dur", dur)
        } catch (_: Exception) {
        }
        return out
    }

    private fun loadCache(file: File): ConcurrentHashMap<String, JSONObject> {
        val map = ConcurrentHashMap<String, JSONObject>()
        try {
            if (file.isFile) {
                val root = JSONObject(file.readText(Charsets.UTF_8))
                for (k in root.keys()) root.optJSONObject(k)?.let { map[k] = it }
            }
        } catch (_: Exception) {
        }
        return map
    }

    private fun saveCache(file: File, cache: ConcurrentHashMap<String, JSONObject>, files: List<File>) {
        try {
            file.parentFile?.mkdirs()
            val keep = files.map { it.absolutePath }.toHashSet()
            val root = JSONObject()
            for ((k, v) in cache) if (k in keep) root.put(k, v)
            val tmp = File(file.path + ".tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(root.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Exception) {
        }
    }
}

/**
 * Recursive WatchService watcher for <root>/{Songs,Audio,playlists}, debounced at 1500ms.
 */
class LibraryWatcher(
    private val libraryRoot: File,
    private val debounceMs: Long = 1500L,
    private val onChanged: () -> Unit,
) : Closeable {
    private val watcher: WatchService = FileSystems.getDefault().newWatchService()
    private val keys = HashMap<WatchKey, Path>()
    private val timer = Timer("moonlight-lib-watch", true)
    private var pendingTask: TimerTask? = null
    @Volatile
    private var running = true
    private val worker: Thread

    init {
        listOf("Songs", "Audio", "playlists", "playlist-covers").forEach { sub ->
            val dir = File(libraryRoot, sub)
            if (dir.isDirectory) registerTree(dir.toPath())
        }
        worker = thread(isDaemon = true, name = "moonlight-watch-loop") {
            while (running) {
                val key = try {
                    watcher.take()
                } catch (_: Exception) {
                    break
                }
                val dir = keys[key]
                var relevant = false
                for (event in key.pollEvents()) {
                    val kind = event.kind()
                    if (kind == StandardWatchEventKinds.OVERFLOW) continue
                    relevant = true
                    if (kind == StandardWatchEventKinds.ENTRY_CREATE && dir != null) {
                        @Suppress("UNCHECKED_CAST")
                        val child = dir.resolve((event.context() as? Path) ?: continue)
                        if (Files.isDirectory(child) && !child.fileName.toString().startsWith(".")) {
                            registerTree(child)
                        }
                    }
                }
                if (!key.reset()) keys.remove(key)
                if (relevant) scheduleCallback()
            }
        }
    }

    private fun registerTree(start: Path) {
        try {
            Files.walkFileTree(
                start,
                object : SimpleFileVisitor<Path>() {
                    override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                        val name = dir.fileName?.toString() ?: ""
                        if (name.startsWith(".")) return FileVisitResult.SKIP_SUBTREE
                        val key = dir.register(
                            watcher,
                            StandardWatchEventKinds.ENTRY_CREATE,
                            StandardWatchEventKinds.ENTRY_DELETE,
                            StandardWatchEventKinds.ENTRY_MODIFY,
                        )
                        keys[key] = dir
                        return FileVisitResult.CONTINUE
                    }
                },
            )
        } catch (_: Exception) {
        }
    }

    @Synchronized
    private fun scheduleCallback() {
        pendingTask?.cancel()
        pendingTask = object : TimerTask() {
            override fun run() {
                if (running) onChanged()
            }
        }
        timer.schedule(pendingTask, debounceMs)
    }

    override fun close() {
        running = false
        pendingTask?.cancel()
        timer.cancel()
        try {
            watcher.close()
        } catch (_: Exception) {
        }
    }
}
