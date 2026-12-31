package com.scell.moonlight.desktop.state

import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.StandardOpenOption
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Ensures only one Moonlight desktop window runs per user profile.
 * Uses an OS-released [FileLock] on `moonlight.lock` plus a loopback socket
 * so launching a second instance focuses the existing window and exits cleanly.
 */
class SingleInstanceGuard private constructor(
    private val lockChannel: FileChannel,
    private val lock: FileLock,
    private val portFile: File,
    private val serverSocket: ServerSocket,
) : Closeable {
    private val closed = AtomicBoolean(false)
    @Volatile private var onActivate: () -> Unit = {}

    init {
        Thread({
            while (!closed.get()) {
                try {
                    serverSocket.accept().use { client ->
                        client.soTimeout = 500
                        val msg = client.getInputStream().bufferedReader(Charsets.UTF_8).readLine()
                        if (msg == CMD_SHOW) {
                            onActivate()
                        }
                    }
                } catch (_: Exception) {
                    if (closed.get()) break
                }
            }
        }, "moonlight-single-instance").apply {
            isDaemon = true
            start()
        }
    }

    fun setOnActivate(callback: () -> Unit) {
        onActivate = callback
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try { serverSocket.close() } catch (_: Exception) {}
        try { if (portFile.exists()) portFile.delete() } catch (_: Exception) {}
        try { if (lock.isValid) lock.release() } catch (_: Exception) {}
        try { lockChannel.close() } catch (_: Exception) {}
    }

    companion object {
        private const val CMD_SHOW = "SHOW"

        /**
         * Attempts to become the primary instance.
         * Returns a [SingleInstanceGuard] if acquired, or `null` if another instance
         * is already running (after signaling it to focus its window).
         */
        fun acquire(appDataDir: File = SettingsStore.appDataDir()): SingleInstanceGuard? {
            appDataDir.mkdirs()
            val lockFile = File(appDataDir, "moonlight.lock")
            val portFile = File(appDataDir, "moonlight.port")

            val channel = try {
                FileChannel.open(
                    lockFile.toPath(),
                    StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE,
                )
            } catch (_: Exception) {
                return null
            }

            val lock = try {
                channel.tryLock()
            } catch (_: OverlappingFileLockException) {
                null
            } catch (_: Exception) {
                null
            }

            if (lock == null) {
                try { channel.close() } catch (_: Exception) {}
                signalExistingInstance(portFile)
                return null
            }

            return try {
                val server = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
                portFile.writeText(server.localPort.toString(), Charsets.UTF_8)
                SingleInstanceGuard(channel, lock, portFile, server)
            } catch (_: Exception) {
                try { if (lock.isValid) lock.release() } catch (_: Exception) {}
                try { channel.close() } catch (_: Exception) {}
                null
            }
        }

        private fun signalExistingInstance(portFile: File) {
            val port = try {
                portFile.readText(Charsets.UTF_8).trim().toIntOrNull()
            } catch (_: Exception) {
                null
            } ?: return
            if (port !in 1..65535) return
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 500)
                    socket.getOutputStream().write("$CMD_SHOW\n".toByteArray(Charsets.UTF_8))
                    socket.getOutputStream().flush()
                }
            } catch (_: Exception) {
            }
        }
    }
}
