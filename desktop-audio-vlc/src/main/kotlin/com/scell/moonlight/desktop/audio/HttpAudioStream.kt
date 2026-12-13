package com.scell.moonlight.desktop.audio

import org.bytedeco.ffmpeg.avformat.AVIOContext
import org.bytedeco.ffmpeg.avformat.Read_packet_Pointer_BytePointer_int
import org.bytedeco.ffmpeg.avformat.Seek_Pointer_long_int
import org.bytedeco.ffmpeg.global.avformat.AVSEEK_FORCE
import org.bytedeco.ffmpeg.global.avformat.AVSEEK_SIZE
import org.bytedeco.ffmpeg.global.avformat.avio_alloc_context
import org.bytedeco.ffmpeg.global.avformat.avio_context_free
import org.bytedeco.ffmpeg.global.avutil.AVERROR_EOF
import org.bytedeco.ffmpeg.global.avutil.av_free
import org.bytedeco.ffmpeg.global.avutil.av_malloc
import org.bytedeco.javacpp.BytePointer
import org.bytedeco.javacpp.Pointer
import java.io.Closeable
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI

/**
 * Custom FFmpeg AVIOContext backed by Java HttpURLConnection so HTTPS streams
 * (such as YouTube Music audio URLs) use the JVM's TLS truststore and support
 * HTTP Range seeking regardless of native FFmpeg TLS build flags.
 */
internal class HttpAudioStream(
    private val initialUrl: String,
) : Closeable {

    companion object {
        private const val IO_BUFFER_SIZE = 32 * 1024
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 15_000
        private const val MAX_REDIRECTS = 6
        private const val SEEK_SET = 0
        private const val SEEK_CUR = 1
        private const val SEEK_END = 2
    }

    private var resolvedUrl: String = initialUrl
    private var conn: HttpURLConnection? = null
    private var input: InputStream? = null
    private var position: Long = 0L
    private var contentLength: Long = -1L
    private var acceptsRanges: Boolean = false
    @Volatile
    private var closed = false

    private val scratch = ByteArray(IO_BUFFER_SIZE)

    private val readCallback = object : Read_packet_Pointer_BytePointer_int() {
        override fun call(opaque: Pointer?, buf: BytePointer?, bufSize: Int): Int {
            if (closed || buf == null || bufSize <= 0) return AVERROR_EOF()
            return try {
                ensureConnected(position)
                val stream = input ?: return AVERROR_EOF()
                val toRead = minOf(bufSize, scratch.size)
                val n = stream.read(scratch, 0, toRead)
                if (n < 0) return AVERROR_EOF()
                buf.put(scratch, 0, n)
                position += n
                n
            } catch (_: Throwable) {
                AVERROR_EOF()
            }
        }
    }

    private val seekCallback = object : Seek_Pointer_long_int() {
        override fun call(opaque: Pointer?, offset: Long, whence: Int): Long {
            if (closed) return -1L
            val cleanWhence = whence and AVSEEK_FORCE.inv()
            if (cleanWhence == AVSEEK_SIZE) {
                return try {
                    ensureConnected(position)
                    contentLength
                } catch (_: Throwable) {
                    -1L
                }
            }
            val target = when (cleanWhence) {
                SEEK_SET -> offset
                SEEK_CUR -> position + offset
                SEEK_END -> if (contentLength > 0L) contentLength + offset else return -1L
                else -> return -1L
            }
            if (target < 0L) return -1L
            if (target == position && input != null) return position

            return try {
                // Short forward skip without reconnecting when close by
                val delta = target - position
                val stream = input
                if (stream != null && delta in 1L..32_768L) {
                    var left = delta
                    while (left > 0L && !closed) {
                        val skipped = stream.skip(left)
                        if (skipped > 0L) {
                            left -= skipped
                            position += skipped
                        } else {
                            val b = stream.read()
                            if (b < 0) break
                            left -= 1L
                            position += 1L
                        }
                    }
                    if (left == 0L) return position
                }

                if (conn != null && !acceptsRanges && target > 0L) {
                    return -1L
                }
                closeConnection()
                ensureConnected(target)
                position
            } catch (_: Throwable) {
                -1L
            }
        }
    }

    val avioContext: AVIOContext

    init {
        val buf = BytePointer(av_malloc(IO_BUFFER_SIZE.toLong()))
        avioContext = avio_alloc_context(
            buf,
            IO_BUFFER_SIZE,
            0,
            null,
            readCallback,
            null,
            seekCallback,
        ) ?: run {
            av_free(buf)
            throw IllegalStateException("Failed to allocate FFmpeg AVIOContext")
        }
    }

    private fun ensureConnected(startOffset: Long) {
        if (input != null && startOffset == position) return
        closeConnection()

        var currentUrl = resolvedUrl
        var redirects = 0
        while (redirects < MAX_REDIRECTS) {
            val c = (URI.create(currentUrl).toURL().openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                if (startOffset > 0L) {
                    setRequestProperty("Range", "bytes=$startOffset-")
                }
            }
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location")
                c.disconnect()
                if (loc.isNullOrBlank()) throw IllegalStateException("Redirect without Location")
                currentUrl = URI.create(currentUrl).resolve(loc).toString()
                resolvedUrl = currentUrl
                redirects++
                continue
            }

            if (code !in 200..299) {
                c.disconnect()
                throw IllegalStateException("HTTP $code for stream")
            }

            val acceptHeader = c.getHeaderField("Accept-Ranges")
            if (code == 206 || acceptHeader?.equals("bytes", ignoreCase = true) == true) {
                acceptsRanges = true
            }
            val len = c.contentLengthLong
            if (startOffset == 0L && len > 0L) {
                contentLength = len
            } else if (code == 206) {
                val rangeHeader = c.getHeaderField("Content-Range")
                val total = rangeHeader?.substringAfterLast('/')?.toLongOrNull()
                if (total != null && total > 0L) contentLength = total
            }

            if (startOffset > 0L && code == 200) {
                // Server ignored Range header; skip forward manually
                val stream = c.inputStream
                var left = startOffset
                while (left > 0L && !closed) {
                    val skipped = stream.skip(left)
                    if (skipped > 0L) {
                        left -= skipped
                    } else {
                        if (stream.read() < 0) break
                        left -= 1L
                    }
                }
                conn = c
                input = stream
                position = startOffset - left
                return
            }

            conn = c
            input = c.inputStream
            position = startOffset
            return
        }
        throw IllegalStateException("Too many redirects")
    }

    private fun closeConnection() {
        try {
            input?.close()
        } catch (_: Throwable) {
        }
        input = null
        try {
            conn?.disconnect()
        } catch (_: Throwable) {
        }
        conn = null
    }

    fun abort() {
        closed = true
        closeConnection()
    }

    override fun close() {
        closed = true
        closeConnection()
        try {
            val buf = avioContext.buffer()
            if (buf != null && !buf.isNull) {
                av_free(buf)
            }
        } catch (_: Throwable) {
        }
        try {
            avio_context_free(avioContext)
        } catch (_: Throwable) {
        }
        try {
            readCallback.close()
        } catch (_: Throwable) {
        }
        try {
            seekCallback.close()
        } catch (_: Throwable) {
        }
    }
}
