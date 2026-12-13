package com.scell.moonlight.desktop.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pitch-preserving stereo WSOLA time-stretcher for 48 kHz interleaved float32 PCM.
 * Bypasses with zero overhead when speed is ~1.0x.
 */
internal class WsolaTimeStretch(
    private val sampleRate: Int = 48_000,
    private val channels: Int = 2,
) {
    private val winFrames = (sampleRate * 30) / 1000 // 1440 frames (30ms)
    private val overlapFrames = (sampleRate * 10) / 1000 // 480 frames (10ms)
    private val hopOutFrames = winFrames - overlapFrames // 960 frames (20ms)
    private val seekRadius = (sampleRate * 8) / 1000 // +/- 8ms search

    private val fadeIn = FloatArray(overlapFrames) { i ->
        0.5f * (1f - cos(PI.toFloat() * i / overlapFrames))
    }

    private var inBuf = FloatArray(winFrames * 8 * channels)
    private var inFrames = 0
    private var nextNominal = 0

    private var outBuf = FloatArray(hopOutFrames * 4 * channels)
    private var outReadFrame = 0
    private var outWriteFrame = 0

    private var prevTail = FloatArray(overlapFrames * channels)
    private var hasPrevTail = false

    fun reset() {
        inFrames = 0
        nextNominal = 0
        outReadFrame = 0
        outWriteFrame = 0
        hasPrevTail = false
    }

    fun pushInput(samples: FloatArray, frameCount: Int) {
        if (frameCount <= 0) return
        val needed = (inFrames + frameCount) * channels
        if (needed > inBuf.size) {
            inBuf = inBuf.copyOf(max(inBuf.size * 2, needed))
        }
        System.arraycopy(samples, 0, inBuf, inFrames * channels, frameCount * channels)
        inFrames += frameCount
    }

    fun availableOutputFrames(): Int = outWriteFrame - outReadFrame

    fun bufferedInputFrames(): Int = (inFrames - nextNominal).coerceAtLeast(0)

    /**
     * Produces stretched output frames up to [maxFrames], returning frames written and
     * outputting how many input frames were consumed into [consumedInputOut] (index 0).
     */
    fun processAndRead(
        speed: Float,
        eof: Boolean,
        dst: FloatArray,
        maxFrames: Int,
        consumedInputOut: IntArray,
    ): Int {
        consumedInputOut[0] = 0
        val clampedSpeed = speed.coerceIn(0.5f, 2.5f)
        if (clampedSpeed in 0.995f..1.005f && !hasPrevTail && availableOutputFrames() == 0 && nextNominal == 0) {
            val take = min(inFrames, maxFrames)
            if (take > 0) {
                System.arraycopy(inBuf, 0, dst, 0, take * channels)
                consumeInputFrames(take)
                consumedInputOut[0] = take
            }
            return take
        }

        while (availableOutputFrames() < maxFrames) {
            val hopIn = (hopOutFrames * clampedSpeed).roundToInt().coerceAtLeast(1)
            val minNeeded = nextNominal + seekRadius + winFrames
            if (inFrames < minNeeded) {
                if (!eof) break
                val remStart = nextNominal.coerceIn(0, inFrames)
                val remFrames = inFrames - remStart
                if (remFrames > 0) {
                    appendOutput(inBuf, remStart * channels, remFrames)
                }
                consumedInputOut[0] += inFrames
                inFrames = 0
                nextNominal = 0
                hasPrevTail = false
                break
            }

            val srcStart = if (!hasPrevTail) {
                nextNominal.coerceIn(0, inFrames - winFrames)
            } else {
                findBestOffset(nextNominal)
            }

            if (!hasPrevTail) {
                appendOutput(inBuf, srcStart * channels, hopOutFrames)
            } else {
                ensureOutCapacity(hopOutFrames)
                for (f in 0 until overlapFrames) {
                    val wIn = fadeIn[f]
                    val wOut = 1f - wIn
                    val prevIdx = f * channels
                    val curIdx = (srcStart + f) * channels
                    val dstIdx = outWriteFrame * channels
                    for (c in 0 until channels) {
                        outBuf[dstIdx + c] = prevTail[prevIdx + c] * wOut + inBuf[curIdx + c] * wIn
                    }
                    outWriteFrame++
                }
                val midFrames = hopOutFrames - overlapFrames
                if (midFrames > 0) {
                    appendOutput(inBuf, (srcStart + overlapFrames) * channels, midFrames)
                }
            }

            System.arraycopy(
                inBuf,
                (srcStart + hopOutFrames) * channels,
                prevTail,
                0,
                overlapFrames * channels,
            )
            hasPrevTail = true
            nextNominal = srcStart + hopIn

            if (nextNominal > seekRadius) {
                val drop = nextNominal - seekRadius
                consumeInputFrames(drop)
                nextNominal -= drop
                consumedInputOut[0] += drop
            }
        }

        val avail = availableOutputFrames()
        val take = min(avail, maxFrames)
        if (take > 0) {
            System.arraycopy(outBuf, outReadFrame * channels, dst, 0, take * channels)
            outReadFrame += take
            if (outReadFrame == outWriteFrame) {
                outReadFrame = 0
                outWriteFrame = 0
            } else if (outReadFrame > hopOutFrames * 2) {
                val rem = outWriteFrame - outReadFrame
                System.arraycopy(outBuf, outReadFrame * channels, outBuf, 0, rem * channels)
                outReadFrame = 0
                outWriteFrame = rem
            }
        }
        return take
    }

    private fun findBestOffset(nominalOffset: Int): Int {
        val maxStart = (inFrames - winFrames).coerceAtLeast(0)
        val lo = (nominalOffset - seekRadius).coerceIn(0, maxStart)
        val hi = (nominalOffset + seekRadius).coerceIn(lo, maxStart)
        if (lo == hi) return lo

        var bestPos = nominalOffset.coerceIn(lo, hi)
        var bestScore = Float.NEGATIVE_INFINITY
        var pos = lo
        while (pos <= hi) {
            var num = 0f
            var denA = 1e-6f
            var denB = 1e-6f
            var f = 0
            while (f < overlapFrames) {
                val pIdx = f * channels
                val cIdx = (pos + f) * channels
                val a = prevTail[pIdx] + prevTail[pIdx + 1]
                val b = inBuf[cIdx] + inBuf[cIdx + 1]
                num += a * b
                denA += a * a
                denB += b * b
                f += 4
            }
            val score = num / sqrt(denA * denB)
            if (score > bestScore) {
                bestScore = score
                bestPos = pos
            }
            pos += 2
        }
        return bestPos
    }

    private fun ensureOutCapacity(extraFrames: Int) {
        val needed = (outWriteFrame + extraFrames) * channels
        if (needed > outBuf.size) {
            outBuf = outBuf.copyOf(max(outBuf.size * 2, needed))
        }
    }

    private fun appendOutput(src: FloatArray, srcSampleOffset: Int, frames: Int) {
        if (frames <= 0) return
        ensureOutCapacity(frames)
        System.arraycopy(src, srcSampleOffset, outBuf, outWriteFrame * channels, frames * channels)
        outWriteFrame += frames
    }

    private fun consumeInputFrames(frames: Int) {
        if (frames <= 0) return
        val rem = (inFrames - frames).coerceAtLeast(0)
        if (rem > 0) {
            System.arraycopy(inBuf, frames * channels, inBuf, 0, rem * channels)
        }
        inFrames = rem
    }
}
