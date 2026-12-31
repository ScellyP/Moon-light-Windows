package com.scell.moonlight.desktop.state

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.scell.moonlight.library.LibraryScanner
import com.scell.moonlight.library.PlaylistCovers
import com.scell.moonlight.library.ThumbnailFit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image
import java.io.File

/**
 * In-memory LRU cache for decoded track covers (checking ThumbnailFit cache) and playlist covers.
 */
object CoverImageCache {
    private const val MAX_ENTRIES = 200

    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    fun bumpRevision() {
        _revision.value += 1
    }

    @Volatile
    private var thumbnailFit: ThumbnailFit? = null

    @Volatile
    private var playlistCovers: PlaylistCovers? = null

    fun configure(cacheDir: File, libraryRoot: File) {
        thumbnailFit = ThumbnailFit(cacheDir)
        playlistCovers = PlaylistCovers(File(libraryRoot, "playlist-covers"))
    }

    private val byteCache = object : LinkedHashMap<String, ByteArray?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray?>): Boolean =
            size > MAX_ENTRIES
    }

    private val bitmapCache = object : LinkedHashMap<String, ImageBitmap?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap?>): Boolean =
            size > MAX_ENTRIES
    }

    private val playlistBitmapCache = object : LinkedHashMap<String, ImageBitmap?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap?>): Boolean =
            size > MAX_ENTRIES
    }

    private val remoteByteCache = object : LinkedHashMap<String, ByteArray?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray?>): Boolean =
            size > MAX_ENTRIES
    }

    private val remoteBitmapCache = object : LinkedHashMap<String, ImageBitmap?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap?>): Boolean =
            size > MAX_ENTRIES
    }

    fun loadRemoteBytes(url: String): ByteArray? {
        if (url.isBlank()) return null
        synchronized(remoteByteCache) {
            if (remoteByteCache.containsKey(url)) return remoteByteCache[url]
        }
        val bytes = try {
            val conn = (java.net.URI.create(url).toURL().openConnection() as java.net.HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 8_000
                setRequestProperty("User-Agent", "Mozilla/5.0")
            }
            try {
                if (conn.responseCode in 200..299) conn.inputStream.readBytes() else null
            } finally {
                conn.disconnect()
            }
        } catch (_: Throwable) {
            null
        }
        synchronized(remoteByteCache) {
            remoteByteCache[url] = bytes
        }
        return bytes
    }

    fun loadRemoteBitmap(url: String): ImageBitmap? {
        if (url.isBlank()) return null
        synchronized(remoteBitmapCache) {
            if (remoteBitmapCache.containsKey(url)) return remoteBitmapCache[url]
        }
        val bmp = decodeBitmap(loadRemoteBytes(url))
        synchronized(remoteBitmapCache) {
            remoteBitmapCache[url] = bmp
        }
        return bmp
    }

    fun loadBytes(trackPath: String): ByteArray? {
        synchronized(byteCache) {
            if (byteCache.containsKey(trackPath)) return byteCache[trackPath]
        }
        val file = File(trackPath)
        if (!file.isFile) return null
        val bytes = thumbnailFit?.cached(file) ?: LibraryScanner.readCoverBytes(file)
        synchronized(byteCache) {
            byteCache[trackPath] = bytes
        }
        return bytes
    }

    fun loadBitmap(trackPath: String): ImageBitmap? {
        synchronized(bitmapCache) {
            if (bitmapCache.containsKey(trackPath)) return bitmapCache[trackPath]
        }
        val bytes = loadBytes(trackPath)
        val bmp = decodeBitmap(bytes)
        synchronized(bitmapCache) {
            if (bmp != null || bytes == null) {
                bitmapCache[trackPath] = bmp
            }
        }
        return bmp
    }

    fun loadPlaylistBitmap(key: String): ImageBitmap? {
        synchronized(playlistBitmapCache) {
            playlistBitmapCache[key]?.let { return it }
        }
        val bytes = playlistCovers?.get(key) ?: return null
        val bmp = decodeBitmap(bytes) ?: return null
        synchronized(playlistBitmapCache) {
            playlistBitmapCache[key] = bmp
        }
        return bmp
    }

    fun decodeBitmap(bytes: ByteArray?): ImageBitmap? {
        if (bytes == null || bytes.isEmpty()) return null
        return try {
            Image.makeFromEncoded(bytes).toComposeImageBitmap()
        } catch (_: Throwable) {
            null
        }
    }

    fun invalidateTrack(trackPath: String) {
        synchronized(byteCache) { byteCache.remove(trackPath) }
        synchronized(bitmapCache) { bitmapCache.remove(trackPath) }
        bumpRevision()
    }

    fun invalidatePlaylist(key: String) {
        synchronized(playlistBitmapCache) { playlistBitmapCache.remove(key) }
        bumpRevision()
    }

    fun clearNegativeEntries() {
        synchronized(byteCache) { byteCache.entries.removeIf { it.value == null } }
        synchronized(bitmapCache) { bitmapCache.entries.removeIf { it.value == null } }
        synchronized(remoteByteCache) { remoteByteCache.entries.removeIf { it.value == null } }
        synchronized(remoteBitmapCache) { remoteBitmapCache.entries.removeIf { it.value == null } }
    }

    fun clear() {
        synchronized(byteCache) { byteCache.clear() }
        synchronized(bitmapCache) { bitmapCache.clear() }
        synchronized(playlistBitmapCache) { playlistBitmapCache.clear() }
        bumpRevision()
    }
}

@Composable
fun rememberTrackCover(trackId: String?): ImageBitmap? {
    val rev by CoverImageCache.revision.collectAsState()
    val bmp by produceState<ImageBitmap?>(null, trackId, rev) {
        value = if (trackId == null || trackId.startsWith("yt:")) {
            null
        } else {
            withContext(Dispatchers.IO) { CoverImageCache.loadBitmap(trackId) }
        }
    }
    return bmp
}

@Composable
fun rememberPlaylistCover(playlistKey: String?, fallbackTrackId: String?): ImageBitmap? =
    rememberPlaylistCover(
        playlistKeys = if (playlistKey.isNullOrBlank()) emptyList() else listOf(playlistKey),
        fallbackTrackIds = if (fallbackTrackId.isNullOrBlank()) emptyList() else listOf(fallbackTrackId),
    )

@Composable
fun rememberPlaylistCover(playlistKeys: List<String>, fallbackTrackIds: List<String>): ImageBitmap? {
    val rev by CoverImageCache.revision.collectAsState()
    val candidateKeys = playlistKeys.filter { it.isNotBlank() }.distinct()
    val candidateTracks = fallbackTrackIds.asSequence()
        .filter { it.isNotBlank() && !it.startsWith("yt:") }
        .distinct()
        .take(12)
        .toList()
    val bmp by produceState<ImageBitmap?>(null, candidateKeys, candidateTracks, rev) {
        value = withContext(Dispatchers.IO) {
            for (key in candidateKeys) {
                CoverImageCache.loadPlaylistBitmap(key)?.let { return@withContext it }
            }
            for (trackId in candidateTracks) {
                CoverImageCache.loadBitmap(trackId)?.let { return@withContext it }
            }
            null
        }
    }
    return bmp
}

@Composable
fun rememberRemoteCover(url: String?): ImageBitmap? {
    val bmp by produceState<ImageBitmap?>(null, url) {
        value = if (url.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) { CoverImageCache.loadRemoteBitmap(url) }
        }
    }
    return bmp
}
