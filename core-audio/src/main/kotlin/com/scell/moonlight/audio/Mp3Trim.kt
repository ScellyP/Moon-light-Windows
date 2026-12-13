package com.scell.moonlight.audio

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Lossless frame-accurate MP3 trimmer with Xing VBR header regeneration (ported from Mp3Trim.kt).
 */
object Mp3Trim {
    private val BITRATES_V1_L3 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
    private val BITRATES_V2_L3 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0)
    private val RATES_V1 = intArrayOf(44100, 48000, 32000, 0)

    class Frames(
        val audioStart: Long,
        val offsets: LongArray,
        val lengths: IntArray,
        val count: Int,
        val sampleRate: Int,
        val samplesPerFrame: Int,
        val mono: Boolean,
        val mpeg1: Boolean,
    ) {
        fun frameUs(): Double = samplesPerFrame * 1_000_000.0 / sampleRate
        val durationMs: Long get() = (count * frameUs() / 1000.0).toLong()
    }

    fun parseTime(text: String): Long? {
        val t = text.trim()
        if (t.isEmpty()) return null
        val parts = t.split(':')
        if (parts.size > 3) return null
        var seconds = 0.0
        for ((i, p) in parts.withIndex()) {
            val v = p.trim().toDoubleOrNull() ?: return null
            if (v < 0 || v.isNaN() || v.isInfinite()) return null
            if (i > 0 && v >= 60.0) return null
            seconds = seconds * 60.0 + v
        }
        return (seconds * 1000.0).roundToLong()
    }

    fun formatTime(ms: Long): String {
        val total = max(0L, ms) / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    fun validate(startMs: Long?, endMs: Long?, durationMs: Long): String? {
        if (startMs == null) return "The start time is not a time. Use 1:30 or 0:45."
        if (endMs == null) return "The end time is not a time. Use 4:45 or 1:02:30."
        if (startMs >= durationMs) return "The start is after the end of the song (${formatTime(durationMs)})."
        if (endMs > durationMs + 500) return "The end is after the end of the song (${formatTime(durationMs)})."
        if (endMs <= startMs) return "The end must come after the start."
        if (endMs - startMs < 1000) return "Keep at least one second of the song."
        return null
    }

    private fun syncsafe(b: ByteArray, at: Int) =
        ((b[at].toInt() and 0x7F) shl 21) or
            ((b[at + 1].toInt() and 0x7F) shl 14) or
            ((b[at + 2].toInt() and 0x7F) shl 7) or
            (b[at + 3].toInt() and 0x7F)

    private fun id3Size(raf: RandomAccessFile): Long {
        if (raf.length() < 10) return 0L
        val h = ByteArray(10)
        raf.seek(0)
        raf.readFully(h)
        if (h[0] != 'I'.code.toByte() || h[1] != 'D'.code.toByte() || h[2] != '3'.code.toByte()) return 0L
        val footer = if (h[3].toInt() == 4 && (h[5].toInt() and 0x10) != 0) 10 else 0
        return 10L + syncsafe(h, 6) + footer
    }

    private class Header(val length: Int, val samples: Int, val sampleRate: Int, val mono: Boolean, val mpeg1: Boolean)

    private fun header(b: ByteArray, at: Int, limit: Int): Header? {
        if (at < 0 || at + 4 > limit) return null
        val h = ((b[at].toInt() and 0xFF) shl 24) or
            ((b[at + 1].toInt() and 0xFF) shl 16) or
            ((b[at + 2].toInt() and 0xFF) shl 8) or
            (b[at + 3].toInt() and 0xFF)
        if ((h ushr 21) != 0x7FF) return null
        val version = (h ushr 19) and 3
        val layer = (h ushr 17) and 3
        if (version == 1 || layer != 1) return null
        val bitrateIndex = (h ushr 12) and 15
        val rateIndex = (h ushr 10) and 3
        if (bitrateIndex == 0 || bitrateIndex == 15 || rateIndex == 3) return null
        val mpeg1 = version == 3
        val bitrate = (if (mpeg1) BITRATES_V1_L3 else BITRATES_V2_L3)[bitrateIndex] * 1000
        val rate = RATES_V1[rateIndex] / (if (version == 3) 1 else if (version == 2) 2 else 4)
        val padding = (h ushr 9) and 1
        val samples = if (mpeg1) 1152 else 576
        val length = (if (mpeg1) 144 else 72) * bitrate / rate + padding
        val mono = ((h ushr 6) and 3) == 3
        return Header(length, samples, rate, mono, mpeg1)
    }

    private fun isInfoFrame(b: ByteArray, at: Int, len: Int, limit: Int, h: Header): Boolean {
        val side = if (h.mpeg1) (if (h.mono) 17 else 32) else (if (h.mono) 9 else 17)
        fun tag(pos: Int, s: String): Boolean {
            if (pos + 4 > at + len || pos + 4 > limit) return false
            for (i in 0 until 4) if (b[pos + i].toInt() != s[i].code) return false
            return true
        }
        return tag(at + 4 + side, "Xing") || tag(at + 4 + side, "Info") || tag(at + 36, "VBRI")
    }

    @Throws(IOException::class)
    fun scan(file: File): Frames {
        RandomAccessFile(file, "r").use { raf ->
            val length = raf.length()
            val start = id3Size(raf)
            if (start >= length) throw IOException("This file has no MP3 audio that can be cut.")
            var audioEnd = length
            if (length - start >= 128) {
                val tail = ByteArray(3)
                raf.seek(length - 128)
                raf.readFully(tail)
                if (tail[0] == 'T'.code.toByte() && tail[1] == 'A'.code.toByte() && tail[2] == 'G'.code.toByte()) {
                    audioEnd = length - 128
                }
            }

            val raw = ByteArray(256 * 1024)
            var bufStart = start
            var valid = 0
            var pos = 0
            raf.seek(start)

            fun fillIfNeeded(minBytes: Int) {
                if (valid - pos >= minBytes || bufStart + valid >= audioEnd) return
                val rem = valid - pos
                if (rem > 0 && pos > 0) System.arraycopy(raw, pos, raw, 0, rem)
                bufStart += pos
                pos = 0
                valid = rem
                while (valid < raw.size && bufStart + valid < audioEnd) {
                    val toRead = min(raw.size - valid, (audioEnd - (bufStart + valid)).toInt())
                    val got = raf.read(raw, valid, toRead)
                    if (got <= 0) break
                    valid += got
                }
            }

            var offsets = LongArray(4096)
            var lengths = IntArray(4096)
            var n = 0
            var first: Header? = null
            while (true) {
                fillIfNeeded(4096)
                if (pos + 4 > valid) break
                val h = header(raw, pos, valid)
                if (h == null || pos + h.length > valid) {
                    pos++
                    continue
                }
                val next = pos + h.length
                if (next + 4 <= valid && header(raw, next, valid) == null) {
                    pos++
                    continue
                }
                if (first == null) first = h
                if (n == 0 && isInfoFrame(raw, pos, h.length, valid, h)) {
                    pos = next
                    continue
                }
                if (h.sampleRate != first.sampleRate || h.samples != first.samples) {
                    pos = next
                    continue
                }
                if (n == offsets.size) {
                    offsets = offsets.copyOf(n * 2)
                    lengths = lengths.copyOf(n * 2)
                }
                offsets[n] = bufStart + pos
                lengths[n] = h.length
                n++
                pos = next
            }
            if (n == 0 || first == null) throw IOException("This file has no MP3 audio that can be cut.")
            return Frames(start, offsets, lengths, n, first.sampleRate, first.samples, first.mono, first.mpeg1)
        }
    }

    fun durationMs(file: File): Long = try {
        scan(file).durationMs
    } catch (_: Exception) {
        -1L
    }

    private fun xingFrame(model: ByteArray, h: Header, frames: Int, audioBytes: Long): ByteArray {
        val out = ByteArray(h.length)
        System.arraycopy(model, 0, out, 0, 4)
        out[1] = (out[1].toInt() or 0x01).toByte()
        val side = if (h.mpeg1) (if (h.mono) 17 else 32) else (if (h.mono) 9 else 17)
        val p = 4 + side
        if (p + 16 > out.size) return ByteArray(0)
        "Xing".toByteArray(Charsets.ISO_8859_1).copyInto(out, p)
        out[p + 7] = 3
        fun put(at: Int, v: Long) {
            out[at] = (v ushr 24).toByte()
            out[at + 1] = (v ushr 16).toByte()
            out[at + 2] = (v ushr 8).toByte()
            out[at + 3] = v.toByte()
        }
        put(p + 8, frames.toLong())
        put(p + 12, audioBytes + out.size)
        return out
    }

    @Throws(IOException::class)
    fun trim(src: File, dst: File, startMs: Long, endMs: Long): Long {
        val f = scan(src)
        val us = f.frameUs()
        val first = min(f.count - 1, max(0, floor(startMs * 1000.0 / us).toInt()))
        val last = min(f.count, max(first + 1, ceil(endMs * 1000.0 / us).toInt()))
        var bytes = 0L
        for (i in first until last) bytes += f.lengths[i]
        RandomAccessFile(src, "r").use { raf ->
            val model = ByteArray(4)
            raf.seek(f.offsets[first])
            raf.readFully(model)
            val h = header(model, 0, model.size) ?: throw IOException("The audio could not be read.")
            val xing = xingFrame(model, h, last - first, bytes)
            dst.outputStream().buffered().use { out ->
                if (f.audioStart > 0) {
                    val tag = ByteArray(f.audioStart.toInt())
                    raf.seek(0)
                    raf.readFully(tag)
                    out.write(tag)
                }
                out.write(xing)
                val buf = ByteArray(64 * 1024)
                var i = first
                while (i < last) {
                    var j = i
                    var run = f.lengths[i].toLong()
                    while (j + 1 < last && f.offsets[j + 1] == f.offsets[j] + f.lengths[j]) {
                        j++
                        run += f.lengths[j]
                    }
                    raf.seek(f.offsets[i])
                    var left = run
                    while (left > 0) {
                        val got = raf.read(buf, 0, min(buf.size.toLong(), left).toInt())
                        if (got < 0) throw IOException("The song ended unexpectedly.")
                        out.write(buf, 0, got)
                        left -= got
                    }
                    i = j + 1
                }
            }
        }
        return ((last - first) * us / 1000.0).toLong()
    }

    @Throws(IOException::class)
    fun trimInPlace(file: File, startMs: Long, endMs: Long): Long {
        val dir = file.absoluteFile.parentFile ?: throw IOException("The song has no folder.")
        val temp = File(dir, ".crop_" + System.nanoTime() + ".part")
        val aside = File(dir, ".crop_" + System.nanoTime() + ".bak")
        try {
            val ms = trim(file, temp, startMs, endMs)
            val check = durationMs(temp)
            if (check <= 0 || abs(check - ms) > 200) throw IOException("The cut song could not be checked.")
            if (!file.renameTo(aside)) throw IOException("The song could not be replaced.")
            if (!temp.renameTo(file)) {
                aside.renameTo(file)
                throw IOException("The song could not be replaced.")
            }
            aside.delete()
            return ms
        } finally {
            if (temp.exists()) temp.delete()
        }
    }
}
