package com.scell.moonlight.desktop.state

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.scell.moonlight.library.LibraryScanner
import com.scell.moonlight.library.PlaylistCovers
import com.scell.moonlight.library.ThumbnailFit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image
import java.io.File

/**
 * In-memory LRU cache for decoded track covers (checking ThumbnailFit cache) and playlist covers.
 */
object CoverImageCache {
    private const val MAX_ENTRIES = 200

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

    @Synchronized
    fun loadBytes(trackPath: String): ByteArray? {
        if (byteCache.containsKey(trackPath)) return byteCache[trackPath]
        val file = File(trackPath)
        val bytes = if (file.isFile) {
            thumbnailFit?.cached(file) ?: LibraryScanner.readCoverBytes(file)
        } else {
            null
        }
        byteCache[trackPath] = bytes
        return bytes
    }

    @Synchronized
    fun loadBitmap(trackPath: String): ImageBitmap? {
        if (bitmapCache.containsKey(trackPath)) return bitmapCache[trackPath]
        val bytes = loadBytes(trackPath)
        val bmp = decodeBitmap(bytes)
        bitmapCache[trackPath] = bmp
        return bmp
    }

    @Synchronized
    fun loadPlaylistBitmap(key: String): ImageBitmap? {
        if (playlistBitmapCache.containsKey(key)) return playlistBitmapCache[key]
        val bytes = playlistCovers?.get(key)
        val bmp = decodeBitmap(bytes)
        playlistBitmapCache[key] = bmp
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

    @Synchronized
    fun invalidateTrack(trackPath: String) {
        byteCache.remove(trackPath)
        bitmapCache.remove(trackPath)
    }

    @Synchronized
    fun invalidatePlaylist(key: String) {
        playlistBitmapCache.remove(key)
    }

    @Synchronized
    fun clear() {
        byteCache.clear()
        bitmapCache.clear()
        playlistBitmapCache.clear()
    }
}

@Composable
fun rememberTrackCover(trackId: String?): ImageBitmap? {
    val bmp by produceState<ImageBitmap?>(null, trackId) {
        value = if (trackId == null || trackId.startsWith("yt:")) {
            null
        } else {
            withContext(Dispatchers.IO) { CoverImageCache.loadBitmap(trackId) }
        }
    }
    return bmp
}

@Composable
fun rememberPlaylistCover(playlistKey: String?, fallbackTrackId: String?): ImageBitmap? {
    val bmp by produceState<ImageBitmap?>(null, playlistKey, fallbackTrackId) {
        value = withContext(Dispatchers.IO) {
            val custom = playlistKey?.let { CoverImageCache.loadPlaylistBitmap(it) }
            custom ?: fallbackTrackId?.takeUnless { it.startsWith("yt:") }?.let { CoverImageCache.loadBitmap(it) }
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
