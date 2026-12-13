package com.scell.moonlight.desktop.state

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.scell.moonlight.library.LibraryScanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image
import java.io.File

/**
 * In-memory LRU cache for decoded album/track cover bitmaps (capped at 200 entries).
 */
object CoverImageCache {
    private const val MAX_ENTRIES = 200

    private val byteCache = object : LinkedHashMap<String, ByteArray?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray?>): Boolean =
            size > MAX_ENTRIES
    }

    private val bitmapCache = object : LinkedHashMap<String, ImageBitmap?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap?>): Boolean =
            size > MAX_ENTRIES
    }

    @Synchronized
    fun loadBytes(trackPath: String): ByteArray? {
        if (byteCache.containsKey(trackPath)) return byteCache[trackPath]
        val file = File(trackPath)
        val bytes = if (file.isFile) LibraryScanner.readCoverBytes(file) else null
        byteCache[trackPath] = bytes
        return bytes
    }

    @Synchronized
    fun loadBitmap(trackPath: String): ImageBitmap? {
        if (bitmapCache.containsKey(trackPath)) return bitmapCache[trackPath]
        val bytes = loadBytes(trackPath)
        val bmp = if (bytes != null) {
            try {
                Image.makeFromEncoded(bytes).toComposeImageBitmap()
            } catch (_: Throwable) {
                null
            }
        } else {
            null
        }
        bitmapCache[trackPath] = bmp
        return bmp
    }

    @Synchronized
    fun clear() {
        byteCache.clear()
        bitmapCache.clear()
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
