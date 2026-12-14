package com.scell.moonlight.desktop.audio

import org.bytedeco.ffmpeg.avcodec.AVCodecContext
import org.bytedeco.ffmpeg.avcodec.AVPacket
import org.bytedeco.ffmpeg.avformat.AVFormatContext
import org.bytedeco.ffmpeg.avutil.AVChannelLayout
import org.bytedeco.ffmpeg.avutil.AVFrame
import org.bytedeco.ffmpeg.avutil.AVRational
import org.bytedeco.ffmpeg.global.avcodec.av_packet_alloc
import org.bytedeco.ffmpeg.global.avcodec.av_packet_free
import org.bytedeco.ffmpeg.global.avcodec.av_packet_unref
import org.bytedeco.ffmpeg.global.avcodec.avcodec_alloc_context3
import org.bytedeco.ffmpeg.global.avcodec.avcodec_find_decoder
import org.bytedeco.ffmpeg.global.avcodec.avcodec_flush_buffers
import org.bytedeco.ffmpeg.global.avcodec.avcodec_free_context
import org.bytedeco.ffmpeg.global.avcodec.avcodec_open2
import org.bytedeco.ffmpeg.global.avcodec.avcodec_parameters_to_context
import org.bytedeco.ffmpeg.global.avcodec.avcodec_receive_frame
import org.bytedeco.ffmpeg.global.avcodec.avcodec_send_packet
import org.bytedeco.ffmpeg.global.avformat.AVSEEK_FLAG_BACKWARD
import org.bytedeco.ffmpeg.global.avformat.av_find_best_stream
import org.bytedeco.ffmpeg.global.avformat.av_read_frame
import org.bytedeco.ffmpeg.global.avformat.av_seek_frame
import org.bytedeco.ffmpeg.global.avformat.avformat_alloc_context
import org.bytedeco.ffmpeg.global.avformat.avformat_close_input
import org.bytedeco.ffmpeg.global.avformat.avformat_find_stream_info
import org.bytedeco.ffmpeg.global.avformat.avformat_network_init
import org.bytedeco.ffmpeg.global.avformat.avformat_open_input
import org.bytedeco.ffmpeg.global.avutil.AVERROR_EAGAIN
import org.bytedeco.ffmpeg.global.avutil.AVERROR_EOF
import org.bytedeco.ffmpeg.global.avutil.AVMEDIA_TYPE_AUDIO
import org.bytedeco.ffmpeg.global.avutil.AV_CHANNEL_ORDER_UNSPEC
import org.bytedeco.ffmpeg.global.avutil.AV_LOG_QUIET
import org.bytedeco.ffmpeg.global.avutil.AV_NOPTS_VALUE
import org.bytedeco.ffmpeg.global.avutil.AV_SAMPLE_FMT_FLT
import org.bytedeco.ffmpeg.global.avutil.av_channel_layout_copy
import org.bytedeco.ffmpeg.global.avutil.av_channel_layout_default
import org.bytedeco.ffmpeg.global.avutil.av_channel_layout_uninit
import org.bytedeco.ffmpeg.global.avutil.av_frame_alloc
import org.bytedeco.ffmpeg.global.avutil.av_frame_free
import org.bytedeco.ffmpeg.global.avutil.av_frame_unref
import org.bytedeco.ffmpeg.global.avutil.av_log_set_level
import org.bytedeco.ffmpeg.global.avutil.av_make_q
import org.bytedeco.ffmpeg.global.avutil.av_rescale_q
import org.bytedeco.ffmpeg.global.swresample.swr_alloc
import org.bytedeco.ffmpeg.global.swresample.swr_alloc_set_opts2
import org.bytedeco.ffmpeg.global.swresample.swr_convert
import org.bytedeco.ffmpeg.global.swresample.swr_free
import org.bytedeco.ffmpeg.global.swresample.swr_get_out_samples
import org.bytedeco.ffmpeg.global.swresample.swr_init
import org.bytedeco.ffmpeg.swresample.SwrContext
import org.bytedeco.javacpp.BytePointer
import org.bytedeco.javacpp.FloatPointer
import org.bytedeco.javacpp.Loader
import org.bytedeco.javacpp.Pointer
import org.bytedeco.javacpp.PointerPointer
import java.io.Closeable
import java.io.File
import java.net.URI
import kotlin.math.abs
import kotlin.math.max

