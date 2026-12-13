package com.scell.moonlight.desktop.state

import com.scell.moonlight.audio.Mp3Trim
import com.scell.moonlight.audio.PlaybackController
import com.scell.moonlight.audio.PlaybackState
import com.scell.moonlight.audio.ResumeStore
import com.scell.moonlight.audio.TrimUndo
import com.scell.moonlight.desktop.audio.DesktopTray
import com.scell.moonlight.desktop.audio.VlcAudioBackend
import com.scell.moonlight.desktop.audio.WindowsMediaSession
import com.scell.moonlight.library.DuplicateFinder
import com.scell.moonlight.library.LibraryScanner
import com.scell.moonlight.library.LibraryWatcher
import com.scell.moonlight.library.MoonPhase
import com.scell.moonlight.library.PlaylistCovers
import com.scell.moonlight.library.SongEdits
import com.scell.moonlight.library.SongLibrary
import com.scell.moonlight.library.SongMemory
import com.scell.moonlight.library.SongSearch
import com.scell.moonlight.library.ThumbnailFit
import com.scell.moonlight.model.AppSettings
import com.scell.moonlight.model.MoonlightFile
import com.scell.moonlight.model.Playlist
import com.scell.moonlight.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.File

sealed class DesktopRoute {
    data object Home : DesktopRoute()
    data object Search : DesktopRoute()
    data object Library : DesktopRoute()
    data object Podcasts : DesktopRoute()
    data object Downloads : DesktopRoute()
    data object Settings : DesktopRoute()
    data object Duplicates : DesktopRoute()
    data class PlaylistDetail(val playlistId: String) : DesktopRoute()
    data class ArtistDetail(val artistName: String) : DesktopRoute()
    data class AlbumDetail(val albumName: String) : DesktopRoute()
    data class GenreDetail(val genreName: String) : DesktopRoute()
    data object AllSongs : DesktopRoute()
    data object LikedSongs : DesktopRoute()
    data object RecentSongs : DesktopRoute()
}

enum class RightPanelTab {
    NOW_PLAYING,
    QUEUE,
}

/**
 * Central state holder wiring storage, scanner, audio controller, playlist/track ops,
 * duplicate review, MP3 trim + undo, cover fitting, and desktop navigation.
 */
