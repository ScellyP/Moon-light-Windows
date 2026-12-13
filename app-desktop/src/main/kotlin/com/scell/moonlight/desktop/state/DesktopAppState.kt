package com.scell.moonlight.desktop.state

import com.scell.moonlight.audio.PlaybackController
import com.scell.moonlight.audio.PlaybackState
import com.scell.moonlight.audio.ResumeStore
import com.scell.moonlight.desktop.audio.DesktopTray
import com.scell.moonlight.desktop.audio.VlcAudioBackend
import com.scell.moonlight.desktop.audio.WindowsMediaSession
import com.scell.moonlight.library.LibraryScanner
import com.scell.moonlight.library.LibraryWatcher
import com.scell.moonlight.library.MoonPhase
import com.scell.moonlight.library.SongLibrary
import com.scell.moonlight.library.SongMemory
import com.scell.moonlight.model.AppSettings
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
import java.io.File

sealed class DesktopRoute {
    data object Home : DesktopRoute()
    data object Search : DesktopRoute()
    data object Library : DesktopRoute()
    data object Podcasts : DesktopRoute()
    data object Downloads : DesktopRoute()
    data object Settings : DesktopRoute()
    data class PlaylistDetail(val playlistId: String) : DesktopRoute()
    data object AllSongs : DesktopRoute()
    data object LikedSongs : DesktopRoute()
    data object RecentSongs : DesktopRoute()
}

enum class RightPanelTab {
    NOW_PLAYING,
    QUEUE,
}

/**
 * Central Phase 3 state holder wiring SettingsStore, LibraryScanner, SongLibrary,
 * SongMemory, VlcAudioBackend, WindowsMediaSession, DesktopTray, and PlaybackController.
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

    private var songMemory = SongMemory(File(settings.value.libraryRoot))
    private var songLibrary = SongLibrary(File(settings.value.libraryRoot))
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

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _moonPhase = MutableStateFlow(MoonPhase.now())
    val moonPhase: StateFlow<MoonPhase.Info> = _moonPhase.asStateFlow()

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

    fun toggleLike(track: Track) {
        scope.launch(Dispatchers.IO) {
            songMemory.toggleLike(track) { ref -> _tracks.value.firstOrNull { it.ref == ref } }
            refreshMemoryFlows()
        }
    }

    fun isLiked(track: Track): Boolean = track.ref in _likedRefs.value

    fun createPlaylist(name: String, description: String = ""): Boolean {
        val ok = songLibrary.create(name, description)
        if (ok) refreshPlaylistsOnly()
        return ok
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val prevRoot = settings.value.libraryRoot
        val updated = settingsStore.update(transform)
        controller.crossfadeSeconds = updated.crossfadeSeconds
        controller.pauseAtZeroVolume = updated.pauseAtZeroVolume
        if (updated.libraryRoot != prevRoot) {
            val newRoot = File(updated.libraryRoot)
            songMemory = SongMemory(newRoot)
            songLibrary = SongLibrary(newRoot)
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

    fun release() {
        watcher?.close()
        watcher = null
        tray.uninstall()
        controller.release()
        scope.cancel()
    }
}
