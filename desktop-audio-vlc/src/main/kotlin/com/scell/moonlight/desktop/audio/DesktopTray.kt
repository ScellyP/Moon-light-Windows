package com.scell.moonlight.desktop.audio

import com.scell.moonlight.model.Track
import java.awt.Image
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.TrayIcon
import javax.imageio.ImageIO

/**
 * Windows System Tray icon and playback quick controls.
 */
class DesktopTray(
    private val iconImage: Image?,
    private val onShowWindow: () -> Unit,
    private val onPlayPause: () -> Unit,
    private val onNext: () -> Unit,
    private val onPrevious: () -> Unit,
    private val onExit: () -> Unit,
) {
    private var trayIcon: TrayIcon? = null
    private var playPauseItem: MenuItem? = null

    fun install(): Boolean {
        if (!SystemTray.isSupported() || trayIcon != null || iconImage == null) return false
        return try {
            val menu = PopupMenu()
            val show = MenuItem("Show Moonlight").apply { addActionListener { onShowWindow() } }
            val playPause = MenuItem("Play / Pause").apply { addActionListener { onPlayPause() } }
            val prev = MenuItem("Previous").apply { addActionListener { onPrevious() } }
            val next = MenuItem("Next").apply { addActionListener { onNext() } }
            val exit = MenuItem("Exit").apply { addActionListener { onExit() } }

            menu.add(show)
            menu.addSeparator()
            menu.add(playPause)
            menu.add(prev)
            menu.add(next)
            menu.addSeparator()
            menu.add(exit)

            val icon = TrayIcon(iconImage, "Moonlight", menu).apply {
                isImageAutoSize = true
                addActionListener { onShowWindow() }
            }
            SystemTray.getSystemTray().add(icon)
            playPauseItem = playPause
            trayIcon = icon
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun updateNowPlaying(track: Track?, isPlaying: Boolean) {
        val icon = trayIcon ?: return
        icon.toolTip = if (track == null) {
            "Moonlight"
        } else {
            val artist = track.artist.ifBlank { "Moonlight" }
            "${track.title} — $artist".take(120)
        }
        playPauseItem?.label = if (isPlaying) "Pause" else "Play"
    }

    fun showNotification(title: String, message: String) {
        try {
            trayIcon?.displayMessage(title, message, TrayIcon.MessageType.INFO)
        } catch (_: Throwable) {
        }
    }

    fun uninstall() {
        val icon = trayIcon ?: return
        trayIcon = null
        try {
            SystemTray.getSystemTray().remove(icon)
        } catch (_: Throwable) {
        }
    }

    companion object {
        fun loadResourceImage(resourcePath: String): Image? = try {
            Thread.currentThread().contextClassLoader.getResourceAsStream(resourcePath)?.use {
                ImageIO.read(it)
            }
        } catch (_: Throwable) {
            null
        }
    }
}
