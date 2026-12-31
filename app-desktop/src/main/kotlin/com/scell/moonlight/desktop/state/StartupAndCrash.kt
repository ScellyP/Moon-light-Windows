package com.scell.moonlight.desktop.state

import org.json.JSONObject
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

object AppVersion {
    const val CURRENT = "2.01.09"
}

/**
 * Persists uncaught exception traces in %APPDATA%\Moonlight\last_crash.txt
 * and surfaces them on the next launch (matching Android CrashReporter.kt).
 */
object CrashReporter {
    private const val CRASH_FILE = "last_crash.txt"

    fun crashFile(appDataDir: File = SettingsStore.appDataDir()): File = File(appDataDir, CRASH_FILE)

    fun install(appDataDir: File = SettingsStore.appDataDir()) {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                appDataDir.mkdirs()
                crashFile(appDataDir).writeText(
                    "Thread: ${thread.name}\n\n${sw}",
                    Charsets.UTF_8,
                )
            } catch (_: Throwable) {
            }
            prev?.uncaughtException(thread, throwable)
        }
    }

    fun readPendingCrash(appDataDir: File = SettingsStore.appDataDir()): String? {
        val f = crashFile(appDataDir)
        if (!f.isFile || f.length() <= 0L) return null
        return try {
            f.readText(Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    fun clearPendingCrash(appDataDir: File = SettingsStore.appDataDir()) {
        try {
            crashFile(appDataDir).delete()
        } catch (_: Exception) {
        }
    }
}

/**
 * Tracks first-launch welcome name prompt and upgrade What's New dialog state
 * in %APPDATA%\Moonlight\startup.json.
 */
class StartupPreferences(private val file: File = File(SettingsStore.appDataDir(), "startup.json")) {
    data class State(
        val welcomeDone: Boolean = false,
        val whatsNewSeen: String? = null,
    )

    fun load(): State {
        if (!file.isFile) return State()
        return try {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            State(
                welcomeDone = obj.optBoolean("welcomeDone", false),
                whatsNewSeen = obj.optString("whatsNewSeen").ifBlank { null },
            )
        } catch (_: Exception) {
            State()
        }
    }

    fun save(state: State) {
        try {
            file.parentFile?.mkdirs()
            val obj = JSONObject()
                .put("welcomeDone", state.welcomeDone)
                .put("whatsNewSeen", state.whatsNewSeen ?: "")
            file.writeText(obj.toString(2), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }
}

/**
 * Parses bundled whats-new.txt lines (# Heading, - / * bullet item, plain paragraph).
 */
object WhatsNewParser {
    sealed class Line {
        data class Heading(val text: String) : Line()
        data class Bullet(val text: String) : Line()
        data class Paragraph(val text: String) : Line()
    }

    fun parse(raw: String): List<Line> {
        val out = ArrayList<Line>()
        for (line in raw.lines()) {
            val t = line.trim()
            if (t.isEmpty() || t.startsWith("//")) continue
            when {
                t.startsWith("#") -> out.add(Line.Heading(t.trimStart('#', ' ')))
                t.startsWith("- ") || t.startsWith("• ") -> out.add(Line.Bullet(t.drop(2).trim()))
                else -> out.add(Line.Paragraph(t))
            }
        }
        return out
    }

    fun loadBundled(): List<Line> {
        val text = Thread.currentThread().contextClassLoader
            .getResourceAsStream("whats-new.txt")
            ?.use { it.bufferedReader(Charsets.UTF_8).readText() }
            ?: return emptyList()
        return parse(text)
    }
}
