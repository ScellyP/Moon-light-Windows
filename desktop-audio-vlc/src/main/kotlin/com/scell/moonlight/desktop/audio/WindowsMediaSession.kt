package com.scell.moonlight.desktop.audio

import com.scell.moonlight.audio.MediaSessionBridge
import com.scell.moonlight.model.Track
import com.sun.jna.Native
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinUser
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Windows hardware media-key bridge via Win32 RegisterHotKey (JNA User32).
 * Captures Play/Pause, Next, Previous, and Stop keys and dispatches to PlaybackController.
 */
class WindowsMediaSession : MediaSessionBridge {

    companion object {
        private const val HOTKEY_PLAY_PAUSE = 1
        private const val HOTKEY_NEXT = 2
        private const val HOTKEY_PREV = 3
        private const val HOTKEY_STOP = 4

        private const val VK_MEDIA_NEXT_TRACK = 0xB0
        private const val VK_MEDIA_PREV_TRACK = 0xB1
        private const val VK_MEDIA_STOP = 0xB2
        private const val VK_MEDIA_PLAY_PAUSE = 0xB3
        private const val MOD_NOREPEAT = 0x4000
    }

    @Volatile private var onPlayPause: () -> Unit = {}
    @Volatile private var onNext: () -> Unit = {}
    @Volatile private var onPrevious: () -> Unit = {}
    @Volatile private var onStop: () -> Unit = {}

    @Volatile var currentTrack: Track? = null
        private set
    @Volatile var currentArtBytes: ByteArray? = null
        private set
    @Volatile var isPlaying: Boolean = false
        private set

    private val running = AtomicBoolean(false)
    @Volatile private var threadId: Int = 0
    private var pumpThread: Thread? = null

    fun startHotkeys(): Boolean {
        val isWindows = System.getProperty("os.name", "").contains("Windows", ignoreCase = true)
        if (!isWindows || !running.compareAndSet(false, true)) return false

        pumpThread = thread(isDaemon = true, name = "moonlight-win32-mediakeys") {
            val u32 = try {
                User32.INSTANCE
            } catch (_: Throwable) {
                running.set(false)
                return@thread
            }
            threadId = Kernel32.INSTANCE.GetCurrentThreadId()
            val registered = ArrayList<Int>()
            fun reg(id: Int, vk: Int) {
                if (u32.RegisterHotKey(null, id, MOD_NOREPEAT, vk)) registered.add(id)
            }
            reg(HOTKEY_PLAY_PAUSE, VK_MEDIA_PLAY_PAUSE)
            reg(HOTKEY_NEXT, VK_MEDIA_NEXT_TRACK)
            reg(HOTKEY_PREV, VK_MEDIA_PREV_TRACK)
            reg(HOTKEY_STOP, VK_MEDIA_STOP)

            val msg = WinUser.MSG()
            while (running.get()) {
                val res = u32.GetMessage(msg, null, 0, 0)
                if (res <= 0) break
                if (msg.message == WinUser.WM_HOTKEY) {
                    when (msg.wParam.toInt()) {
                        HOTKEY_PLAY_PAUSE -> onPlayPause()
                        HOTKEY_NEXT -> onNext()
                        HOTKEY_PREV -> onPrevious()
                        HOTKEY_STOP -> onStop()
                    }
                }
            }
            for (id in registered) {
                try {
                    u32.UnregisterHotKey(null, id)
                } catch (_: Throwable) {
                }
            }
        }
        return true
    }

    override fun setCallbacks(
        onPlayPause: () -> Unit,
        onNext: () -> Unit,
        onPrevious: () -> Unit,
        onStop: () -> Unit,
    ) {
        this.onPlayPause = onPlayPause
        this.onNext = onNext
        this.onPrevious = onPrevious
        this.onStop = onStop
    }

    override fun updateMetadata(track: Track?, artBytes: ByteArray?) {
        currentTrack = track
        currentArtBytes = artBytes
    }

    override fun updatePlaybackState(isPlaying: Boolean, positionMs: Long, durationMs: Long) {
        this.isPlaying = isPlaying
    }

    override fun release() {
        if (!running.compareAndSet(true, false)) return
        val tid = threadId
        if (tid != 0) {
            try {
                User32.INSTANCE.PostThreadMessage(tid, WinUser.WM_QUIT, null, null)
            } catch (_: Throwable) {
            }
        }
        try {
            pumpThread?.join(500L)
        } catch (_: InterruptedException) {
        }
        pumpThread = null
    }
}