class DesktopAppState(
    val settingsStore: SettingsStore = SettingsStore(),
    private val onShowWindow: () -> Unit = {},
    private val onExitApp: () -> Unit = {},
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val appDataDir = SettingsStore.appDataDir()

    val settings: StateFlow<AppSettings> = settingsStore.settings

    private val backend = VlcAudioBackend()
    private val mediaSession = WindowsMediaSession().also { it.startHotkeys() }
    private val resumeStore = ResumeStore(File(appDataDir, "resume.json"))
    private val recentSearchesFile = File(appDataDir, "recent-searches.txt")
    private val ignoredDupesFile = File(appDataDir, "dupes-ignored.txt")

    private var songMemory = SongMemory(File(settings.value.libraryRoot))
    private var songLibrary = SongLibrary(File(settings.value.libraryRoot))
    private var songEdits = SongEdits(File(settings.value.libraryRoot, "song-edits.json"))
    private var playlistCovers = PlaylistCovers(File(settings.value.libraryRoot, "playlist-covers"))
    private var trimUndo = TrimUndo(File(settings.value.libraryRoot, ".undo"))
    private val thumbnailFit = ThumbnailFit(appDataDir)
    private var watcher: LibraryWatcher? = null

    val controller = PlaybackController(
        backend = backend,
        resumeStore = resumeStore,
        mediaSession = mediaSession,
        trackCoverLoader = { track ->
            if (track.id.startsWith("yt:")) null else CoverImageCache.loadBytes(track.id)
        },
        onTrackStarted = { track ->
            scope.launch(Dispatchers.IO) {
                songMemory.recordPlayed(track) { ref ->
                    _tracks.value.firstOrNull { it.ref == ref }
                }
                refreshMemoryFlows()
            }
        },
    ).apply {
        crossfadeSeconds = settings.value.crossfadeSeconds
        pauseAtZeroVolume = settings.value.pauseAtZeroVolume
    }

    val playback: StateFlow<PlaybackState> = controller.state

    private val _tracks = MutableStateFlow<List<Track>>(emptyList())
    val tracks: StateFlow<List<Track>> = _tracks.asStateFlow()

    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    private val _likedRefs = MutableStateFlow<List<String>>(emptyList())
    val likedRefs: StateFlow<List<String>> = _likedRefs.asStateFlow()

    private val _recentRefs = MutableStateFlow<List<String>>(emptyList())
    val recentRefs: StateFlow<List<String>> = _recentRefs.asStateFlow()

    private val _recentSearches = MutableStateFlow(loadRecentSearches())
    val recentSearches: StateFlow<List<String>> = _recentSearches.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _moonPhase = MutableStateFlow(MoonPhase.now())
    val moonPhase: StateFlow<MoonPhase.Info> = _moonPhase.asStateFlow()

    // Duplicate review state
    private val _duplicates = MutableStateFlow<List<DuplicateFinder.DuplicatePair>>(emptyList())
    val duplicates: StateFlow<List<DuplicateFinder.DuplicatePair>> = _duplicates.asStateFlow()

    private val _duplicateBusy = MutableStateFlow(false)
    val duplicateBusy: StateFlow<Boolean> = _duplicateBusy.asStateFlow()

    private val _duplicateStatus = MutableStateFlow("")
    val duplicateStatus: StateFlow<String> = _duplicateStatus.asStateFlow()

    // Batch cover fit status
    private val _coverFitStatus = MutableStateFlow("")
    val coverFitStatus: StateFlow<String> = _coverFitStatus.asStateFlow()

    // Toast / feedback banner
    private val _bannerMessage = MutableStateFlow<String?>(null)
    val bannerMessage: StateFlow<String?> = _bannerMessage.asStateFlow()

    // Navigation & Shell State
    private val backHistory = ArrayList<DesktopRoute>()
    private val forwardHistory = ArrayList<DesktopRoute>()

    private val _route = MutableStateFlow<DesktopRoute>(DesktopRoute.Home)
    val route: StateFlow<DesktopRoute> = _route.asStateFlow()

    private val _canGoBack = MutableStateFlow(false)
    val canGoBack: StateFlow<Boolean> = _canGoBack.asStateFlow()

    private val _canGoForward = MutableStateFlow(false)
    val canGoForward: StateFlow<Boolean> = _canGoForward.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _showRightPanel = MutableStateFlow(true)
    val showRightPanel: StateFlow<Boolean> = _showRightPanel.asStateFlow()

    private val _rightPanelTab = MutableStateFlow(RightPanelTab.NOW_PLAYING)
    val rightPanelTab: StateFlow<RightPanelTab> = _rightPanelTab.asStateFlow()

    private val _fullscreenNowPlaying = MutableStateFlow(false)
    val fullscreenNowPlaying: StateFlow<Boolean> = _fullscreenNowPlaying.asStateFlow()

    private val _sidebarCollapsed = MutableStateFlow(false)
    val sidebarCollapsed: StateFlow<Boolean> = _sidebarCollapsed.asStateFlow()

    private val tray = DesktopTray(
        iconImage = DesktopTray.loadResourceImage("icons/moonlight.png"),
        onShowWindow = onShowWindow,
        onPlayPause = { controller.togglePlay() },
        onNext = { controller.next() },
        onPrevious = { controller.previous() },
        onExit = onExitApp,
    )

    init {
        CoverImageCache.configure(appDataDir, File(settings.value.libraryRoot))
        tray.install()
        scope.launch {
            playback.collect { st ->
                tray.updateNowPlaying(st.currentTrack, st.isPlaying)
            }
        }
        startWatchingRoot(File(settings.value.libraryRoot))
        rescanLibrary()
    }

    fun navigate(target: DesktopRoute) {
        if (target == _route.value) return
        backHistory.add(_route.value)
        forwardHistory.clear()
        _route.value = target
        syncNavFlags()
    }

    fun goBack() {
        val prev = backHistory.removeLastOrNull() ?: return
        forwardHistory.add(_route.value)
        _route.value = prev
        syncNavFlags()
    }

    fun goForward() {
        val next = forwardHistory.removeLastOrNull() ?: return
        backHistory.add(_route.value)
        _route.value = next
        syncNavFlags()
    }

    private fun syncNavFlags() {
        _canGoBack.value = backHistory.isNotEmpty()
        _canGoForward.value = forwardHistory.isNotEmpty()
    }

    fun setSearchQuery(q: String) {
        _searchQuery.value = q
        if (q.isNotEmpty() && _route.value !is DesktopRoute.Search) {
            navigate(DesktopRoute.Search)
        }
    }

    fun commitSearchQuery(q: String) {
        val updated = SongSearch.addRecent(_recentSearches.value, q, max = 3)
        if (updated != _recentSearches.value) {
            _recentSearches.value = updated
            saveRecentSearches(updated)
        }
    }

    fun toggleRightPanel(tab: RightPanelTab? = null) {
        if (tab == null) {
            _showRightPanel.value = !_showRightPanel.value
        } else if (_showRightPanel.value && _rightPanelTab.value == tab) {
            _showRightPanel.value = false
        } else {
            _rightPanelTab.value = tab
            _showRightPanel.value = true
        }
    }

    fun toggleSidebarCollapsed() {
        _sidebarCollapsed.value = !_sidebarCollapsed.value
    }

    fun setFullscreenNowPlaying(enabled: Boolean) {
        _fullscreenNowPlaying.value = enabled
    }

    fun showBanner(message: String?) {
        _bannerMessage.value = message
    }

    // ---- Likes & Playlists -----------------------------------------------------------------------

    fun toggleLike(track: Track) {
        scope.launch(Dispatchers.IO) {
            songMemory.toggleLike(track) { ref -> _tracks.value.firstOrNull { it.ref == ref } }
            refreshMemoryFlows()
        }
    }

    fun isLiked(track: Track): Boolean = track.ref in _likedRefs.value

    fun lastPlayedAt(ref: String): Long = songMemory.lastPlayedAt(ref)

    fun createPlaylist(name: String, description: String = ""): Boolean {
        val ok = songLibrary.create(name, description)
        if (ok) refreshPlaylistsOnly()
        return ok
    }

    fun renamePlaylist(oldName: String, newName: String): Boolean {
        val ok = songLibrary.rename(oldName, newName)
        if (ok) {
            refreshPlaylistsOnly()
            rescanLibrary()
        }
        return ok
    }

    fun setPlaylistDescription(name: String, description: String): Boolean {
        val ok = songLibrary.setDescription(name, description)
        if (ok) refreshPlaylistsOnly()
        return ok
    }

    fun deletePlaylist(name: String): Boolean {
        val ok = songLibrary.deleteByName(name)
        if (ok) {
            refreshPlaylistsOnly()
            if (_route.value is DesktopRoute.PlaylistDetail) navigate(DesktopRoute.Library)
        }
        return ok
    }

    fun addSongsToPlaylist(playlistName: String, list: List<Track>) {
        scope.launch(Dispatchers.IO) {
            var count = 0
            for (t in list) {
                val f = File(t.id)
                if (songLibrary.addSong(playlistName, t.ref, t.title, if (f.isFile) f.length() else 0L)) {
                    count++
                }
            }
            withContext(Dispatchers.Main) {
                refreshPlaylistsOnly()
                rescanLibrary()
                showBanner("Added $count song(s) to $playlistName")
            }
        }
    }

    fun removeSongFromPlaylist(playlistName: String, ref: String) {
        scope.launch(Dispatchers.IO) {
            if (songLibrary.removeSong(playlistName, ref)) {
                withContext(Dispatchers.Main) {
                    refreshPlaylistsOnly()
                    rescanLibrary()
                }
            }
        }
    }

    fun reorderPlaylist(playlistName: String, newRefs: List<String>) {
        scope.launch(Dispatchers.IO) {
            if (songLibrary.reorder(playlistName, newRefs)) {
                withContext(Dispatchers.Main) { refreshPlaylistsOnly() }
            }
        }
    }

    fun setPlaylistCover(key: String, rawBytes: ByteArray, x: Float, y: Float, size: Float) {
        scope.launch(Dispatchers.IO) {
            val cropped = ThumbnailFit.cropSquare(rawBytes, x, y, size) ?: return@launch
            if (playlistCovers.save(key, cropped)) {
                CoverImageCache.invalidatePlaylist(key)
                withContext(Dispatchers.Main) {
                    refreshPlaylistsOnly()
                    showBanner("Playlist cover updated")
                }
            }
        }
    }

    fun clearPlaylistCover(key: String) {
        scope.launch(Dispatchers.IO) {
            playlistCovers.clear(key)
            CoverImageCache.invalidatePlaylist(key)
            withContext(Dispatchers.Main) {
                refreshPlaylistsOnly()
                showBanner("Reset playlist cover")
            }
        }
    }

    fun exportMoonlightFile(name: String, description: String, list: List<Track>, destination: File) {
        scope.launch(Dispatchers.IO) {
            val (text, count) = MoonlightFile.build(name, description, list) { file ->
                LibraryScanner.readSourceUrl(file)
            }
            destination.writeText(text, Charsets.UTF_8)
            withContext(Dispatchers.Main) {
                showBanner("Exported ${destination.name} ($count link(s))")
            }
        }
    }

    // ---- Track Edits, MP3 Trim, Undo & File Ops --------------------------------------------------

    fun readTrackEdit(track: Track): SongEdits.Edit? = songEdits.get(File(track.id))

    fun saveTrackEdit(track: Track, title: String, artist: String, album: String) {
        scope.launch(Dispatchers.IO) {
            songEdits.set(File(track.id), title, artist, album)
            withContext(Dispatchers.Main) {
                rescanLibrary()
                showBanner("Updated metadata for ${title.ifBlank { track.title }}")
            }
        }
    }

    fun resetTrackEdit(track: Track) {
        scope.launch(Dispatchers.IO) {
            songEdits.clear(File(track.id))
            withContext(Dispatchers.Main) {
                rescanLibrary()
                showBanner("Reset metadata to file tags")
            }
        }
    }

    fun revealInExplorer(track: Track) {
        val file = File(track.id)
        if (!file.exists()) return
        try {
            ProcessBuilder("explorer.exe", "/select,", file.absolutePath).start()
        } catch (_: Exception) {
        }
    }

    fun moveTrackToTrash(track: Track) {
        val file = File(track.id)
        if (!file.isFile) return
        scope.launch(Dispatchers.IO) {
            val trashed = try {
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.MOVE_TO_TRASH)) {
                    Desktop.getDesktop().moveToTrash(file)
                } else {
                    file.delete()
                }
            } catch (_: Exception) {
                false
            }
            if (trashed) {
                songLibrary.removeSongEverywhere(track.ref)
                songEdits.removeKey(SongEdits.keyFor(file))
                withContext(Dispatchers.Main) {
                    rescanLibrary()
                    showBanner("Moved \"${track.title}\" to Recycle Bin")
                }
            } else {
                withContext(Dispatchers.Main) { showBanner("Could not delete \"${track.title}\"") }
            }
        }
    }

    fun hasTrimUndo(track: Track): Boolean = trimUndo.info(File(track.id)) != null

    fun trimMp3(track: Track, startText: String, endText: String, onResult: (String?) -> Unit) {
        val file = File(track.id)
        val durMs = (track.durationSec * 1000.0).toLong().takeIf { it > 0L } ?: Mp3Trim.durationMs(file)
        val startMs = Mp3Trim.parseTime(startText)
        val endMs = Mp3Trim.parseTime(endText)
        val err = Mp3Trim.validate(startMs, endMs, durMs)
        if (err != null) {
            onResult(err)
            return
        }
        scope.launch(Dispatchers.IO) {
            val error = try {
                val range = songLibrary.chapterRangeOf(track.ref)
                trimUndo.keep(file, range?.second ?: -1L, range?.third ?: -1L)
                val newMs = Mp3Trim.trimInPlace(file, startMs!!, endMs!!)
                if (range != null) {
                    songLibrary.setChapterRange(track.ref, range.second + startMs, range.second + endMs)
                }
                withContext(Dispatchers.Main) {
                    rescanLibrary()
                    showBanner("Trimmed \"${track.title}\" to ${Mp3Trim.formatTime(newMs)}")
                }
                null
            } catch (e: Exception) {
                trimUndo.discard(file)
                e.message ?: "Trim failed"
            }
            withContext(Dispatchers.Main) { onResult(error) }
        }
    }

    fun undoMp3Trim(track: Track) {
        val file = File(track.id)
        scope.launch(Dispatchers.IO) {
            try {
                val info = trimUndo.restore(file)
                if (info.rangeStartMs >= 0 && info.rangeEndMs > info.rangeStartMs) {
                    songLibrary.setChapterRange(track.ref, info.rangeStartMs, info.rangeEndMs)
                }
                withContext(Dispatchers.Main) {
                    rescanLibrary()
                    showBanner("Restored original \"${track.title}\"")
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { showBanner(e.message ?: "Could not undo trim") }
            }
        }
    }

    // ---- Duplicate Review & Batch Cover Fitting --------------------------------------------------

    fun scanDuplicates() {
        if (_duplicateBusy.value) return
        _duplicateBusy.value = true
        _duplicateStatus.value = "Looking for duplicate songs..."
        val currentTracks = _tracks.value
        val ignored = loadIgnoredDupes()
        val liked = _likedRefs.value.toSet()
        val currentId = playback.value.currentTrack?.id
        scope.launch(Dispatchers.IO) {
            val found = try {
                DuplicateFinder.find(currentTracks, ignored, liked, currentId)
            } catch (_: Exception) {
                emptyList()
            }
            withContext(Dispatchers.Main) {
                _duplicateBusy.value = false
                _duplicates.value = found
                _duplicateStatus.value = if (found.isEmpty()) "No duplicate songs found." else "${found.size} duplicate pair(s) found."
            }
        }
    }

    fun mergeCurrentDuplicate() {
        val pair = _duplicates.value.firstOrNull() ?: return
        val root = File(settings.value.libraryRoot)
        scope.launch(Dispatchers.IO) {
            val ok = DuplicateFinder.mergeDuplicate(root, songLibrary, pair.keep, pair.drop)
            if (ok && isLiked(pair.drop) && !isLiked(pair.keep)) {
                songMemory.toggleLike(pair.keep) { ref -> _tracks.value.firstOrNull { it.ref == ref } }
            }
            withContext(Dispatchers.Main) {
                _duplicates.value = _duplicates.value.drop(1)
                if (_duplicates.value.isEmpty()) {
                    _duplicateStatus.value = "Duplicate review complete."
                    rescanLibrary()
                }
            }
        }
    }

    fun keepBothCurrentDuplicate() {
        val pair = _duplicates.value.firstOrNull() ?: return
        val key = DuplicateFinder.pairKey(pair.keep.ref, pair.drop.ref)
        val set = loadIgnoredDupes().toMutableSet().apply { add(key) }
        saveIgnoredDupes(set)
        _duplicates.value = _duplicates.value.drop(1)
        if (_duplicates.value.isEmpty()) _duplicateStatus.value = "Duplicate review complete."
    }

    fun fitAllCovers() {
        val list = _tracks.value
        if (list.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            var fittedCount = 0
            for ((idx, t) in list.withIndex()) {
                val file = File(t.id)
                if (!file.isFile || thumbnailFit.checked(file)) continue
                val bytes = LibraryScanner.readCoverBytes(file) ?: continue
                val fitted = thumbnailFit.fitBytes(bytes)
                if (fitted !== bytes && fitted.isNotEmpty()) {
                    thumbnailFit.remember(file, fitted)
                    CoverImageCache.invalidateTrack(t.id)
                    fittedCount++
                } else {
                    thumbnailFit.rememberFits(file)
                }
                if (idx % 20 == 0) {
                    withContext(Dispatchers.Main) {
                        _coverFitStatus.value = "Fitting covers (${idx + 1}/${list.size})..."
                    }
                }
            }
            withContext(Dispatchers.Main) {
                _coverFitStatus.value = "Done: fitted $fittedCount cover(s)."
            }
        }
    }

    // ---- Settings & Scanning ---------------------------------------------------------------------

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val prevRoot = settings.value.libraryRoot
        val updated = settingsStore.update(transform)
        controller.crossfadeSeconds = updated.crossfadeSeconds
        controller.pauseAtZeroVolume = updated.pauseAtZeroVolume
        if (updated.libraryRoot != prevRoot) {
            val newRoot = File(updated.libraryRoot)
            songMemory = SongMemory(newRoot)
            songLibrary = SongLibrary(newRoot)
            songEdits = SongEdits(File(newRoot, "song-edits.json"))
            playlistCovers = PlaylistCovers(File(newRoot, "playlist-covers"))
            trimUndo = TrimUndo(File(newRoot, ".undo"))
            CoverImageCache.configure(appDataDir, newRoot)
            CoverImageCache.clear()
            startWatchingRoot(newRoot)
            rescanLibrary()
        }
    }

    fun rescanLibrary() {
        if (_scanning.value) return
        _scanning.value = true
        _moonPhase.value = MoonPhase.now()
        val root = File(settings.value.libraryRoot)
        val cacheFile = File(appDataDir, "library-cache.json")
        scope.launch {
            val (scannedTracks, scannedPlaylists) = withContext(Dispatchers.IO) {
                songMemory.load()
                val scanner = LibraryScanner(root, cacheFile)
                val t = scanner.scan()
                val p = songLibrary.readPlaylists()
                t to p
            }
            _tracks.value = scannedTracks
            _playlists.value = scannedPlaylists
            refreshMemoryFlows()
            controller.setLibrary(scannedTracks)
            _scanning.value = false
        }
    }

    private fun refreshPlaylistsOnly() {
        scope.launch(Dispatchers.IO) {
            _playlists.value = songLibrary.readPlaylists()
        }
    }

    private fun refreshMemoryFlows() {
        _likedRefs.value = songMemory.likedRefs.value
        _recentRefs.value = songMemory.recentRefs.value
    }

    private fun startWatchingRoot(root: File) {
        watcher?.close()
        watcher = LibraryWatcher(root, debounceMs = 1500L) {
            CoverImageCache.clear()
            rescanLibrary()
        }
    }

    private fun loadRecentSearches(): List<String> = try {
        if (recentSearchesFile.isFile) {
            recentSearchesFile.readLines(Charsets.UTF_8).filter { it.isNotBlank() }.take(3)
        } else {
            emptyList()
        }
    } catch (_: Exception) {
        emptyList()
    }

    private fun saveRecentSearches(items: List<String>) {
        try {
            recentSearchesFile.parentFile?.mkdirs()
            recentSearchesFile.writeText(items.joinToString("\n"), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }

    private fun loadIgnoredDupes(): Set<String> = try {
        if (ignoredDupesFile.isFile) ignoredDupesFile.readLines(Charsets.UTF_8).filter { it.isNotBlank() }.toSet()
        else emptySet()
    } catch (_: Exception) {
        emptySet()
    }

    private fun saveIgnoredDupes(items: Set<String>) {
        try {
            ignoredDupesFile.parentFile?.mkdirs()
            ignoredDupesFile.writeText(items.joinToString("\n"), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }

    fun release() {
        watcher?.close()
        watcher = null
        tray.uninstall()
        controller.release()
        scope.cancel()
    }
}
