package com.scell.moonlight.audio

import java.io.InputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.tan

/**
 * ITU-R BS.1770 / EBU R128 integrated loudness and Catmull-Rom 4x cubic TruePeak meter
 * matching Moonlight Android's LoudnessMeter.kt.
 */
class LoudnessMeter(
    val sampleRate: Int,
    val channels: Int,
) {
    data class Result(val lufs: Double, val peakDb: Double)

    private class Biquad(
        private val b0: Double,
        private val b1: Double,
        private val b2: Double,
        private val a1: Double,
        private val a2: Double,
    ) {
        private var z1 = 0.0
        private var z2 = 0.0

        fun process(x: Double): Double {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }
    }

    companion object {
        const val MIN_LUFS = -70.0
        const val MIN_PEAK_DB = -120.0

        fun targetLufsFor(loudLevel: String): Double = when (loudLevel.lowercase()) {
            "quiet" -> -19.0
            "loud" -> -11.0
            else -> -14.0
        }

        private fun kWeightShelf(fs: Double): Biquad {
            val f0 = 1681.974450955533
            val g = 3.999843853973347
            val q = 0.7071752369554196
            val k = tan(PI * f0 / fs)
            val vh = 10.0.pow(g / 20.0)
            val vb = vh.pow(0.4996667741545416)
            val k2 = k * k
            val a0 = 1.0 + k / q + k2
            return Biquad(
                b0 = (vh + vb * k / q + k2) / a0,
                b1 = 2.0 * (k2 - vh) / a0,
                b2 = (vh - vb * k / q + k2) / a0,
                a1 = 2.0 * (k2 - 1.0) / a0,
                a2 = (1.0 - k / q + k2) / a0,
            )
        }

        private fun kWeightHighpass(fs: Double): Biquad {
            val f0 = 38.13547087602444
            val q = 0.5003270373238773
            val k = tan(PI * f0 / fs)
            val k2 = k * k
            val a0 = 1.0 + k / q + k2
            return Biquad(
                b0 = 1.0 / a0,
                b1 = -2.0 / a0,
                b2 = 1.0 / a0,
                a1 = 2.0 * (k2 - 1.0) / a0,
                a2 = (1.0 - k / q + k2) / a0,
            )
        }

        fun measurePcm16Le(sampleRate: Int, channels: Int, stream: InputStream): Result {
            val meter = LoudnessMeter(sampleRate, channels)
            val buf = ByteArray(64 * 1024)
            var leftover = 0
            val frameBytes = channels.coerceAtLeast(1) * 2
            while (true) {
                val read = stream.read(buf, leftover, buf.size - leftover)
                if (read < 0) break
                val total = leftover + read
                val usable = (total / frameBytes) * frameBytes
                if (usable > 0) meter.feedPcm16Le(buf, usable)
                leftover = total - usable
                if (leftover > 0) System.arraycopy(buf, usable, buf, 0, leftover)
            }
            return meter.finish()
        }
    }

    private val chCount = channels.coerceAtLeast(1)
    private val fs = sampleRate.coerceAtLeast(8000).toDouble()
    private val shelf = Array(chCount) { kWeightShelf(fs) }
    private val highpass = Array(chCount) { kWeightHighpass(fs) }
    private val weights = DoubleArray(chCount) { c ->
        if (chCount >= 6) {
            when {
                c == 3 -> 0.0
                c >= 4 -> 1.41
                else -> 1.0
            }
        } else {
            1.0
        }
    }

    private val subLen = (sampleRate / 10).coerceAtLeast(1)
    private var subPos = 0
    private val chMeanSq = DoubleArray(chCount)
    private val subEnergies = ArrayList<Double>(256)

    // True peak 4-tap history per channel
    private val histA = DoubleArray(chCount)
    private val histB = DoubleArray(chCount)
    private val histC = DoubleArray(chCount)
    private val histCount = IntArray(chCount)
    private var maxPeak = 0.0

    fun feedPcm16Le(bytes: ByteArray, length: Int) {
        val frameBytes = chCount * 2
        var i = 0
        while (i + frameBytes <= length) {
            for (c in 0 until chCount) {
                val lo = bytes[i].toInt() and 0xFF
                val hi = bytes[i + 1].toInt()
                val sample = ((hi shl 8) or lo).toDouble() / 32768.0
                i += 2

                trackTruePeak(c, sample)
                val kw = highpass[c].process(shelf[c].process(sample))
                chMeanSq[c] += kw * kw
            }
            subPos++
            if (subPos >= subLen) flushSubBlock()
        }
    }

    private fun trackTruePeak(c: Int, d: Double) {
        val absD = abs(d)
        if (absD > maxPeak) maxPeak = absD
        val count = histCount[c]
        if (count >= 3) {
            val a = histA[c]
            val b = histB[c]
            val cv = histC[c]
            if (max(abs(b), abs(cv)) > 0.5) {
                for (t in doubleArrayOf(0.25, 0.50, 0.75)) {
                    val t2 = t * t
                    val t3 = t2 * t
                    val interp = 0.5 * (
                        2.0 * b +
                            (-a + cv) * t +
                            (2.0 * a - 5.0 * b + 4.0 * cv - d) * t2 +
                            (-a + 3.0 * b - 3.0 * cv + d) * t3
                        )
                    val av = abs(interp)
                    if (av > maxPeak) maxPeak = av
                }
            }
        } else {
            histCount[c] = count + 1
        }
        histA[c] = histB[c]
        histB[c] = histC[c]
        histC[c] = d
    }

    private fun flushSubBlock() {
        if (subPos <= 0) return
        var weighted = 0.0
        for (c in 0 until chCount) {
            weighted += weights[c] * (chMeanSq[c] / subPos)
            chMeanSq[c] = 0.0
        }
        subPos = 0
        subEnergies.add(weighted)
    }

    fun finish(): Result {
        if (subPos > 0) flushSubBlock()

        val peakDb = if (maxPeak > 0.0) 20.0 * log10(maxPeak) else MIN_PEAK_DB
        if (subEnergies.isEmpty()) return Result(MIN_LUFS, peakDb)

        val blocks = ArrayList<Double>()
        if (subEnergies.size < 4) {
            blocks.add(subEnergies.average())
        } else {
            var sum = subEnergies[0] + subEnergies[1] + subEnergies[2] + subEnergies[3]
            blocks.add(sum / 4.0)
            for (idx in 4 until subEnergies.size) {
                sum += subEnergies[idx] - subEnergies[idx - 4]
                blocks.add(sum / 4.0)
            }
        }

        val absGate = 10.0.pow((-70.0 + 0.691) / 10.0)
        var absSum = 0.0
        var absCount = 0
        for (b in blocks) {
            if (b > absGate) {
                absSum += b
                absCount++
            }
        }
        if (absCount == 0) return Result(MIN_LUFS, peakDb)

        val relGate = (absSum / absCount) / 10.0
        var relSum = 0.0
        var relCount = 0
        for (b in blocks) {
            if (b > absGate && b > relGate) {
                relSum += b
                relCount++
            }
        }
        val lufs = if (relCount > 0) -0.691 + 10.0 * log10(relSum / relCount) else MIN_LUFS
        return Result(lufs, peakDb)
    }
}
