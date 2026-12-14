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
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Custom FFmpeg AVIOContext backed by Java HttpURLConnection so HTTPS streams
 * (such as YouTube Music audio URLs) use the JVM's TLS truststore.
 *
 * Why it is built this way (fixes stutter + dead seek bar on YT Music playback):
 *  - A background thread reads ahead into a bounded buffer, so the audio thread never blocks on the
 *    network (previously every network hiccup > 100 ms became an audible pause).
 *  - Data is fetched with bounded Range requests (1 MiB). googlevideo throttles open-ended
 *    "bytes=N-" / un-ranged downloads to roughly playback speed, which caused the 1-second pauses.
 *  - Seeks inside the buffered window are free; seeks elsewhere just restart the fetcher at the new
 *    offset without ever blocking the caller on a connection.
 */
internal class HttpAudioStream(
    private val initialUrl: String,
) : Closeable {

    companion object {
        private const val IO_BUFFER_SIZE = 32 * 1024
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 15_000
        private const val MAX_REDIRECTS = 6
        private const val CHUNK_BYTES = 1L * 1024L * 1024L
        private const val BLOCK_BYTES = 64 * 1024
        private const val MAX_AHEAD_BYTES = 6L * 1024L * 1024L
        private const val CONSUMER_WAIT_MS = 20_000L
        private const val MAX_RETRIES = 3
        private const val SEEK_SET = 0
        private const val SEEK_CUR = 1
        private const val SEEK_END = 2
    }

    private val lock = ReentrantLock()
    private val cond = lock.newCondition()

    // ---- state guarded by [lock] ----
    private val queue = ArrayDeque<ByteArray>()
    private var headOffset = 0
    private var queuedBytes = 0L
    private var readPos = 0L
    private var fetchPos = 0L
    private var generation = 0
    private var fetchError: Throwable? = null
    private var contentLength = -1L
    private var acceptsRanges = true
    private var resolvedUrl: String = initialUrl

    @Volatile
    private var producerConn: HttpURLConnection? = null

    @Volatile
    private var closed = false

    private val scratch = ByteArray(IO_BUFFER_SIZE)

    private val producer = Thread(::produceLoop, "moonlight-http-prefetch").apply { isDaemon = true }

    private val readCallback = object : Read_packet_Pointer_BytePointer_int() {
        override fun call(opaque: Pointer?, buf: BytePointer?, bufSize: Int): Int {
            if (closed || buf == null || bufSize <= 0) return AVERROR_EOF()
            val n = try {
                readIntoScratch(minOf(bufSize, scratch.size))
            } catch (_: Throwable) {
                -1
            }
            if (n <= 0) return AVERROR_EOF()
            buf.put(scratch, 0, n)
            return n
        }
    }

    private val seekCallback = object : Seek_Pointer_long_int() {
        override fun call(opaque: Pointer?, offset: Long, whence: Int): Long {
            if (closed) return -1L
            return try {
                seekInternal(offset, whence)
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
        producer.start()
    }

    // ------------------------------------------------------------------------------------------
    // Consumer side (FFmpeg thread)
    // ------------------------------------------------------------------------------------------

    /** Copies up to [max] bytes into [scratch]; returns -1 on EOF / error / timeout. */
    private fun readIntoScratch(max: Int): Int {
        lock.withLock {
            var waitedNs = TimeUnit.MILLISECONDS.toNanos(CONSUMER_WAIT_MS)
            while (!closed && queue.isEmpty()) {
                if (contentLength in 0..readPos) return -1 // real EOF
                if (fetchError != null) return -1
                if (waitedNs <= 0L) return -1
                waitedNs = cond.awaitNanos(waitedNs)
            }
            if (closed) return -1
            var copied = 0
            while (copied < max && queue.isNotEmpty()) {
                val head = queue.first()
                val avail = head.size - headOffset
                val take = minOf(avail, max - copied)
                System.arraycopy(head, headOffset, scratch, copied, take)
                copied += take
                if (take == avail) {
                    queue.removeFirst()
                    headOffset = 0
                } else {
                    headOffset += take
                }
            }
            queuedBytes -= copied
            readPos += copied
            cond.signalAll() // wake producer if it was waiting for buffer room
            return copied
        }
    }

    private fun seekInternal(offset: Long, whence: Int): Long {
        val clean = whence and AVSEEK_FORCE.inv()
        lock.withLock {
            if (clean == AVSEEK_SIZE) {
                awaitLengthLocked()
                return contentLength
            }
            val target = when (clean) {
                SEEK_SET -> offset
                SEEK_CUR -> readPos + offset
                SEEK_END -> {
                    awaitLengthLocked()
                    if (contentLength > 0L) contentLength + offset else return -1L
                }
                else -> return -1L
            }
            if (target < 0L) return -1L
            if (target == readPos) return readPos

            // Forward seek inside the buffered window: just drop bytes.
            if (target > readPos && target - readPos <= queuedBytes) {
                var toDrop = target - readPos
                while (toDrop > 0L && queue.isNotEmpty()) {
                    val head = queue.first()
                    val avail = (head.size - headOffset).toLong()
                    if (toDrop >= avail) {
                        queue.removeFirst()
                        headOffset = 0
                        toDrop -= avail
                    } else {
                        headOffset += toDrop.toInt()
                        toDrop = 0L
                    }
                }
                queuedBytes -= (target - readPos)
                readPos = target
                cond.signalAll()
                return readPos
            }

            if (!acceptsRanges && target != 0L) return -1L

            // Restart the fetcher at the new offset.
            generation++
            queue.clear()
            headOffset = 0
            queuedBytes = 0L
            readPos = target
            fetchPos = target
            fetchError = null
            cond.signalAll()
            try {
                producerConn?.disconnect() // unblock a pending network read immediately
            } catch (_: Throwable) {
            }
            return readPos
        }
    }

    /** Caller must hold [lock]. Waits briefly for the first response so length is known. */
    private fun awaitLengthLocked() {
        var waitedNs = TimeUnit.SECONDS.toNanos(10)
        while (!closed && contentLength < 0L && fetchError == null && waitedNs > 0L) {
            waitedNs = cond.awaitNanos(waitedNs)
        }
    }

    // ------------------------------------------------------------------------------------------
    // Producer side (background thread)
    // ------------------------------------------------------------------------------------------

    private fun produceLoop() {
        var retries = 0
        while (!closed) {
            val gen: Int
            val start: Long
            lock.withLock {
                while (!closed && (queuedBytes >= MAX_AHEAD_BYTES || fetchError != null ||
                        (contentLength in 0..fetchPos))
                ) {
                    cond.await()
                }
                if (closed) return
                gen = generation
                start = fetchPos
            }
            try {
                fetchChunk(start, gen)
                retries = 0
            } catch (t: Throwable) {
                if (closed) return
                lock.withLock {
                    if (gen != generation) return@withLock // a seek interrupted us; not an error
                    retries++
                    if (retries > MAX_RETRIES) {
                        fetchError = t
                        cond.signalAll()
                    }
                }
                if (retries in 1..MAX_RETRIES) {
                    try {
                        Thread.sleep(300L * retries)
                    } catch (_: InterruptedException) {
                        return
                    }
                }
            }
        }
    }

    private fun fetchChunk(start: Long, gen: Int) {
        val conn = openConnection(start)
        producerConn = conn
        try {
            val code = conn.responseCode
            lock.withLock {
                if (gen != generation) return
                if (code == 206) {
                    acceptsRanges = true
                    conn.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                        ?.takeIf { it > 0L }?.let { contentLength = it }
                } else {
                    // Server ignored Range and is streaming the whole file.
                    acceptsRanges = conn.getHeaderField("Accept-Ranges")?.equals("bytes", true) == true
                    val len = conn.contentLengthLong
                    if (len > 0L) contentLength = if (start == 0L) len else maxOf(contentLength, len)
                }
                cond.signalAll()
            }
            val stream = conn.inputStream
            var skip = if (code == 200) start else 0L
            while (skip > 0L && !closed) {
                val s = stream.skip(skip)
                if (s > 0L) skip -= s else if (stream.read() < 0) return else skip -= 1L
            }
            var pos = start
            val limit = if (code == 206) CHUNK_BYTES else Long.MAX_VALUE
            var got = 0L
            while (!closed && got < limit) {
                // Back-pressure: wait for room in the buffer.
                lock.withLock {
                    while (!closed && gen == generation && queuedBytes >= MAX_AHEAD_BYTES) cond.await()
                    if (closed || gen != generation) return
                }
                val block = ByteArray(BLOCK_BYTES)
                var n = 0
                while (n < block.size) { // fill the block so the queue holds few, large arrays
                    val r = stream.read(block, n, block.size - n)
                    if (r < 0) break
                    n += r
                }
                if (n <= 0) break
                val data = if (n == block.size) block else block.copyOf(n)
                lock.withLock {
                    if (closed || gen != generation) return
                    queue.addLast(data)
                    queuedBytes += n
                    fetchPos = pos + n
                    cond.signalAll()
                }
                pos += n
                got += n
                if (n < block.size) break // short read = end of response
            }
            // Short/empty 200 or 206 response at an unknown length: treat as EOF.
            lock.withLock {
                if (gen == generation && contentLength < 0L && got < limit) {
                    contentLength = pos
                    cond.signalAll()
                }
            }
        } finally {
            if (producerConn === conn) producerConn = null
            try {
                conn.disconnect()
            } catch (_: Throwable) {
            }
        }
    }

    private fun openConnection(start: Long): HttpURLConnection {
        var currentUrl = lock.withLock { resolvedUrl }
        var redirects = 0
        while (redirects < MAX_REDIRECTS) {
            val c = (URI.create(currentUrl).toURL().openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                // Always send a bounded Range, even from 0, to avoid googlevideo throttling.
                setRequestProperty("Range", "bytes=$start-${start + CHUNK_BYTES - 1L}")
            }
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location")
                c.disconnect()
                if (loc.isNullOrBlank()) throw IllegalStateException("Redirect without Location")
                currentUrl = URI.create(currentUrl).resolve(loc).toString()
                lock.withLock { resolvedUrl = currentUrl }
                redirects++
                continue
            }
            if (code == 416) { // start is past the end
                c.disconnect()
                lock.withLock {
                    if (contentLength < 0L) contentLength = start
                    cond.signalAll()
                }
                throw IllegalStateException("Range not satisfiable")
            }
            if (code !in 200..299) {
                c.disconnect()
                throw IllegalStateException("HTTP $code for stream")
            }
            return c
        }
        throw IllegalStateException("Too many redirects")
    }

    // ------------------------------------------------------------------------------------------

    fun abort() {
        closed = true
        lock.withLock { cond.signalAll() }
        try {
            producerConn?.disconnect()
        } catch (_: Throwable) {
        }
    }

    override fun close() {
        abort()
        try {
            producer.join(1500)
        } catch (_: InterruptedException) {
        }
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
