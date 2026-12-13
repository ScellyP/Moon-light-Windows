package com.scell.moonlight.library

import java.io.File
import java.io.RandomAccessFile
import java.util.Locale

/**
 * Container-aware ReplayGain & R128 tag reader matching Moonlight Android's ReplayGainReader.kt.
 * Supports ID3v2 TXXX, trailing APEv2 (APETAGEX), FLAC VORBIS_COMMENT, Ogg Vorbis/Opus, and MP4 ilst.
 */
object ReplayGainReader {

    data class Tags(
        val trackGainDb: Double? = null,
        val albumGainDb: Double? = null,
        val trackPeak: Double? = null,
        val albumPeak: Double? = null,
    )

    private val GAIN_NUM_RE = Regex("[-+]?(\\d+\\.?\\d*|\\.\\d+)")

    fun read(file: File): Tags {
        if (!file.isFile || file.length() < 12L) return Tags()
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val map = HashMap<String, String>()
                val head = ByteArray(12)
                raf.seek(0)
                raf.readFully(head)
                when {
                    head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte() -> {
                        readId3(raf, map)
                        readApeTail(raf, map)
                    }
                    head[0] == 'f'.code.toByte() && head[1] == 'L'.code.toByte() &&
                        head[2] == 'a'.code.toByte() && head[3] == 'C'.code.toByte() -> readFlac(raf, map)
                    head[0] == 'O'.code.toByte() && head[1] == 'g'.code.toByte() &&
                        head[2] == 'g'.code.toByte() && head[3] == 'S'.code.toByte() -> readOgg(raf, map)
                    head[4] == 'f'.code.toByte() && head[5] == 't'.code.toByte() &&
                        head[6] == 'y'.code.toByte() && head[7] == 'p'.code.toByte() -> readMp4(raf, map)
                    else -> readApeTail(raf, map)
                }
                toTags(map)
            }
        } catch (_: Exception) {
            Tags()
        }
    }

    internal fun parseGainDb(raw: String?): Double? {
        if (raw.isNullOrBlank()) return null
        val normalized = raw.replace(',', '.')
        val num = GAIN_NUM_RE.find(normalized)?.value?.toDoubleOrNull() ?: return null
        return num.takeIf { kotlin.math.abs(it) <= 60.0 }
    }

    internal fun parseR128(raw: String?): Double? {
        val q = raw?.trim()?.toIntOrNull() ?: return null
        val db = q / 256.0 + 5.0
        return db.takeIf { kotlin.math.abs(it) <= 60.0 }
    }

    internal fun parsePeak(raw: String?): Double? {
        if (raw.isNullOrBlank()) return null
        val v = raw.replace(',', '.').trim().toDoubleOrNull() ?: return null
        return v.takeIf { it > 0.0 && it <= 64.0 }
    }

    internal fun toTags(rawMap: Map<String, String>): Tags {
        val map = HashMap<String, String>(rawMap.size)
        for ((k, v) in rawMap) map[k.lowercase(Locale.ROOT)] = v
        val trackGain = parseGainDb(map["replaygain_track_gain"]) ?: parseR128(map["r128_track_gain"])
        val albumGain = parseGainDb(map["replaygain_album_gain"]) ?: parseR128(map["r128_album_gain"])
        val trackPeak = parsePeak(map["replaygain_track_peak"])
        val albumPeak = parsePeak(map["replaygain_album_peak"])
        return Tags(trackGain, albumGain, trackPeak, albumPeak)
    }

    private fun putComment(out: MutableMap<String, String>, entry: String) {
        val eq = entry.indexOf('=')
        if (eq <= 0) return
        val k = entry.substring(0, eq).trim().lowercase(Locale.ROOT)
        val v = entry.substring(eq + 1).trim()
        if (k.isNotEmpty() && v.isNotEmpty()) out.putIfAbsent(k, v)
    }

    private fun parseVorbisComments(data: ByteArray, offset: Int, out: MutableMap<String, String>) {
        if (offset + 4 > data.size) return
        val vendorLen = leInt(data, offset)
        var pos = offset + 4 + vendorLen
        if (pos < 0 || pos + 4 > data.size) return
        val count = leInt(data, pos)
        pos += 4
        if (count <= 0 || count > 2048) return
        for (i in 0 until count) {
            if (pos + 4 > data.size) break
            val len = leInt(data, pos)
            pos += 4
            if (len < 0 || pos + len > data.size) break
            putComment(out, String(data, pos, len, Charsets.UTF_8))
            pos += len
        }
    }

    private fun readId3(raf: RandomAccessFile, out: MutableMap<String, String>) {
        raf.seek(0)
        val hdr = ByteArray(10)
        raf.readFully(hdr)
        val major = hdr[3].toInt() and 0xFF
        val flags = hdr[5].toInt() and 0xFF
        val tagSize = syncsafe(hdr, 6)
        if (tagSize <= 0 || 10L + tagSize > raf.length() || tagSize > 8 * 1024 * 1024) return
        val body = ByteArray(tagSize)
        raf.readFully(body)
        var pos = if (major >= 3 && (flags and 0x40) != 0 && body.size >= 4) {
            val ext = if (major == 4) syncsafe(body, 0) else beInt(body, 0) + 4
            if (ext in 4..body.size) ext else 0
        } else {
            0
        }
        val frameHdrLen = if (major == 2) 6 else 10
        while (pos + frameHdrLen <= body.size) {
            if (body[pos].toInt() == 0) break
            val id = String(body, pos, if (major == 2) 3 else 4, Charsets.ISO_8859_1)
            val size = when (major) {
                2 -> ((body[pos + 3].toInt() and 0xFF) shl 16) or ((body[pos + 4].toInt() and 0xFF) shl 8) or (body[pos + 5].toInt() and 0xFF)
                4 -> syncsafe(body, pos + 4)
                else -> beInt(body, pos + 4)
            }
            if (size <= 0 || pos + frameHdrLen.toLong() + size > body.size) break
            if (id == "TXXX" || id == "TXX") {
                val frame = body.copyOfRange(pos + frameHdrLen, pos + frameHdrLen + size)
                if (frame.size > 2) {
                    val enc = frame[0].toInt() and 0xFF
                    val split = findNull(frame, 1, enc)
                    if (split > 1 && split < frame.size) {
                        val desc = decodeText(frame, 1, split, enc).trim().lowercase(Locale.ROOT)
                        val valStart = split + if (enc == 1 || enc == 2) 2 else 1
                        if (valStart <= frame.size && desc.isNotEmpty()) {
                            val value = decodeText(frame, valStart, frame.size, enc).substringBefore('\u0000').trim()
                            if (value.isNotEmpty()) out.putIfAbsent(desc, value)
                        }
                    }
                }
            }
            pos += frameHdrLen + size
        }
    }

    private fun readApeTail(raf: RandomAccessFile, out: MutableMap<String, String>) {
        val len = raf.length()
        for (back in longArrayOf(32L, 160L)) {
            if (len < back) continue
            val footer = ByteArray(32)
            raf.seek(len - back)
            raf.readFully(footer)
            if (String(footer, 0, 8, Charsets.ISO_8859_1) != "APETAGEX") continue
            val bodySize = leInt(footer, 12)
            val itemCount = leInt(footer, 16)
            if (bodySize <= 32 || bodySize > 1024 * 1024 || itemCount <= 0 || itemCount > 1024) continue
            val start = len - back - (bodySize - 32)
            if (start < 0) continue
            val body = ByteArray(bodySize - 32)
            raf.seek(start)
            raf.readFully(body)
            var p = 0
            for (i in 0 until itemCount) {
                if (p + 8 > body.size) break
                val vLen = leInt(body, p)
                p += 8
                var kEnd = p
                while (kEnd < body.size && body[kEnd].toInt() != 0) kEnd++
                val key = String(body, p, kEnd - p, Charsets.UTF_8).lowercase(Locale.ROOT)
                p = kEnd + 1
                if (vLen < 0 || p + vLen > body.size) break
                val valStr = String(body, p, vLen, Charsets.UTF_8).trim()
                if (key.isNotEmpty() && valStr.isNotEmpty()) out.putIfAbsent(key, valStr)
                p += vLen
            }
            break
        }
    }

    private fun readFlac(raf: RandomAccessFile, out: MutableMap<String, String>) {
        raf.seek(4)
        val hdr = ByteArray(4)
        var guard = 0
        while (guard++ < 64 && raf.filePointer + 4 <= raf.length()) {
            raf.readFully(hdr)
            val isLast = (hdr[0].toInt() and 0x80) != 0
            val type = hdr[0].toInt() and 0x7F
            val size = ((hdr[1].toInt() and 0xFF) shl 16) or ((hdr[2].toInt() and 0xFF) shl 8) or (hdr[3].toInt() and 0xFF)
            if (size < 0 || raf.filePointer + size > raf.length()) break
            if (type == 4 && size in 8..1024 * 1024) {
                val block = ByteArray(size)
                raf.readFully(block)
                parseVorbisComments(block, 0, out)
                return
            } else {
                raf.seek(raf.filePointer + size)
            }
            if (isLast) break
        }
    }

    private fun readOgg(raf: RandomAccessFile, out: MutableMap<String, String>) {
        raf.seek(0)
        val maxRead = minOf(raf.length(), 128L * 1024L).toInt()
        val buf = ByteArray(maxRead)
        raf.readFully(buf)
        for (marker in arrayOf("OpusTags", "\u0003vorbis")) {
            val needle = marker.toByteArray(Charsets.ISO_8859_1)
            val idx = indexOf(buf, needle)
            if (idx >= 0) {
                parseVorbisComments(buf, idx + needle.size, out)
                return
            }
        }
    }

    private fun readMp4(raf: RandomAccessFile, out: MutableMap<String, String>) {
        val len = minOf(raf.length(), 4L * 1024L * 1024L)
        scanMp4Container(raf, 0L, len, out, depth = 0)
    }

    private fun scanMp4Container(
        raf: RandomAccessFile,
        start: Long,
        end: Long,
        out: MutableMap<String, String>,
        depth: Int,
    ) {
        if (depth > 8) return
        var pos = start
        val hdr = ByteArray(8)
        while (pos + 8 <= end) {
            raf.seek(pos)
            raf.readFully(hdr)
            var size = beInt(hdr, 0).toLong() and 0xFFFFFFFFL
            val type = String(hdr, 4, 4, Charsets.ISO_8859_1)
            var bodyStart = pos + 8
            if (size == 1L && pos + 16 <= end) {
                val ext = ByteArray(8)
                raf.readFully(ext)
                size = java.nio.ByteBuffer.wrap(ext).long
                bodyStart = pos + 16
            } else if (size == 0L) {
                size = end - pos
            }
            if (size < 8 || pos + size > end) break
            val boxEnd = pos + size
            when (type) {
                "moov", "udta", "ilst" -> scanMp4Container(raf, bodyStart, boxEnd, out, depth + 1)
                "meta" -> if (bodyStart + 4 <= boxEnd) scanMp4Container(raf, bodyStart + 4, boxEnd, out, depth + 1)
                "----" -> {
                    val bLen = (boxEnd - bodyStart).toInt()
                    if (bLen in 16..65536) {
                        val b = ByteArray(bLen)
                        raf.seek(bodyStart)
                        raf.readFully(b)
                        val name = findMp4AtomText(b, "name", skip = 4)
                        val value = findMp4AtomText(b, "data", skip = 8)
                        if (!name.isNullOrBlank() && !value.isNullOrBlank()) {
                            out.putIfAbsent(name.lowercase(Locale.ROOT), value)
                        }
                    }
                }
            }
            pos = boxEnd
        }
    }

    private fun findMp4AtomText(buf: ByteArray, target: String, skip: Int): String? {
        var p = 0
        while (p + 8 <= buf.size) {
            val sz = beInt(buf, p)
            val t = String(buf, p + 4, 4, Charsets.ISO_8859_1)
            if (sz < 8 || p + sz > buf.size) break
            if (t == target && p + 8 + skip <= p + sz) {
                return String(buf, p + 8 + skip, sz - 8 - skip, Charsets.UTF_8).trim()
            }
            p += sz
        }
        return null
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    private fun findNull(b: ByteArray, from: Int, enc: Int): Int {
        var i = from
        if (enc == 1 || enc == 2) {
            while (i + 1 < b.size && !(b[i].toInt() == 0 && b[i + 1].toInt() == 0 && (i - from) % 2 == 0)) i++
            return i
        }
        while (i < b.size && b[i].toInt() != 0) i++
        return i
    }

    private fun decodeText(b: ByteArray, from: Int, to: Int, enc: Int): String {
        if (to <= from) return ""
        val n = to - from
        return when (enc) {
            0 -> String(b, from, n, Charsets.ISO_8859_1)
            1 -> if (n >= 2 && (b[from].toInt() and 0xFF) == 0xFE && (b[from + 1].toInt() and 0xFF) == 0xFF) {
                String(b, from + 2, n - 2, Charsets.UTF_16BE)
            } else if (n >= 2 && (b[from].toInt() and 0xFF) == 0xFF && (b[from + 1].toInt() and 0xFF) == 0xFE) {
                String(b, from + 2, n - 2, Charsets.UTF_16LE)
            } else {
                String(b, from, n, Charsets.UTF_16LE)
            }
            2 -> String(b, from, n, Charsets.UTF_16BE)
            else -> String(b, from, n, Charsets.UTF_8)
        }
    }

    private fun syncsafe(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 0x7F) shl 21) or
            ((b[at + 1].toInt() and 0x7F) shl 14) or
            ((b[at + 2].toInt() and 0x7F) shl 7) or
            (b[at + 3].toInt() and 0x7F)

    private fun beInt(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 0xFF) shl 24) or
            ((b[at + 1].toInt() and 0xFF) shl 16) or
            ((b[at + 2].toInt() and 0xFF) shl 8) or
            (b[at + 3].toInt() and 0xFF)

    private fun leInt(b: ByteArray, at: Int): Int =
        (b[at].toInt() and 0xFF) or
            ((b[at + 1].toInt() and 0xFF) shl 8) or
            ((b[at + 2].toInt() and 0xFF) shl 16) or
            ((b[at + 3].toInt() and 0xFF) shl 24)
}
