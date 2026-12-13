package com.scell.moonlight.library

import com.scell.moonlight.model.AppSettings
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Mirrors portable AppSettings & followed podcast channel subscriptions to/from
 * <libraryRoot>/compose-settings.json using the exact Moonlight Android SettingsBackup schema.
 */
object SettingsMirror {
    const val FILE_NAME = "compose-settings.json"
    private const val VERSION = 1

    private val PRIVATE_PATTERNS = listOf("syncytm", "cookie", "token", "account", "login", "signin")

    data class ChannelEntry(
        val id: String,
        val name: String,
        val auto: Boolean = false,
        val wifi: Boolean = true,
        val keep: Int = 0,
        val speed: Double = 1.0,
    )

    data class Snapshot(
        val updated: AppSettings,
        val channels: List<ChannelEntry>,
    )

    fun isPrivateKey(key: String): Boolean {
        val k = key.lowercase(Locale.ROOT)
        return PRIVATE_PATTERNS.any { k.contains(it) }
    }

    fun write(libraryRoot: File, settings: AppSettings, channels: List<ChannelEntry> = emptyList()): File? {
        return try {
            libraryRoot.mkdirs()
            val arr = JSONArray()
            fun putBool(k: String, v: Boolean) {
                if (!isPrivateKey(k)) arr.put(JSONObject().put("k", k).put("t", "b").put("v", v))
            }
            fun putInt(k: String, v: Int) {
                if (!isPrivateKey(k)) arr.put(JSONObject().put("k", k).put("t", "i").put("v", v))
            }
            fun putStr(k: String, v: String) {
                if (!isPrivateKey(k)) arr.put(JSONObject().put("k", k).put("t", "s").put("v", v))
            }

            putStr("userName", settings.userName)
            putBool("lightMode", settings.lightMode)
            putBool("coverTint", settings.coverTint)
            putInt("accentColor", settings.accentColor)
            putBool("starPattern", settings.starPattern != "off")
            putStr("desktopStarPattern", settings.starPattern)
            putBool("animatedSky", settings.animatedSky)
            putBool("randomComets", settings.randomComets)
            putInt("crossfadeSeconds", settings.crossfadeSeconds)
            putStr("gainMode", settings.gainMode)
            putStr("loudLevel", settings.loudLevel)
            putBool("preventClipping", settings.preventClipping)
            putBool("autoAnalyse", settings.autoAnalyse)
            putBool("writeLoudnessTags", settings.writeLoudnessTags)
            putBool("pauseAtZeroVolume", settings.pauseAtZeroVolume)
            putBool("keepChapterSource", settings.keepChapterSource)
            putStr("shareMode", settings.shareMode)
            putBool("downloadInDock", settings.downloadInDock)
            putInt("podcastShown", if (settings.podcastShown) 1 else 0)

            val chArr = JSONArray()
            for (ch in channels) {
                if (ch.id.isBlank()) continue
                chArr.put(
                    JSONObject()
                        .put("id", ch.id)
                        .put("name", ch.name)
                        .put("auto", ch.auto)
                        .put("wifi", ch.wifi)
                        .put("keep", ch.keep)
                        .put("speed", ch.speed),
                )
            }

            val root = JSONObject()
                .put("app", "Moonlight")
                .put("version", VERSION)
                .put("settings", arr)
                .put("channels", chArr)

            val target = File(libraryRoot, FILE_NAME)
            val tmp = File(libraryRoot, ".$FILE_NAME.part")
            tmp.writeText(root.toString(2), Charsets.UTF_8)
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            target
        } catch (_: Exception) {
            null
        }
    }

    fun read(libraryRoot: File, base: AppSettings): Snapshot? {
        val file = File(libraryRoot, FILE_NAME)
        if (!file.isFile || file.length() <= 0L) return null
        return try {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            var cur = base
            val arr = root.optJSONArray("settings") ?: JSONArray()
            val byKey = HashMap<String, Pair<String, Any?>>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val k = obj.optString("k")
                if (k.isBlank() || isPrivateKey(k)) continue
                byKey[k] = obj.optString("t") to obj.opt("v")
            }

            fun boolVal(k: String, default: Boolean): Boolean {
                val (_, v) = byKey[k] ?: return default
                return when (v) {
                    is Boolean -> v
                    is Number -> v.toInt() != 0
                    is String -> v.equals("true", true)
                    else -> default
                }
            }

            fun intVal(k: String, default: Int): Int {
                val (_, v) = byKey[k] ?: return default
                return when (v) {
                    is Number -> v.toInt()
                    is String -> v.toIntOrNull() ?: default
                    else -> default
                }
            }

            fun strVal(k: String, default: String): String {
                val (_, v) = byKey[k] ?: return default
                return v?.toString()?.takeIf { it != "null" } ?: default
            }

            val desktopPattern = byKey["desktopStarPattern"]?.second?.toString()
            val resolvedPattern = when {
                !desktopPattern.isNullOrBlank() -> desktopPattern
                byKey.containsKey("starPattern") -> if (boolVal("starPattern", false)) "stars" else "off"
                else -> cur.starPattern
            }

            val podVal = if (byKey.containsKey("podcastShown")) {
                val raw = byKey["podcastShown"]?.second
                when (raw) {
                    is Boolean -> raw
                    is Number -> raw.toInt() > 0
                    else -> cur.podcastShown
                }
            } else {
                cur.podcastShown
            }

            cur = cur.copy(
                userName = strVal("userName", cur.userName).take(16),
                lightMode = boolVal("lightMode", cur.lightMode),
                coverTint = boolVal("coverTint", cur.coverTint),
                accentColor = intVal("accentColor", cur.accentColor),
                starPattern = resolvedPattern,
                animatedSky = boolVal("animatedSky", cur.animatedSky),
                randomComets = boolVal("randomComets", cur.randomComets),
                crossfadeSeconds = intVal("crossfadeSeconds", cur.crossfadeSeconds).coerceIn(0, 12),
                gainMode = strVal("gainMode", cur.gainMode).let { if (it in setOf("off", "track", "album")) it else "off" },
                loudLevel = strVal("loudLevel", cur.loudLevel).let { if (it in setOf("quiet", "normal", "loud")) it else "normal" },
                preventClipping = boolVal("preventClipping", cur.preventClipping),
                autoAnalyse = boolVal("autoAnalyse", cur.autoAnalyse),
                writeLoudnessTags = boolVal("writeLoudnessTags", cur.writeLoudnessTags),
                pauseAtZeroVolume = boolVal("pauseAtZeroVolume", cur.pauseAtZeroVolume),
                keepChapterSource = boolVal("keepChapterSource", cur.keepChapterSource),
                shareMode = strVal("shareMode", cur.shareMode),
                downloadInDock = boolVal("downloadInDock", cur.downloadInDock),
                podcastShown = podVal,
            )

            val chArr = root.optJSONArray("channels") ?: JSONArray()
            val channels = ArrayList<ChannelEntry>()
            for (i in 0 until chArr.length()) {
                val c = chArr.optJSONObject(i) ?: continue
                val id = c.optString("id").trim()
                if (id.isEmpty()) continue
                channels.add(
                    ChannelEntry(
                        id = id,
                        name = c.optString("name", id),
                        auto = c.optBoolean("auto", false),
                        wifi = c.optBoolean("wifi", true),
                        keep = c.optInt("keep", 0).coerceAtLeast(0),
                        speed = c.optDouble("speed", 1.0).coerceIn(0.75, 2.0),
                    ),
                )
            }
            Snapshot(cur, channels)
        } catch (_: Exception) {
            null
        }
    }
}
