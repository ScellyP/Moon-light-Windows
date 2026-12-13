package com.scell.moonlight.desktop.downloader

import java.nio.file.Path
import java.nio.file.Paths

/**
 * Resolves Moonlight library root and tool directories (yt-dlp / ffmpeg) on Windows.
 */
object ToolPaths {
    fun defaultLibraryRoot(userHome: String = System.getProperty("user.home")): Path =
        Paths.get(userHome, "Music", "Moonlight")

    fun appDataBinDir(appData: String? = System.getenv("APPDATA"), userHome: String = System.getProperty("user.home")): Path {
        val base = if (!appData.isNullOrBlank()) Paths.get(appData) else Paths.get(userHome, "AppData", "Roaming")
        return base.resolve("Moonlight").resolve("bin")
    }

    fun libraryToolsDir(libraryRoot: Path): Path = libraryRoot.resolve("tools")
}
