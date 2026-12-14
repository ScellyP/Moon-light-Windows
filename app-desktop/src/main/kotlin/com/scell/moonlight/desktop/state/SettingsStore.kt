package com.scell.moonlight.desktop.state

import com.scell.moonlight.desktop.downloader.ToolPaths
import com.scell.moonlight.model.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File

/**
 * Atomic JSON persistence for desktop [AppSettings] in %APPDATA%\Moonlight\settings.json.
 */
class SettingsStore(private val file: File = defaultSettingsFile()) {

    companion object {
        fun appDataDir(
            appData: String? = System.getenv("APPDATA"),
            userHome: String = System.getProperty("user.home"),
        ): File {
            val base = if (!appData.isNullOrBlank()) File(appData) else File(userHome, "AppData/Roaming")
            return File(base, "Moonlight")
        }

        fun defaultSettingsFile(): File = File(appDataDir(), "settings.json")
    }

    private val _settings = MutableStateFlow(loadFromDisk())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    val current: AppSettings get() = _settings.value

    @Synchronized
    fun update(transform: (AppSettings) -> AppSettings): AppSettings {
        val next = transform(_settings.value)
        _settings.value = next
        saveToDisk(next)
        return next
    }

    private fun loadFromDisk(): AppSettings {
        val defaultRoot = ToolPaths.defaultLibraryRoot().toString()
        val obj = parse(file) ?: parse(File(file.path + ".bak")) ?: return AppSettings(libraryRoot = defaultRoot)
        val version = obj.optInt("v", 1)
        val migratedCoverTint = if (version < 2) true else obj.optBoolean("coverTint", true)
        return AppSettings(
            libraryRoot = obj.optString("libraryRoot").ifBlank { defaultRoot },
            userName = obj.optString("userName", ""),
            lightMode = obj.optBoolean("lightMode", false),
            coverTint = migratedCoverTint,
            accentColor = obj.optInt("accentColor", 0),
            starPattern = obj.optString("starPattern", "off"),
            animatedSky = obj.optBoolean("animatedSky", false),
            randomComets = obj.optBoolean("randomComets", false),
            crossfadeSeconds = obj.optInt("crossfadeSeconds", 0).coerceIn(0, 12),
            gainMode = obj.optString("gainMode", "off"),
            loudLevel = obj.optString("loudLevel", "normal"),
            preventClipping = obj.optBoolean("preventClipping", true),
            autoAnalyse = obj.optBoolean("autoAnalyse", true),
            writeLoudnessTags = obj.optBoolean("writeLoudnessTags", false),
            pauseAtZeroVolume = obj.optBoolean("pauseAtZeroVolume", false),
            keepChapterSource = obj.optBoolean("keepChapterSource", true),
            shareMode = obj.optString("shareMode", "file"),
            downloadInDock = obj.optBoolean("downloadInDock", true),
            podcastShown = obj.optBoolean("podcastShown", true),
            syncYtm = obj.optBoolean("syncYtm", false),
            lanSyncEnabled = obj.optBoolean("lanSyncEnabled", false),
            lanSyncPort = obj.optInt("lanSyncPort", 28443).coerceIn(1024, 65535),
            downloaderEnabled = obj.optBoolean("downloaderEnabled", false),
        )
    }

    private fun saveToDisk(s: AppSettings) {
        try {
            file.parentFile?.mkdirs()
            if (file.isFile && parse(file) != null) {
                file.copyTo(File(file.path + ".bak"), overwrite = true)
            }
            val obj = JSONObject()
                .put("v", 2)
                .put("libraryRoot", s.libraryRoot)
                .put("userName", s.userName)
                .put("lightMode", s.lightMode)
                .put("coverTint", s.coverTint)
                .put("accentColor", s.accentColor)
                .put("starPattern", s.starPattern)
                .put("animatedSky", s.animatedSky)
                .put("randomComets", s.randomComets)
                .put("crossfadeSeconds", s.crossfadeSeconds)
                .put("gainMode", s.gainMode)
                .put("loudLevel", s.loudLevel)
                .put("preventClipping", s.preventClipping)
                .put("autoAnalyse", s.autoAnalyse)
                .put("writeLoudnessTags", s.writeLoudnessTags)
                .put("pauseAtZeroVolume", s.pauseAtZeroVolume)
                .put("keepChapterSource", s.keepChapterSource)
                .put("shareMode", s.shareMode)
                .put("downloadInDock", s.downloadInDock)
                .put("podcastShown", s.podcastShown)
                .put("syncYtm", s.syncYtm)
                .put("lanSyncEnabled", s.lanSyncEnabled)
                .put("lanSyncPort", s.lanSyncPort)
                .put("downloaderEnabled", s.downloaderEnabled)
            val text = obj.toString(2)
            val tmp = File(file.path + ".tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Exception) {
        }
    }

    private fun parse(f: File): JSONObject? = try {
        if (f.isFile && f.length() in 1L..1_000_000L) JSONObject(f.readText(Charsets.UTF_8)) else null
    } catch (_: Exception) {
        null
    }
}
