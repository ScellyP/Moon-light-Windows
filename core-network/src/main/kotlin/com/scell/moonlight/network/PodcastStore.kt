package com.scell.moonlight.network

import com.scell.moonlight.model.SongNames
import com.scell.moonlight.model.Track
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Persists followed YouTube podcast channels, episode download/playback states,
 * retention policies, and listened stacks in %APPDATA%\Moonlight\podcasts.json
 * (matching Android's Podcasts.kt and PodcastHub.kt).
 */
class PodcastStore(
    private val stateFile: File,
    private val podcastsRootDir: File,
) {
    companion object {
        const val MAX_CHANNELS = 10
        const val MAX_EPISODES = 30
        const val SEED_EPISODES = 10
        const val MAX_SEEN = 150
        const val STACK_LIMIT = 60
        const val MAX_LENGTH_FETCH = 4
        const val MAX_LENGTH_TRIES = 3
    }

    data class Episode(
        val videoId: String,
        val title: String,
        val publishedMs: Long,
        val state: String = "idle", // idle | new | queued | downloading | done | failed
        val tries: Int = 0,
        val message: String = "",
        val path: String = "",
        val durationSec: Int = 0,
        val lengthTries: Int = 0,
        val positionSec: Int = 0,
        val finished: Boolean = false,
        val waiting: Boolean = false,
    )

    data class Channel(
        val id: String,
        val name: String,
        val icon: String = "",
        val notify: Boolean = false,
        val auto: Boolean = false,
        val wifiOnly: Boolean = true,
        val keep: Int = 0,
        val speed: Double = 1.0,
        val addedAt: Long = System.currentTimeMillis(),
        val checkedAt: Long = 0L,
        val seen: List<String> = emptyList(),
        val episodes: List<Episode> = emptyList(),
        val listened: List<String> = emptyList(),
    )

    private val _channels = MutableStateFlow<List<Channel>>(loadFromDisk())
    val channels: StateFlow<List<Channel>> = _channels.asStateFlow()

    @Synchronized
    fun addChannel(rawInput: String): Result<Channel> {
        val current = _channels.value
        if (current.size >= MAX_CHANNELS) {
            return Result.failure(IllegalStateException("You can follow up to $MAX_CHANNELS channels."))
        }
        val cid = resolveChannelId(rawInput)
            ?: return Result.failure(IllegalArgumentException("Could not find a YouTube channel from that link or @handle."))
        if (current.any { it.id == cid }) {
            return Result.failure(IllegalStateException("Already following this channel."))
        }

        val fetched = PodcastFeed.fetchEntries(cid)
            ?: return Result.failure(IllegalStateException("Could not load channel feed."))
        val (feedTitle, entries) = fetched
        val pageHtml = PodcastFeed.httpGet("https://www.youtube.com/channel/$cid", page = true)
        val iconUrl = pageHtml?.let { PodcastFeed.avatarFromPage(it) }.orEmpty()
        val channelName = feedTitle.ifBlank { cid }

        val seed = entries.take(SEED_EPISODES).map { e ->
            Episode(videoId = e.videoId, title = e.title, publishedMs = e.publishedMs, state = "idle")
        }
        val seen = entries.map { it.videoId }.takeLast(MAX_SEEN)
        val ch = Channel(
            id = cid,
            name = channelName,
            icon = iconUrl,
            checkedAt = System.currentTimeMillis(),
            seen = seen,
            episodes = seed,
        )
        updateChannels(listOf(ch) + current)
        return Result.success(ch)
    }

    @Synchronized
    fun removeChannel(channelId: String) {
        updateChannels(_channels.value.filterNot { it.id == channelId })
    }

    @Synchronized
    fun updateChannelOptions(
        channelId: String,
        auto: Boolean? = null,
        keep: Int? = null,
        speed: Double? = null,
        notify: Boolean? = null,
    ) {
        val next = _channels.value.map { ch ->
            if (ch.id != channelId) ch
            else ch.copy(
                auto = auto ?: ch.auto,
                keep = keep?.coerceIn(0, 50) ?: ch.keep,
                speed = speed?.coerceIn(0.5, 3.0) ?: ch.speed,
                notify = notify ?: ch.notify,
            )
        }
        updateChannels(next)
        if (keep != null) applyKeep(channelId)
    }

    fun channelDir(channelName: String): File {
        val folder = SongNames.cleanFolder(channelName).ifBlank { "Podcast" }
        return File(podcastsRootDir, folder)
    }

    /** Refreshes all followed channels and returns newly discovered episodes per channel. */
    fun refreshAll(): Map<Channel, List<Episode>> {
        val newlyFound = LinkedHashMap<Channel, List<Episode>>()
        val updated = _channels.value.map { ch ->
            val fetched = PodcastFeed.fetchEntries(ch.id) ?: return@map ch
            val seenSet = ch.seen.toHashSet()
            val byVid = ch.episodes.associateBy { it.videoId }.toMutableMap()
            val fresh = ArrayList<Episode>()
            for (e in fetched.second) {
                if (e.videoId !in seenSet && e.videoId !in byVid) {
                    val ep = Episode(videoId = e.videoId, title = e.title, publishedMs = e.publishedMs, state = "new")
                    byVid[e.videoId] = ep
                    fresh.add(ep)
                }
            }
            if (fresh.isNotEmpty()) newlyFound[ch] = fresh
            val mergedEps = byVid.values.sortedByDescending { it.publishedMs }.take(MAX_EPISODES)
            val mergedSeen = (ch.seen + fetched.second.map { it.videoId }).distinct().takeLast(MAX_SEEN)
            val filledEps = fillLengths(mergedEps)
            ch.copy(
                name = fetched.first.ifBlank { ch.name },
                checkedAt = System.currentTimeMillis(),
                seen = mergedSeen,
                episodes = filledEps,
            )
        }
        updateChannels(updated)
        updated.forEach { applyKeep(it.id) }
        return newlyFound
    }

    private fun fillLengths(episodes: List<Episode>): List<Episode> {
        var fetched = 0
        return episodes.map { ep ->
            if (ep.durationSec > 0 || ep.lengthTries >= MAX_LENGTH_TRIES || fetched >= MAX_LENGTH_FETCH) {
                ep
            } else {
                fetched++
                val html = PodcastFeed.httpGet("https://www.youtube.com/watch?v=${ep.videoId}", page = true)
                val sec = html?.let { PodcastFeed.lengthFromWatchHtml(it) }
                if (sec != null) ep.copy(durationSec = sec) else ep.copy(lengthTries = ep.lengthTries + 1)
            }
        }
    }

    @Synchronized
    fun setEpisodeState(
        channelId: String,
        videoId: String,
        state: String,
        path: String? = null,
        message: String? = null,
        incrementTries: Boolean = false,
    ) {
        val next = _channels.value.map { ch ->
            if (ch.id != channelId) ch
            else ch.copy(
                episodes = ch.episodes.map { ep ->
                    if (ep.videoId != videoId) ep
                    else ep.copy(
                        state = state,
                        path = path ?: ep.path,
                        message = (message ?: ep.message).take(160),
                        tries = if (incrementTries) ep.tries + 1 else ep.tries,
                    )
                },
            )
        }
        updateChannels(next)
    }

    @Synchronized
    fun saveProgress(trackId: String, positionSec: Int, durationSec: Int) {
        val next = _channels.value.map { ch ->
            var changed = false
            val eps = ch.episodes.map { ep ->
                if (ep.path == trackId || "yt:${ep.videoId}" == trackId) {
                    changed = true
                    val dur = if (durationSec > 0) durationSec else ep.durationSec
                    val resetPos = if (dur > 0 && positionSec >= dur - 5) 0 else positionSec.coerceAtLeast(0)
                    ep.copy(positionSec = resetPos, durationSec = dur)
                } else {
                    ep
                }
            }
            if (changed) ch.copy(episodes = eps) else ch
        }
        updateChannels(next)
    }

    @Synchronized
    fun markFinished(trackId: String) {
        var targetChannelId: String? = null
        val next = _channels.value.map { ch ->
            var changed = false
            val newListened = ch.listened.toMutableList()
            val eps = ch.episodes.map { ep ->
                if (ep.path == trackId || "yt:${ep.videoId}" == trackId) {
                    changed = true
                    targetChannelId = ch.id
                    if (ep.videoId !in newListened) newListened.add(ep.videoId)
                    ep.copy(finished = true, positionSec = 0)
                } else {
                    ep
                }
            }
            if (changed) ch.copy(episodes = eps, listened = newListened.takeLast(STACK_LIMIT)) else ch
        }
        updateChannels(next)
        targetChannelId?.let { applyKeep(it) }
    }

    @Synchronized
    fun toggleListened(channelId: String, videoId: String): Boolean {
        var nowListened = false
        val next = _channels.value.map { ch ->
            if (ch.id != channelId) ch
            else {
                val list = ch.listened.toMutableList()
                if (videoId in list) {
                    list.remove(videoId)
                    nowListened = false
                } else {
                    list.add(videoId)
                    nowListened = true
                }
                ch.copy(
                    listened = list.takeLast(STACK_LIMIT),
                    episodes = ch.episodes.map { ep ->
                        if (ep.videoId == videoId) ep.copy(finished = nowListened) else ep
                    },
                )
            }
        }
        updateChannels(next)
        return nowListened
    }

    @Synchronized
    fun applyKeep(channelId: String) {
        val ch = _channels.value.firstOrNull { it.id == channelId } ?: return
        if (ch.keep <= 0) return
        val refs = ch.episodes.map {
            PodcastFeed.EpisodeRef(it.videoId, it.publishedMs, it.state == "done" && it.path.isNotBlank(), it.finished)
        }
        val pruneIds = PodcastFeed.toPrune(refs, ch.keep).toHashSet()
        if (pruneIds.isEmpty()) return
        val next = _channels.value.map { c ->
            if (c.id != channelId) c
            else c.copy(
                episodes = c.episodes.map { ep ->
                    if (ep.videoId !in pruneIds) ep
                    else {
                        if (ep.path.isNotBlank()) try { File(ep.path).delete() } catch (_: Exception) {}
                        ep.copy(state = "idle", path = "", finished = false, positionSec = 0)
                    }
                },
            )
        }
        updateChannels(next)
    }

    fun speedFor(trackId: String?): Float {
        if (trackId.isNullOrBlank()) return 1.0f
        val ch = _channels.value.firstOrNull { c ->
            c.episodes.any { it.path == trackId || "yt:${it.videoId}" == trackId }
        }
        return ch?.speed?.toFloat()?.coerceIn(0.75f, 2.0f) ?: 1.0f
    }

    fun findTrack(trackId: String): Track? {
        for (ch in _channels.value) {
            val ep = ch.episodes.firstOrNull { it.path == trackId || "yt:${it.videoId}" == trackId } ?: continue
            return toTrack(ch, ep)
        }
        return null
    }

    fun toTrack(channel: Channel, ep: Episode): Track {
        val localFile = ep.path.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }
        val id = localFile?.absolutePath ?: "yt:${ep.videoId}"
        val uri = localFile?.toURI()?.toString() ?: id
        return Track(
            id = id,
            uri = uri,
            ref = id,
            title = ep.title,
            artist = channel.name,
            album = "Podcasts",
            durationSec = ep.durationSec.toDouble(),
            artists = listOf(channel.name),
        )
    }

    private fun resolveChannelId(rawInput: String): String? {
        PodcastFeed.channelIdFromInput(rawInput)?.let { return it }
        val url = PodcastFeed.pageUrlFor(rawInput) ?: return null
        val html = PodcastFeed.httpGet(url, page = true) ?: return null
        return PodcastFeed.channelIdFromPage(html)
    }

    @Synchronized
    fun mergeFromSync(
        incomingId: String,
        incomingName: String,
        auto: Boolean,
        wifiOnly: Boolean,
        keep: Int,
        speed: Double,
        seen: List<String>,
        listened: List<String>,
        episodeProgress: Map<String, Pair<Int, Boolean>>,
    ) {
        val current = _channels.value
        val existing = current.firstOrNull { it.id == incomingId }
        val next = if (existing == null) {
            val ch = Channel(
                id = incomingId,
                name = incomingName.ifBlank { incomingId },
                auto = auto,
                wifiOnly = wifiOnly,
                keep = keep.coerceIn(0, 50),
                speed = speed.coerceIn(0.5, 3.0),
                seen = seen.distinct().takeLast(MAX_SEEN),
                listened = listened.distinct().takeLast(STACK_LIMIT),
                episodes = episodeProgress.map { (vid, prog) ->
                    Episode(
                        videoId = vid,
                        title = vid,
                        publishedMs = 0L,
                        positionSec = prog.first.coerceAtLeast(0),
                        finished = prog.second,
                    )
                },
            )
            listOf(ch) + current
        } else {
            current.map { ch ->
                if (ch.id != incomingId) ch
                else {
                    val mergedSeen = (ch.seen + seen).distinct().takeLast(MAX_SEEN)
                    val mergedListened = (ch.listened + listened).distinct().takeLast(STACK_LIMIT)
                    val epMap = ch.episodes.associateBy { it.videoId }.toMutableMap()
                    for ((vid, prog) in episodeProgress) {
                        val old = epMap[vid]
                        if (old != null) {
                            epMap[vid] = old.copy(
                                positionSec = maxOf(old.positionSec, prog.first.coerceAtLeast(0)),
                                finished = old.finished || prog.second || vid in mergedListened,
                            )
                        }
                    }
                    ch.copy(
                        name = incomingName.ifBlank { ch.name },
                        seen = mergedSeen,
                        listened = mergedListened,
                        episodes = epMap.values.sortedByDescending { it.publishedMs }.take(MAX_EPISODES),
                    )
                }
            }
        }
        updateChannels(next)
    }

    @Synchronized
    private fun updateChannels(next: List<Channel>) {
        _channels.value = next
        saveToDisk(next)
    }

    private fun loadFromDisk(): List<Channel> {
        val obj = parseJson(stateFile) ?: parseJson(File(stateFile.path + ".bak")) ?: return emptyList()
        val arr = obj.optJSONArray("channels") ?: return emptyList()
        val out = ArrayList<Channel>()
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val seenArr = c.optJSONArray("seen") ?: JSONArray()
            val seen = (0 until seenArr.length()).mapNotNull { seenArr.optString(it).ifBlank { null } }
            val lisArr = c.optJSONArray("listened") ?: JSONArray()
            val listened = (0 until lisArr.length()).mapNotNull { lisArr.optString(it).ifBlank { null } }
            val epsArr = c.optJSONArray("eps") ?: JSONArray()
            val eps = (0 until epsArr.length()).mapNotNull { idx ->
                val e = epsArr.optJSONObject(idx) ?: return@mapNotNull null
                val v = e.optString("v").ifBlank { return@mapNotNull null }
                Episode(
                    videoId = v,
                    title = e.optString("t", v),
                    publishedMs = e.optLong("p", 0L),
                    state = e.optString("s", "idle"),
                    tries = e.optInt("n", 0),
                    message = e.optString("m", ""),
                    path = e.optString("path", ""),
                    durationSec = e.optInt("d", 0),
                    lengthTries = e.optInt("dn", 0),
                    positionSec = e.optInt("pos", 0),
                    finished = e.optBoolean("f", false),
                    waiting = e.optBoolean("w", false),
                )
            }
            out.add(
                Channel(
                    id = c.optString("id"),
                    name = c.optString("name"),
                    icon = c.optString("icon"),
                    notify = c.optBoolean("notify", false),
                    auto = c.optBoolean("auto", false),
                    wifiOnly = c.optBoolean("wifi", true),
                    keep = c.optInt("keep", 0),
                    speed = c.optDouble("speed", 1.0),
                    addedAt = c.optLong("added", 0L),
                    checkedAt = c.optLong("checked", 0L),
                    seen = seen,
                    episodes = eps,
                    listened = listened,
                ),
            )
        }
        return out
    }

    private fun saveToDisk(list: List<Channel>) {
        try {
            stateFile.parentFile?.mkdirs()
            if (stateFile.isFile && parseJson(stateFile) != null) {
                stateFile.copyTo(File(stateFile.path + ".bak"), overwrite = true)
            }
            val channelsArr = JSONArray()
            for (ch in list) {
                val epsArr = JSONArray()
                for (ep in ch.episodes) {
                    epsArr.put(
                        JSONObject()
                            .put("v", ep.videoId)
                            .put("t", ep.title)
                            .put("p", ep.publishedMs)
                            .put("s", ep.state)
                            .put("n", ep.tries)
                            .put("m", ep.message)
                            .put("path", ep.path)
                            .put("d", ep.durationSec)
                            .put("dn", ep.lengthTries)
                            .put("pos", ep.positionSec)
                            .put("f", ep.finished)
                            .put("w", ep.waiting),
                    )
                }
                channelsArr.put(
                    JSONObject()
                        .put("id", ch.id)
                        .put("name", ch.name)
                        .put("icon", ch.icon)
                        .put("notify", ch.notify)
                        .put("auto", ch.auto)
                        .put("wifi", ch.wifiOnly)
                        .put("keep", ch.keep)
                        .put("speed", ch.speed)
                        .put("added", ch.addedAt)
                        .put("checked", ch.checkedAt)
                        .put("seen", JSONArray(ch.seen))
                        .put("listened", JSONArray(ch.listened))
                        .put("eps", epsArr),
                )
            }
            val text = JSONObject().put("channels", channelsArr).toString(2)
            val tmp = File(stateFile.path + ".tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(stateFile)) {
                stateFile.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Exception) {
        }
    }

    private fun parseJson(f: File): JSONObject? = try {
        if (f.isFile && f.length() in 1L..5_000_000L) JSONObject(f.readText(Charsets.UTF_8)) else null
    } catch (_: Exception) {
        null
    }
}
