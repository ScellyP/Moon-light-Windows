package com.scell.moonlight.audio

import com.scell.moonlight.model.Track
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/**
 * Atomic 6-column TSV persistence for measured track loudness in <appData>/loudness.tsv
 * (matching Android LoudnessStore.kt, VERSION = 1).
 */
class LoudnessStore(private val file: File) {

    companion object {
        const val VERSION = 1

        fun albumKey(track: Track): String? {
            if (track.album.isBlank()) return null
            val artist = track.albumArtist.ifBlank { track.artist }.trim()
            if (artist.isBlank()) return null
            return "${artist.lowercase(Locale.ROOT)}|${track.album.trim().lowercase(Locale.ROOT)}"
        }
    }

    private data class Entry(
        val path: String,
        val size: Long,
        val mtime: Long,
        val lufs: Double,
        val peakDb: Double,
        val version: Int,
    )

    private val entries = ConcurrentHashMap<String, Entry>()

    init {
        load()
    }

    @Synchronized
    private fun load() {
        entries.clear()
        val src = when {
            file.isFile -> file
            File("${file.path}.tmp").isFile -> File("${file.path}.tmp")
            else -> return
        }
        try {
            src.forEachLine(Charsets.UTF_8) { raw ->
                val parts = raw.split('\t')
                if (parts.size < 6) return@forEachLine
                val path = parts[0]
                val size = parts[1].toLongOrNull() ?: return@forEachLine
                val mtime = parts[2].toLongOrNull() ?: return@forEachLine
                val lufs = parts[3].toDoubleOrNull() ?: Double.NaN
                val peak = parts[4].toDoubleOrNull() ?: Double.NaN
                val ver = parts[5].toIntOrNull() ?: return@forEachLine
                entries[path] = Entry(path, size, mtime, lufs, peak, ver)
            }
        } catch (_: Exception) {
        }
    }

    @Synchronized
    private fun save() {
        try {
            file.parentFile?.mkdirs()
            val tmp = File("${file.path}.tmp")
            tmp.bufferedWriter(Charsets.UTF_8).use { w ->
                for (e in entries.values) {
                    val lufsStr = if (e.lufs.isNaN()) "NaN" else String.format(Locale.ROOT, "%.4f", e.lufs)
                    val peakStr = if (e.peakDb.isNaN()) "NaN" else String.format(Locale.ROOT, "%.4f", e.peakDb)
                    w.append(e.path).append('\t')
                        .append(e.size.toString()).append('\t')
                        .append(e.mtime.toString()).append('\t')
                        .append(lufsStr).append('\t')
                        .append(peakStr).append('\t')
                        .append(e.version.toString()).append('\n')
                }
            }
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
        }
    }

    fun get(target: File): LoudnessMeter.Result? {
        val e = entries[target.absolutePath] ?: return null
        if (e.version != VERSION || e.size != target.length() || e.mtime != target.lastModified()) return null
        if (e.lufs.isNaN() || e.peakDb.isNaN()) return null
        return LoudnessMeter.Result(e.lufs, e.peakDb)
    }

    fun hasAttempted(target: File): Boolean {
        val e = entries[target.absolutePath] ?: return false
        return e.version == VERSION && e.size == target.length() && e.mtime == target.lastModified()
    }

    fun put(target: File, result: LoudnessMeter.Result) {
        entries[target.absolutePath] = Entry(
            path = target.absolutePath,
            size = target.length(),
            mtime = target.lastModified(),
            lufs = result.lufs,
            peakDb = result.peakDb,
            version = VERSION,
        )
        save()
    }

    fun putFailed(target: File) {
        entries[target.absolutePath] = Entry(
            path = target.absolutePath,
            size = target.length(),
            mtime = target.lastModified(),
            lufs = Double.NaN,
            peakDb = Double.NaN,
            version = VERSION,
        )
        save()
    }

    fun albumLoudness(track: Track, allTracks: List<Track>): LoudnessMeter.Result? {
        val key = albumKey(track) ?: return null
        val members = allTracks.filter { albumKey(it) == key }
        if (members.isEmpty()) return null
        var energySum = 0.0
        var peakMax = LoudnessMeter.MIN_PEAK_DB
        var count = 0
        for (m in members) {
            val res = get(File(m.id)) ?: continue
            energySum += 10.0.pow(res.lufs / 10.0)
            peakMax = max(peakMax, res.peakDb)
            count++
        }
        if (count == 0) return null
        return LoudnessMeter.Result(10.0 * log10(energySum / count), peakMax)
    }

    fun allEntriesCount(): Int = entries.values.count { !it.lufs.isNaN() }
}