/**
 * Self-contained native FFmpeg audio decoder (via JavaCPP) that decodes local files
 * (MP3, M4A, AAC, FLAC, OGG, Opus, WAV, WebM, etc.) and HTTP/HTTPS streams to
 * 48 kHz interleaved float32 stereo PCM with sample-accurate seeking and WSOLA speed control.
 */
internal class FfmpegAudioDecoder private constructor(
    private var fmtCtx: AVFormatContext?,
    private var httpStream: HttpAudioStream?,
    private val audioStreamIndex: Int,
    private var codecCtx: AVCodecContext?,
    private var swrCtx: SwrContext?,
    private val outLayout: AVChannelLayout,
    private val inLayout: AVChannelLayout,
    val durationMs: Long,
) : Closeable {

    companion object {
        const val SAMPLE_RATE = 48_000
        const val CHANNELS = 2

        @Volatile
        private var initialized = false
        @Volatile
        private var initSucceeded = false

        @Synchronized
        fun ensureNativeLoaded(): Boolean {
            if (initialized) return initSucceeded
            initialized = true
            initSucceeded = try {
                Loader.load(org.bytedeco.ffmpeg.global.avutil::class.java)
                Loader.load(org.bytedeco.ffmpeg.global.avcodec::class.java)
                Loader.load(org.bytedeco.ffmpeg.global.avformat::class.java)
                Loader.load(org.bytedeco.ffmpeg.global.swresample::class.java)
                av_log_set_level(AV_LOG_QUIET)
                avformat_network_init()
                true
            } catch (_: Throwable) {
                false
            }
            return initSucceeded
        }

        fun open(uri: String, startPositionMs: Long = 0L): FfmpegAudioDecoder {
            if (!ensureNativeLoaded()) {
                throw IllegalStateException("Built-in audio decoder failed to load")
            }

            val isHttp = uri.startsWith("http://", ignoreCase = true) ||
                uri.startsWith("https://", ignoreCase = true)

            var http: HttpAudioStream? = null
            var fmt: AVFormatContext? = null
            var codecCtx: AVCodecContext? = null
            var swr: SwrContext? = null
            val outLayout = AVChannelLayout()
            val inLayout = AVChannelLayout()

            try {
                fmt = avformat_alloc_context()
                    ?: throw IllegalStateException("Failed to allocate AVFormatContext")

                val openTarget: String
                if (isHttp) {
                    http = HttpAudioStream(uri)
                    fmt.pb(http.avioContext)
                    openTarget = ""
                } else {
                    openTarget = resolveLocalPath(uri)
                }

                val openRes = avformat_open_input(fmt, openTarget, null, null)
                if (openRes < 0) {
                    // avformat_open_input frees fmt on failure
                    fmt = null
                    throw IllegalStateException("Could not open audio ($openRes)")
                }

                if (avformat_find_stream_info(fmt, null as PointerPointer<*>?) < 0) {
                    throw IllegalStateException("Could not read audio stream info")
                }

                val streamIdx = av_find_best_stream(
                    fmt,
                    AVMEDIA_TYPE_AUDIO,
                    -1,
                    -1,
                    null as PointerPointer<*>?,
                    0,
                )
                if (streamIdx < 0) {
                    throw IllegalStateException("No audio stream found")
                }

                val stream = fmt.streams(streamIdx)
                val codecId = stream.codecpar().codec_id()
                val decoder = avcodec_find_decoder(codecId)
                    ?: throw IllegalStateException("Unsupported audio codec ($codecId)")

                codecCtx = avcodec_alloc_context3(decoder)
                    ?: throw IllegalStateException("Failed to allocate AVCodecContext")

                if (avcodec_parameters_to_context(codecCtx, stream.codecpar()) < 0) {
                    throw IllegalStateException("Failed to copy codec parameters")
                }
                if (avcodec_open2(codecCtx, decoder, null as PointerPointer<*>?) < 0) {
                    throw IllegalStateException("Could not open audio codec")
                }

                av_channel_layout_default(outLayout, CHANNELS)
                if (codecCtx.ch_layout().order() != AV_CHANNEL_ORDER_UNSPEC && codecCtx.ch_layout().nb_channels() > 0) {
                    av_channel_layout_copy(inLayout, codecCtx.ch_layout())
                } else {
                    val ch = codecCtx.ch_layout().nb_channels().takeIf { it > 0 }
                        ?: stream.codecpar().ch_layout().nb_channels().coerceIn(1, 8)
                    av_channel_layout_default(inLayout, ch)
                }

                val inSampleRate = codecCtx.sample_rate().takeIf { it > 0 } ?: SAMPLE_RATE
                val inSampleFmt = codecCtx.sample_fmt()

                swr = swr_alloc()
                    ?: throw IllegalStateException("Failed to allocate audio resampler")
                val swrPtr = PointerPointer<SwrContext>(1)
                swrPtr.put(0, swr)
                val optsRes = swr_alloc_set_opts2(
                    swrPtr,
                    outLayout,
                    AV_SAMPLE_FMT_FLT,
                    SAMPLE_RATE,
                    inLayout,
                    inSampleFmt,
                    inSampleRate,
                    0,
                    null,
                )
                if (optsRes < 0) {
                    swrPtr.close()
                    throw IllegalStateException("Failed to configure audio resampler ($optsRes)")
                }
                swr = swrPtr.get(SwrContext::class.java, 0)
                swrPtr.close()
                if (swr == null || swr_init(swr) < 0) {
                    throw IllegalStateException("Failed to initialize audio resampler")
                }

                val timeBaseMs: AVRational = av_make_q(1, 1000)
                val streamDur = stream.duration()
                val durMs = when {
                    streamDur != AV_NOPTS_VALUE && streamDur > 0L ->
                        av_rescale_q(streamDur, stream.time_base(), timeBaseMs)
                    fmt.duration() != AV_NOPTS_VALUE && fmt.duration() > 0L ->
                        fmt.duration() / 1000L
                    else -> -1L
                }
                timeBaseMs.close()

                val dec = FfmpegAudioDecoder(
                    fmtCtx = fmt,
                    httpStream = http,
                    audioStreamIndex = streamIdx,
                    codecCtx = codecCtx,
                    swrCtx = swr,
                    outLayout = outLayout,
                    inLayout = inLayout,
                    durationMs = durMs,
                )
                if (startPositionMs > 0L) {
                    dec.seekTo(startPositionMs)
                }
                return dec
            } catch (t: Throwable) {
                try {
                    if (swr != null) swr_free(swr)
                } catch (_: Throwable) {
                }
                try {
                    if (codecCtx != null) avcodec_free_context(codecCtx)
                } catch (_: Throwable) {
                }
                try {
                    if (fmt != null) avformat_close_input(fmt)
                } catch (_: Throwable) {
                }
                try {
                    http?.close()
                } catch (_: Throwable) {
                }
                try {
                    av_channel_layout_uninit(outLayout)
                    outLayout.close()
                    av_channel_layout_uninit(inLayout)
                    inLayout.close()
                } catch (_: Throwable) {
                }
                throw t
            }
        }

        internal fun resolveLocalPath(uri: String): String {
            if (uri.startsWith("file:", ignoreCase = true)) {
                return try {
                    File(URI(uri)).absolutePath
                } catch (_: Throwable) {
                    uri.removePrefix("file:///").removePrefix("file:/")
                }
            }
            return uri
        }
    }

    private val packet: AVPacket = av_packet_alloc()
    private val frame: AVFrame = av_frame_alloc()
    private val timeBaseMs: AVRational = av_make_q(1, 1000)
    private val avTimeBase: AVRational = av_make_q(1, 1_000_000)

    private var resampleOutPtr = FloatPointer(4096L * CHANNELS)
    private var resampleOutCapacityFrames = 4096
    private var resampleFloatScratch = FloatArray(4096 * CHANNELS)

    private val wsola = WsolaTimeStretch(SAMPLE_RATE, CHANNELS)
    private val consumedOut = IntArray(1)

    @Volatile
    private var eofReached = false
    private var codecDrained = false
    private var swrDrained = false

    @Volatile
    private var decodedEndMs = 0.0
    @Volatile
    var currentPositionMs: Long = 0L
        private set

    @Volatile
    private var closed = false

    fun isEof(): Boolean = eofReached && wsola.bufferedInputFrames() == 0 && wsola.availableOutputFrames() == 0

    fun abort() {
        closed = true
        httpStream?.abort()
    }

    /** Returns false when FFmpeg could not seek (e.g. server without Range support); position is left unchanged. */
    fun seekTo(positionMs: Long): Boolean {
        if (closed) return false
        val fmt = fmtCtx ?: return false
        val cCtx = codecCtx ?: return false
        val swr = swrCtx ?: return false
        val clampedMs = positionMs.coerceAtLeast(0L)
        val stream = fmt.streams(audioStreamIndex)
        val targetTs = av_rescale_q(clampedMs * 1000L, avTimeBase, stream.time_base())
        if (av_seek_frame(fmt, audioStreamIndex, targetTs, AVSEEK_FLAG_BACKWARD) >= 0) {
            avcodec_flush_buffers(cCtx)
            swr_init(swr)
            wsola.reset()
            eofReached = false
            codecDrained = false
            swrDrained = false
            decodedEndMs = clampedMs.toDouble()
            currentPositionMs = clampedMs
            return true
        }
        return false
    }

    /**
     * Reads up to [maxFrames] stereo float32 frames at [speed] (0.75x..2.0x) into [dst].
     * Returns 0 only when EOF is reached and all buffered audio is drained.
     */
    fun readFrames(dst: FloatArray, maxFrames: Int, speed: Float): Int {
        if (closed) return 0
        val minNeededInput = if (speed in 0.995f..1.005f) maxFrames else maxFrames * 3 + 2400

        while (!eofReached && wsola.bufferedInputFrames() < minNeededInput && !closed) {
            decodeMore()
        }

        val produced = wsola.processAndRead(speed, eofReached, dst, maxFrames, consumedOut)
        val bufferedInputMs = (wsola.bufferedInputFrames() * 1000.0) / SAMPLE_RATE
        val bufferedOutputAsInputMs = (wsola.availableOutputFrames() * speed * 1000.0) / SAMPLE_RATE
        currentPositionMs = (decodedEndMs - bufferedInputMs - bufferedOutputAsInputMs)
            .toLong()
            .coerceAtLeast(0L)
        return produced
    }

    private fun decodeMore() {
        val fmt = fmtCtx ?: run { eofReached = true; return }
        val cCtx = codecCtx ?: run { eofReached = true; return }
        val swr = swrCtx ?: run { eofReached = true; return }

        while (!closed) {
            val recv = avcodec_receive_frame(cCtx, frame)
            if (recv == 0) {
                convertAndPushFrame(frame, fmt, swr)
                av_frame_unref(frame)
                return
            }
            if (recv == AVERROR_EOF()) {
                if (!swrDrained) {
                    flushResampler(swr)
                    swrDrained = true
                }
                eofReached = true
                return
            }
            if (recv != AVERROR_EAGAIN() && recv < 0) {
                eofReached = true
                return
            }

            // Need to feed another packet
            if (codecDrained) {
                eofReached = true
                return
            }

            var sentPacket = false
            while (!sentPacket && !closed) {
                val readRes = av_read_frame(fmt, packet)
                if (readRes == AVERROR_EOF()) {
                    avcodec_send_packet(cCtx, null)
                    codecDrained = true
                    sentPacket = true
                } else if (readRes < 0) {
                    avcodec_send_packet(cCtx, null)
                    codecDrained = true
                    sentPacket = true
                } else if (packet.stream_index() == audioStreamIndex) {
                    avcodec_send_packet(cCtx, packet)
                    av_packet_unref(packet)
                    sentPacket = true
                } else {
                    av_packet_unref(packet)
                }
            }
        }
    }

    private fun convertAndPushFrame(srcFrame: AVFrame, fmt: AVFormatContext, swr: SwrContext) {
        val outEstimate = swr_get_out_samples(swr, srcFrame.nb_samples())
        if (outEstimate <= 0) return
        ensureResampleCapacity(outEstimate)

        val outPtrs = PointerPointer<Pointer>(1)
        outPtrs.put(0, resampleOutPtr)
        val convertedFrames = swr_convert(
            swr,
            outPtrs,
            resampleOutCapacityFrames,
            srcFrame.extended_data(),
            srcFrame.nb_samples(),
        )
        outPtrs.close()
        if (convertedFrames <= 0) return

        val pts = srcFrame.best_effort_timestamp()
        if (pts != AV_NOPTS_VALUE) {
            val stream = fmt.streams(audioStreamIndex)
            val ptsMs = av_rescale_q(pts, stream.time_base(), timeBaseMs).toDouble()
            if (abs(ptsMs - decodedEndMs) > 250.0 || decodedEndMs == 0.0) {
                decodedEndMs = ptsMs
            }
        }

        val sampleCount = convertedFrames * CHANNELS
        if (resampleFloatScratch.size < sampleCount) {
            resampleFloatScratch = FloatArray(sampleCount)
        }
        resampleOutPtr.get(resampleFloatScratch, 0, sampleCount)
        wsola.pushInput(resampleFloatScratch, convertedFrames)
        decodedEndMs += (convertedFrames * 1000.0) / SAMPLE_RATE
    }

    private fun flushResampler(swr: SwrContext) {
        val outEstimate = swr_get_out_samples(swr, 0).coerceAtLeast(256)
        ensureResampleCapacity(outEstimate)
        val outPtrs = PointerPointer<Pointer>(1)
        outPtrs.put(0, resampleOutPtr)
        val converted = swr_convert(
            swr,
            outPtrs,
            resampleOutCapacityFrames,
            null as PointerPointer<*>?,
            0,
        )
        outPtrs.close()
        if (converted > 0) {
            val sampleCount = converted * CHANNELS
            if (resampleFloatScratch.size < sampleCount) {
                resampleFloatScratch = FloatArray(sampleCount)
            }
            resampleOutPtr.get(resampleFloatScratch, 0, sampleCount)
            wsola.pushInput(resampleFloatScratch, converted)
            decodedEndMs += (converted * 1000.0) / SAMPLE_RATE
        }
    }

    private fun ensureResampleCapacity(framesNeeded: Int) {
        if (framesNeeded > resampleOutCapacityFrames) {
            val nextCap = max(resampleOutCapacityFrames * 2, framesNeeded)
            resampleOutPtr.close()
            resampleOutPtr = FloatPointer(nextCap.toLong() * CHANNELS)
            resampleOutCapacityFrames = nextCap
        }
    }

    override fun close() {
        closed = true
        httpStream?.abort()
        try {
            av_packet_free(packet)
        } catch (_: Throwable) {
        }
        try {
            av_frame_free(frame)
        } catch (_: Throwable) {
        }
        try {
            timeBaseMs.close()
            avTimeBase.close()
        } catch (_: Throwable) {
        }
        try {
            resampleOutPtr.close()
        } catch (_: Throwable) {
        }
        try {
            swrCtx?.let { swr_free(it) }
        } catch (_: Throwable) {
        }
        swrCtx = null
        try {
            codecCtx?.let { avcodec_free_context(it) }
        } catch (_: Throwable) {
        }
        codecCtx = null
        try {
            fmtCtx?.let { avformat_close_input(it) }
        } catch (_: Throwable) {
        }
        fmtCtx = null
        try {
            httpStream?.close()
        } catch (_: Throwable) {
        }
        httpStream = null
        try {
            av_channel_layout_uninit(outLayout)
            outLayout.close()
            av_channel_layout_uninit(inLayout)
            inLayout.close()
        } catch (_: Throwable) {
        }
    }
}
