package com.scell.moonlight.desktop.state

import com.scell.moonlight.audio.LoudnessMeter
import com.scell.moonlight.audio.LoudnessStore
import com.scell.moonlight.audio.Mp3Trim
import com.scell.moonlight.audio.PlaybackController
import com.scell.moonlight.audio.PlaybackState
import com.scell.moonlight.audio.ResumeStore
import com.scell.moonlight.audio.TrimUndo
import com.scell.moonlight.desktop.audio.DesktopTray
import com.scell.moonlight.desktop.audio.FfmpegAudioBackend
import com.scell.moonlight.desktop.audio.WindowsMediaSession
import com.scell.moonlight.desktop.downloader.DownloadEngine
import com.scell.moonlight.desktop.downloader.LoudnessWorker
import com.scell.moonlight.desktop.downloader.ToolManager
import com.scell.moonlight.library.BackupManager
import com.scell.moonlight.library.DuplicateFinder
import com.scell.moonlight.library.LibraryScanner
import com.scell.moonlight.library.LibraryWatcher
import com.scell.moonlight.library.MoonPhase
import com.scell.moonlight.library.PlaylistCovers
import com.scell.moonlight.library.SettingsMirror
import com.scell.moonlight.library.SongEdits
import com.scell.moonlight.library.SongLibrary
import com.scell.moonlight.library.SongMemory
import com.scell.moonlight.library.SongSearch
import com.scell.moonlight.library.ThumbnailFit
import com.scell.moonlight.model.AppSettings
import com.scell.moonlight.model.Id3Tag
import com.scell.moonlight.model.MoonlightFile
import com.scell.moonlight.model.Playlist
import com.scell.moonlight.model.Track
import com.scell.moonlight.network.AppUpdater
import com.scell.moonlight.network.PodcastStore
import com.scell.moonlight.network.SpotifyImport
import com.scell.moonlight.network.YtMusicAuth
import com.scell.moonlight.network.YtMusicBrowse
import com.scell.moonlight.network.YtStream
import com.scell.moonlight.network.YtSync
import com.scell.moonlight.sync.LanSyncManager
import com.scell.moonlight.sync.SyncProtocol
import com.scell.moonlight.sync.SyncServerStatus
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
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
    data class YtmArtist(val artistId: String, val artistName: String) : DesktopRoute()
    data object AllSongs : DesktopRoute()
    data object LikedSongs : DesktopRoute()
    data object RecentSongs : DesktopRoute()
}

enum class RightPanelTab {
    NOW_PLAYING,
    QUEUE,
}

/**
 * Central state holder wiring storage, scanner, audio controller, YTM streaming/sync,
 * yt-dlp downloader, podcasts, duplicate review, MP3 trim + undo, and desktop navigation.
 */
class DesktopAppState(
    val settingsStore: SettingsStore = SettingsStore(),
    private val onShowWindow: () -> Unit = {},
    private val onExitApp: () -> Unit = {},
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val released = java.util.concurrent.atomic.AtomicBoolean(false)
    private val scanGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    private val appDataDir = SettingsStore.appDataDir()

    val settings: StateFlow<AppSettings> = settingsStore.settings

    private val backend = FfmpegAudioBackend()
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

    private var toolManager = ToolManager(File(settings.value.libraryRoot))
    private val loudnessStore = LoudnessStore(File(appDataDir, "loudness.tsv"))
    private val startupPrefs = StartupPreferences(File(appDataDir, "startup.json"))
    private var downloadEngine = DownloadEngine(
        libraryRoot = File(settings.value.libraryRoot),
        appDataDir = appDataDir,
        tools = toolManager,
        onLibraryChanged = { scope.launch { rescanLibrary() } },
    )
    private var podcastStore = PodcastStore(
        stateFile = File(appDataDir, "podcasts.json"),
        podcastsRootDir = File(settings.value.libraryRoot, "Podcasts"),
    )
    private var _tracksRefForWorker: () -> List<Track> = { _tracks.value }
    private var loudnessWorker: LoudnessWorker = LoudnessWorker(
        store = loudnessStore,
        tools = toolManager,
        settingsProvider = { settings.value },
        tracksProvider = { _tracksRefForWorker() },
        onGainUpdated = { refreshPlaybackGain() },
    )

    val ytStream = YtStream(fallbackResolver = { vid -> if (settings.value.downloaderEnabled) downloadEngine.resolveStreamUrl(vid) else null })
    private val ytSync = YtSync(appDataDir = appDataDir, isEnabled = { settings.value.syncYtm })

    private val lanSyncManager = LanSyncManager(
        libraryRoot = File(settings.value.libraryRoot),
        syncDir = File(appDataDir, "sync"),
        port = settings.value.lanSyncPort,
        onLibraryChanged = {
            scope.launch {
                refreshPlaylistsOnly()
                rescanLibrary()
            }
        },
    )
    val syncStatus: StateFlow<SyncServerStatus> = lanSyncManager.status

    val controller: PlaybackController = PlaybackController(
        backend = backend,
        resumeStore = resumeStore,
        mediaSession = mediaSession,
        trackCoverLoader = { track ->
            if (track.id.startsWith("yt:")) null else CoverImageCache.loadBytes(track.id)
        },
        streamUrlResolver = { track ->
            withContext(Dispatchers.IO) { ytStream.resolve(track.id) }
        },
        onInvalidateStream = { id -> ytStream.invalidate(id) },
        gainResolver = { track -> loudnessWorker.resolveGain(track) },
        speedResolver = { track -> podcastStore.speedFor(track.id) },
        onTrackStarted = { track ->
            ytSync.played(track)
            scope.launch(Dispatchers.IO) {
                songMemory.recordPlayed(track) { ref ->
                    _tracks.value.firstOrNull { it.ref == ref }
                }
                refreshMemoryFlows()
            }
            prefetchAheadStreams()
        },
        onTrackFinished = { track ->
            podcastStore.markFinished(track.id)
        },
    ).apply {
        crossfadeSeconds = settings.value.crossfadeSeconds
        pauseAtZeroVolume = settings.value.pauseAtZeroVolume
        setExternalTrackLookup { id -> ytStream.track(id) ?: podcastStore.findTrack(id) }
    }

    val playback: StateFlow<PlaybackState> = controller.state
    val downloadJobs: StateFlow<List<DownloadEngine.DownloadJob>> = downloadEngine.jobs
    val podcastChannels: StateFlow<List<PodcastStore.Channel>> = podcastStore.channels
    val loudnessProgress: StateFlow<LoudnessWorker.Progress> = loudnessWorker.progress

    private val _backupStatus = MutableStateFlow("")
    val backupStatus: StateFlow<String> = _backupStatus.asStateFlow()

    private val _playlistShareStatus = MutableStateFlow("")
    val playlistShareStatus: StateFlow<String> = _playlistShareStatus.asStateFlow()

    private val _lastSharedZip = MutableStateFlow<File?>(null)
    val lastSharedZip: StateFlow<File?> = _lastSharedZip.asStateFlow()

    private val _updateRelease = MutableStateFlow<AppUpdater.ReleaseInfo?>(null)
    val updateRelease: StateFlow<AppUpdater.ReleaseInfo?> = _updateRelease.asStateFlow()

    private val _updateStatus = MutableStateFlow("")
    val updateStatus: StateFlow<String> = _updateStatus.asStateFlow()

    private val _updateDownloading = MutableStateFlow(false)
    val updateDownloading: StateFlow<Boolean> = _updateDownloading.asStateFlow()

    private val _downloadedUpdateFile = MutableStateFlow<File?>(null)
    val downloadedUpdateFile: StateFlow<File?> = _downloadedUpdateFile.asStateFlow()

    private val _pendingCrashReport = MutableStateFlow(CrashReporter.readPendingCrash(appDataDir))
    val pendingCrashReport: StateFlow<String?> = _pendingCrashReport.asStateFlow()

    private val _showWelcomeDialog = MutableStateFlow(false)
    val showWelcomeDialog: StateFlow<Boolean> = _showWelcomeDialog.asStateFlow()

    private val _showWhatsNewDialog = MutableStateFlow(false)
    val showWhatsNewDialog: StateFlow<Boolean> = _showWhatsNewDialog.asStateFlow()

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

    private val _scanning = MutableStateFlow(true)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _moonPhase = MutableStateFlow(MoonPhase.now())
    val moonPhase: StateFlow<MoonPhase.Info> = _moonPhase.asStateFlow()

    // Tools & YTM Auth status
    private val _toolStatus = MutableStateFlow(toolManager.status())
    val toolStatus: StateFlow<ToolManager.Status> = _toolStatus.asStateFlow()

    private val _toolInstalling = MutableStateFlow<String?>(null)
    val toolInstalling: StateFlow<String?> = _toolInstalling.asStateFlow()

    private val _hasYtmCookies = MutableStateFlow(YtMusicAuth.hasCookies(appDataDir))
    val hasYtmCookies: StateFlow<Boolean> = _hasYtmCookies.asStateFlow()

    // YTM Online Home, Search & Artist Browse
    private val _ytmHomeShelves = MutableStateFlow<List<YtMusicBrowse.Shelf>>(emptyList())
    val ytmHomeShelves: StateFlow<List<YtMusicBrowse.Shelf>> = _ytmHomeShelves.asStateFlow()

    private val _ytmSearchResult = MutableStateFlow<YtMusicBrowse.SearchResult?>(null)
    val ytmSearchResult: StateFlow<YtMusicBrowse.SearchResult?> = _ytmSearchResult.asStateFlow()

    private val _ytmSearchBusy = MutableStateFlow(false)
    val ytmSearchBusy: StateFlow<Boolean> = _ytmSearchBusy.asStateFlow()

    // Spotify / Playlist / Podcast feedback
    private val _importStatus = MutableStateFlow("")
    val importStatus: StateFlow<String> = _importStatus.asStateFlow()

    private val _podcastBusy = MutableStateFlow(false)
    val podcastBusy: StateFlow<Boolean> = _podcastBusy.asStateFlow()

    // Duplicate review state
    private val _duplicates = MutableStateFlow<List<DuplicateFinder.DuplicatePair>>(emptyList())
    val duplicates: StateFlow<List<DuplicateFinder.DuplicatePair>> = _duplicates.asStateFlow()

    private val _duplicateBusy = MutableStateFlow(false)
    val duplicateBusy: StateFlow<Boolean> = _duplicateBusy.asStateFlow()

    private val _duplicateStatus = MutableStateFlow("")
    val duplicateStatus: StateFlow<String> = _duplicateStatus.asStateFlow()

    private val _coverFitStatus = MutableStateFlow("")
    val coverFitStatus: StateFlow<String> = _coverFitStatus.asStateFlow()

    private val _bannerMessage = MutableStateFlow<String?>(null)
    val bannerMessage: StateFlow<String?> = _bannerMessage.asStateFlow()
    private val bannerLock = Any()
    private var bannerJob: kotlinx.coroutines.Job? = null
    private var bannerToken: Long = 0L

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
        consumePendingUpdateResult()
        tray.install()
        scope.launch {
            var lastPodcastTrack: String? = null
            var lastPodcastBucket = -1
            var markedFinishedTrack: String? = null
            playback.collect { st ->
                tray.updateNowPlaying(st.currentTrack, st.isPlaying)
                val track = st.currentTrack ?: return@collect
                val posSec = (st.positionMs / 1000L).toInt()
                val durSec = (st.durationMs / 1000L).toInt()
                val bucket = posSec / 3
                if (lastPodcastTrack != track.id || bucket != lastPodcastBucket) {
                    lastPodcastTrack = track.id
                    lastPodcastBucket = bucket
                    withContext(Dispatchers.IO) {
                        if (podcastStore.findTrack(track.id) != null) {
                            podcastStore.saveProgress(track.id, posSec, durSec)
                            if (st.durationMs > 10_000L && st.positionMs >= st.durationMs - 4_000L && markedFinishedTrack != track.id) {
                                markedFinishedTrack = track.id
                                podcastStore.markFinished(track.id)
                            }
                        }
                    }
                }
            }
        }
        startWatchingRoot(File(settings.value.libraryRoot))
        if (settings.value.downloaderEnabled) {
            refreshTools()
            scope.launch(Dispatchers.IO) {
                if (toolManager.updateYtDlpIfDue(appDataDir)) {
                    withContext(Dispatchers.Main) { refreshTools() }
                }
            }
        }
        rescanLibrary(force = true)
        loadYtmHomeShelves()
        startPodcastPollingLoop()
        evaluateStartupDialogs()
        if (settings.value.lanSyncEnabled) {
            scope.launch(Dispatchers.IO) { lanSyncManager.start() }
        }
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

    fun showBanner(message: String?, durationMs: Long = 3500L) {
        val token: Long
        synchronized(bannerLock) {
            bannerJob?.cancel()
            token = ++bannerToken
            _bannerMessage.value = message
            if (message != null && durationMs > 0L) {
                bannerJob = scope.launch {
                    delay(durationMs)
                    synchronized(bannerLock) {
                        if (bannerToken == token && _bannerMessage.value == message) {
                            _bannerMessage.value = null
                        }
                    }
                }
            } else {
                bannerJob = null
            }
        }
    }

    // ---- YTM Online Search, Streaming, Auth & Radio ----------------------------------------------

    private fun ytmHeadersOrNull(): Map<String, String>? =
        (YtMusicAuth.buildHeaders(appDataDir) as? YtMusicAuth.Result.Success)?.headers

    fun loadYtmHomeShelves() {
        scope.launch(Dispatchers.IO) {
            val shelves = try {
                YtMusicBrowse.homeShelves(ytmHeadersOrNull())
            } catch (_: Exception) {
                emptyList()
            }
            _ytmHomeShelves.value = shelves
        }
    }

    fun searchYtm(rawQuery: String) {
        val q = rawQuery.trim().removePrefix("@").trim()
        if (q.isEmpty()) {
            _ytmSearchResult.value = null
            return
        }
        _ytmSearchBusy.value = true
        scope.launch(Dispatchers.IO) {
            val res = try {
                YtMusicBrowse.search(q, ytmHeadersOrNull())
            } catch (_: Exception) {
                YtMusicBrowse.SearchResult()
            }
            withContext(Dispatchers.Main) {
                _ytmSearchResult.value = res
                _ytmSearchBusy.value = false
            }
        }
    }

    suspend fun loadArtistSections(artistId: String): List<YtMusicBrowse.Section> = withContext(Dispatchers.IO) {
        try {
            YtMusicBrowse.artistSections(artistId, ytmHeadersOrNull())
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun loadSectionTracks(
        sectionId: String,
        continuation: String? = null,
        params: String? = null,
    ): YtMusicBrowse.TracksPage = withContext(Dispatchers.IO) {
        try {
            YtMusicBrowse.sectionTracks(sectionId, continuation, ytmHeadersOrNull(), params)
        } catch (_: Exception) {
            YtMusicBrowse.TracksPage(emptyList(), null)
        }
    }

    fun playYtmTracks(list: List<YtMusicBrowse.YtmTrack>, startVideoId: String) {
        val registered = list.map { ytStream.register(it) }
        val ids = registered.map { it.id }
        controller.play(ids, "${YtStream.PREFIX}$startVideoId")
    }

    fun playSimilarSongs(track: Track) {
        scope.launch(Dispatchers.IO) {
            val vid = if (YtStream.isOnline(track.id)) {
                YtStream.videoIdOf(track.id)
            } else {
                val url = LibraryScanner.readSourceUrl(File(track.id))
                MoonlightFile.extractYouTubeId(url)
            }
            if (vid == null) {
                withContext(Dispatchers.Main) { showBanner("No YouTube source link found for \"${track.title}\"") }
                return@launch
            }
            val radioTracks = try {
                YtMusicBrowse.radio(vid, ytmHeadersOrNull())
            } catch (_: Exception) {
                emptyList()
            }
            if (radioTracks.isEmpty()) {
                withContext(Dispatchers.Main) { showBanner("Could not start similar songs radio") }
                return@launch
            }
            val registered = radioTracks.map { ytStream.register(it) }
            val ids = registered.map { it.id }
            withContext(Dispatchers.Main) {
                controller.play(ids, ids.first())
                showBanner("Playing radio based on \"${track.title}\"")
            }
        }
    }

    fun downloadYtmTracks(list: List<YtMusicBrowse.YtmTrack>, playlistName: String?) {
        if (!settings.value.downloaderEnabled) {
            showBanner("Enable the downloader in Settings first")
            return
        }
        downloadEngine.enqueueBatch(list, playlistName)
        showBanner("Queued ${list.size} download(s)")
    }

    fun importYoutubeCookies(file: File) {
        val ok = YtMusicAuth.importCookies(appDataDir, file)
        _hasYtmCookies.value = YtMusicAuth.hasCookies(appDataDir)
        showBanner(if (ok) "YouTube Music cookies imported" else "Invalid Netscape cookies.txt file")
        if (ok) loadYtmHomeShelves()
    }

    fun clearYoutubeCookies() {
        YtMusicAuth.clearCookies(appDataDir)
        _hasYtmCookies.value = false
        showBanner("YouTube Music cookies cleared")
    }

    private fun prefetchAheadStreams() {
        val st = playback.value
        val ahead = (1..3).mapNotNull { st.queueIds.getOrNull(st.queueIndex + it) }
            .filter { YtStream.isOnline(it) && !ytStream.hasLink(it) }
        if (ahead.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            for (id in ahead) ytStream.resolve(id)
        }
    }

    // ---- Downloads, Tools, Spotify & .moonlight Imports ------------------------------------------

    /** Fetches yt-dlp and ffmpeg (only the missing ones) right after the user enables the downloader. */
    private fun installDownloaderTools() {
        if (_toolInstalling.value != null) return
        scope.launch(Dispatchers.IO) {
            val st = toolManager.status()
            _toolInstalling.value = "Setting up downloader..."
            var failure: String? = null
            if (st.ytdlp == null) {
                _toolInstalling.value = "Downloading yt-dlp.exe..."
                toolManager.installYtDlp { p -> _toolInstalling.value = "Downloading yt-dlp.exe (${(p * 100).toInt()}%)..." }
                    .onFailure { failure = "yt-dlp: ${it.message}" }
            }
            if (failure == null && st.ffmpeg == null) {
                _toolInstalling.value = "Downloading ffmpeg..."
                toolManager.installFfmpeg { p -> _toolInstalling.value = "Downloading ffmpeg (${(p * 100).toInt()}%)..." }
                    .onFailure { failure = "ffmpeg: ${it.message}" }
            }
            withContext(Dispatchers.Main) {
                _toolInstalling.value = null
                refreshTools()
                showBanner(failure?.let { "Downloader setup failed ($it). Toggle it off and on to retry." } ?: "Downloader ready")
            }
        }
    }

    fun refreshTools() {
        val base = toolManager.status()
        _toolStatus.value = base
        scope.launch(Dispatchers.IO) {
            val probed = toolManager.probeVersions(base)
            withContext(Dispatchers.Main) {
                _toolStatus.value = probed
            }
        }
    }

    fun installYtDlp() {
        if (_toolInstalling.value != null) return
        _toolInstalling.value = "Installing yt-dlp.exe..."
        scope.launch(Dispatchers.IO) {
            val res = toolManager.installYtDlp { pct ->
                _toolInstalling.value = "Downloading yt-dlp.exe (${(pct * 100).toInt()}%)..."
            }
            withContext(Dispatchers.Main) {
                _toolInstalling.value = null
                refreshTools()
                showBanner(res.fold({ "yt-dlp.exe installed" }, { "Install failed: ${it.message}" }))
            }
        }
    }

    fun installFfmpeg() {
        if (_toolInstalling.value != null) return
        _toolInstalling.value = "Installing ffmpeg.exe..."
        scope.launch(Dispatchers.IO) {
            val res = toolManager.installFfmpeg { pct ->
                _toolInstalling.value = "Downloading ffmpeg (${(pct * 100).toInt()}%)..."
            }
            withContext(Dispatchers.Main) {
                _toolInstalling.value = null
                refreshTools()
                showBanner(res.fold({ "ffmpeg.exe installed" }, { "Install failed: ${it.message}" }))
            }
        }
    }

    fun updateYtDlp() {
        if (_toolInstalling.value != null) return
        _toolInstalling.value = "Updating yt-dlp..."
        scope.launch(Dispatchers.IO) {
            val ok = toolManager.updateYtDlp(nightly = true)
            withContext(Dispatchers.Main) {
                _toolInstalling.value = null
                if (ok) refreshTools()
                showBanner(if (ok) "yt-dlp updated" else "yt-dlp update failed")
            }
        }
    }

    fun downloadUrlOrPlaylist(
        rawInput: String,
        titleOverride: String?,
        playlistName: String?,
        splitChapters: Boolean,
    ) {
        if (!settings.value.downloaderEnabled) {
            showBanner("Enable the downloader in Settings first")
            return
        }
        val urls = rawInput.lines().map { it.trim() }.filter { it.startsWith("http", ignoreCase = true) }
        if (urls.isEmpty()) {
            showBanner("Paste one or more YouTube / audio links")
            return
        }
        val firstPlaylist = urls.firstNotNullOfOrNull { DownloadEngine.detectPlaylistLink(it) }
        if (firstPlaylist != null && urls.size == 1) {
            _importStatus.value = "Reading YouTube playlist..."
            scope.launch(Dispatchers.IO) {
                val res = downloadEngine.fetchPlaylistInfo(firstPlaylist)
                res.fold(
                    onSuccess = { parsed -> importParsedMoonlight(parsed, playlistName?.ifBlank { null } ?: parsed.name) },
                    onFailure = { err ->
                        withContext(Dispatchers.Main) {
                            _importStatus.value = err.message ?: "Playlist read failed"
                        }
                    },
                )
            }
            return
        }
        for (url in urls) {
            downloadEngine.enqueueSong(
                url = url,
                titleOverride = if (urls.size == 1) titleOverride else null,
                playlistName = playlistName,
                splitChapters = splitChapters,
                keepChapterSource = settings.value.keepChapterSource,
            )
        }
        showBanner("Queued ${urls.size} download(s)")
    }

    fun importMoonlightFile(file: File) {
        val parsed = MoonlightFile.readFile(file)
        if (parsed == null) {
            _importStatus.value = "Not a valid .moonlight playlist file."
            return
        }
        scope.launch(Dispatchers.IO) {
            importParsedMoonlight(parsed, parsed.name)
        }
    }

    fun importMoonlightText(rawText: String) {
        val parsed = MoonlightFile.parse(rawText)
        if (parsed == null) {
            _importStatus.value = "Clipboard text does not look like a .moonlight playlist."
            return
        }
        scope.launch(Dispatchers.IO) {
            importParsedMoonlight(parsed, parsed.name)
        }
    }

    private suspend fun importParsedMoonlight(parsed: MoonlightFile.Parsed, targetPlaylist: String) {
        val owned = HashSet<String>()
        for (t in _tracks.value) {
            val url = try {
                Id3Tag.readSourceUrl(File(t.id))
            } catch (_: Exception) {
                null
            } ?: continue
            MoonlightFile.extractYouTubeId(url)?.let { owned.add(it) }
        }
        val fresh = parsed.items.filter { it.videoId != null && it.videoId !in owned }.distinctBy { it.videoId }
        val have = parsed.items.count { it.videoId != null && it.videoId in owned }
        withContext(Dispatchers.Main) {
            if (fresh.isEmpty()) {
                _importStatus.value = if (have > 0) "All $have songs are already in your library." else "No YouTube links found."
            } else {
                val ytmTracks = fresh.map {
                    YtMusicBrowse.YtmTrack(
                        title = it.title.ifEmpty { "YouTube song" },
                        artist = it.artist.ifEmpty { "Unknown" },
                        album = null,
                        duration = null,
                        videoId = it.videoId!!,
                        coverUrl = null,
                    )
                }
                downloadEngine.enqueueBatch(ytmTracks, targetPlaylist)
                _importStatus.value = "Downloading ${fresh.size} song(s) into \"$targetPlaylist\" (skipped $have already owned)."
            }
        }
    }

    fun importSpotifyUrl(urlOrUri: String) {
        if (!settings.value.downloaderEnabled) {
            showBanner("Enable the downloader in Settings first")
            return
        }
        val parsedLink = SpotifyImport.parseLink(urlOrUri.trim())
        if (parsedLink == null) {
            _importStatus.value = "Enter a valid Spotify playlist or album link."
            return
        }
        _importStatus.value = "Fetching Spotify track list..."
        scope.launch(Dispatchers.IO) {
            val parsed = SpotifyImport.fetch(parsedLink.first, parsedLink.second)
            if (parsed == null || parsed.items.isEmpty()) {
                withContext(Dispatchers.Main) {
                    _importStatus.value = "Could not load Spotify playlist (must be public)."
                }
                return@launch
            }
            val summary = SpotifyImport.matchMissing(
                parsed = parsed,
                localLibrary = _tracks.value,
                ytmHeaders = ytmHeadersOrNull(),
                onProgress = { idx, total ->
                    _importStatus.value = "Matching on YouTube Music ($idx/$total)..."
                },
            )
            withContext(Dispatchers.Main) {
                if (summary.matchedYtm.isNotEmpty()) {
                    downloadEngine.enqueueBatch(summary.matchedYtm, summary.playlistName)
                }
                _importStatus.value = "Spotify \"${summary.playlistName}\": queued ${summary.matchedYtm.size} song(s), " +
                    "skipped ${summary.alreadyOwned} owned, ${summary.unmatched.size} unmatched."
            }
        }
    }

    fun cancelDownload(id: String) = downloadEngine.cancelJob(id)
    fun cancelAllDownloads() = downloadEngine.cancelAll()
    fun clearFinishedDownloads() = downloadEngine.clearFinished()

    // ---- Podcasts --------------------------------------------------------------------------------

    private fun startPodcastPollingLoop() {
        scope.launch {
            while (isActive) {
                delay(30L * 60_000L)
                refreshPodcasts(notify = true)
            }
        }
    }

    fun addPodcastChannel(input: String) {
        if (input.isBlank() || _podcastBusy.value) return
        _podcastBusy.value = true
        scope.launch(Dispatchers.IO) {
            val res = podcastStore.addChannel(input)
            withContext(Dispatchers.Main) {
                _podcastBusy.value = false
                res.fold(
                    onSuccess = { ch -> showBanner("Followed ${ch.name}") },
                    onFailure = { e -> showBanner(e.message ?: "Could not add channel") },
                )
            }
        }
    }

    fun removePodcastChannel(channelId: String) = podcastStore.removeChannel(channelId)

    fun updatePodcastOptions(channelId: String, auto: Boolean? = null, keep: Int? = null, speed: Double? = null, notify: Boolean? = null) {
        podcastStore.updateChannelOptions(channelId, auto, keep, speed, notify)
        controller.refreshSpeed()
    }

    fun refreshPodcasts(notify: Boolean = false) {
        if (_podcastBusy.value) return
        _podcastBusy.value = true
        scope.launch(Dispatchers.IO) {
            val fresh = podcastStore.refreshAll()
            withContext(Dispatchers.Main) {
                _podcastBusy.value = false
                if (notify && fresh.isNotEmpty()) {
                    fresh.forEach { (ch, eps) ->
                        if (ch.notify) tray.showNotification("New episode: ${ch.name}", eps.first().title)
                        if (ch.auto) {
                            eps.take(3).forEach { ep -> downloadPodcastEpisode(ch, ep) }
                        }
                    }
                }
            }
        }
    }

    fun downloadPodcastEpisode(channel: PodcastStore.Channel, ep: PodcastStore.Episode) {
        if (!settings.value.downloaderEnabled) {
            showBanner("Enable the downloader in Settings first")
            return
        }
        podcastStore.setEpisodeState(channel.id, ep.videoId, "downloading")
        downloadEngine.enqueuePodcastEpisode(ep.videoId, ep.title, podcastStore.channelDir(channel.name)) { res ->
            res.fold(
                onSuccess = { file ->
                    podcastStore.setEpisodeState(channel.id, ep.videoId, "done", path = file.absolutePath)
                },
                onFailure = { err ->
                    podcastStore.setEpisodeState(channel.id, ep.videoId, "failed", message = err.message, incrementTries = true)
                },
            )
        }
    }

    fun playPodcastEpisode(channel: PodcastStore.Channel, ep: PodcastStore.Episode) {
        val tracks = channel.episodes.map { podcastStore.toTrack(channel, it) }
        val target = tracks.first { it.id == podcastStore.toTrack(channel, ep).id }
        val ids = tracks.map { it.id }
        if (ep.positionSec > 0) {
            controller.playFrom(ids, target.id, ep.positionSec * 1000L)
        } else {
            controller.play(ids, target.id)
        }
    }

    fun togglePodcastListened(channelId: String, videoId: String) {
        podcastStore.toggleListened(channelId, videoId)
    }

    // ---- Likes & Playlists -----------------------------------------------------------------------

    fun toggleLike(track: Track) {
        if (YtStream.isOnline(track.id)) return
        val nowLiked = !isLiked(track)
        ytSync.liked(track, nowLiked)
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
            rescanLibrary()
            if (_route.value is DesktopRoute.PlaylistDetail) navigate(DesktopRoute.Library)
        }
        return ok
    }

    fun addSongsToPlaylist(playlistName: String, list: List<Track>) {
        scope.launch(Dispatchers.IO) {
            var count = 0
            for (t in list) {
                val f = File(t.id)
                if (songLibrary.addSong(playlistName, t.ref, t.title, if (f.isFile) f.length() else 0L)) count++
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
                val track = _tracks.value.firstOrNull { it.ref == ref }
                val f = track?.let { File(it.id) }
                songLibrary.ensureUnsortedStateForRef(
                    ref = ref,
                    title = track?.title ?: File(ref).nameWithoutExtension,
                    size = if (f != null && f.isFile) f.length() else 0L,
                )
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

    fun hasCustomPlaylistCover(key: String): Boolean = playlistCovers.get(key) != null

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
            val matching = _playlists.value.firstOrNull { it.id == key || it.name == key }
            val keysToClear = buildList {
                add(key)
                if (matching != null) {
                    add(matching.id)
                    add(matching.name)
                }
            }.distinct()
            for (k in keysToClear) {
                playlistCovers.clear(k)
                CoverImageCache.invalidatePlaylist(k)
            }
            withContext(Dispatchers.Main) {
                refreshPlaylistsOnly()
                showBanner("Reset playlist cover")
            }
        }
    }

    fun exportMoonlightFile(name: String, description: String, list: List<Track>, destination: File? = null) {
        scope.launch(Dispatchers.IO) {
            val outFile = destination ?: BackupManager.uniqueDownloadFile(name, "moonlight")
            outFile.parentFile?.mkdirs()
            val (text, count) = MoonlightFile.build(name, description, list) { file ->
                LibraryScanner.readSourceUrl(file)
            }
            outFile.writeText(text, Charsets.UTF_8)
            withContext(Dispatchers.Main) {
                _lastSharedZip.value = outFile
                _playlistShareStatus.value =
                    "Saved ${outFile.name} ($count ${if (count == 1) "link" else "links"}) to Downloads"
                showBanner("Saved ${outFile.name} to Downloads ($count link(s))")
            }
        }
    }

    fun sharePlaylistAsMoonlight(playlist: Playlist) {
        val byRef = _tracks.value.associateBy { it.ref }
        val plTracks = playlist.songs.mapNotNull { byRef[it.ref] }
        exportMoonlightFile(playlist.name, playlist.description, plTracks)
    }

    // ---- Track Edits, MP3 Trim, Undo & File Ops --------------------------------------------------

    fun saveTrackEdit(track: Track, title: String, artist: String, album: String) {
        scope.launch(Dispatchers.IO) {
            songEdits.set(File(track.id), title, artist, album)
            withContext(Dispatchers.Main) {
                rescanLibrary(force = true)
                showBanner("Updated metadata for ${title.ifBlank { track.title }}")
            }
        }
    }

    fun resetTrackEdit(track: Track) {
        scope.launch(Dispatchers.IO) {
            songEdits.clear(File(track.id))
            withContext(Dispatchers.Main) {
                rescanLibrary(force = true)
                showBanner("Reset metadata to file tags")
            }
        }
    }

    fun revealInExplorer(track: Track) {
        revealFileInExplorer(File(track.id))
    }

    fun revealFileInExplorer(file: File) {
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
            val preLegacyKey = SongEdits.keyFor(file)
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
                songEdits.clear(file, fallbackLegacyKey = preLegacyKey)
                withContext(Dispatchers.Main) {
                    rescanLibrary(force = true)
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
        val prev = settings.value
        val prevRoot = prev.libraryRoot
        val updated = settingsStore.update(transform)
        controller.crossfadeSeconds = updated.crossfadeSeconds
        controller.pauseAtZeroVolume = updated.pauseAtZeroVolume
        if (updated.gainMode != prev.gainMode ||
            updated.loudLevel != prev.loudLevel ||
            updated.preventClipping != prev.preventClipping ||
            updated.autoAnalyse != prev.autoAnalyse
        ) {
            controller.refreshGain()
        }
        mirrorSettingsNow()
        if (updated.libraryRoot != prevRoot) {
            val newRoot = File(updated.libraryRoot)
            songMemory = SongMemory(newRoot)
            songLibrary = SongLibrary(newRoot)
            songEdits = SongEdits(File(newRoot, "song-edits.json"))
            playlistCovers = PlaylistCovers(File(newRoot, "playlist-covers"))
            trimUndo = TrimUndo(File(newRoot, ".undo"))
            toolManager = ToolManager(newRoot)
            downloadEngine = DownloadEngine(newRoot, appDataDir, toolManager) { scope.launch { rescanLibrary() } }
            podcastStore = PodcastStore(File(appDataDir, "podcasts.json"), File(newRoot, "Podcasts"))
            loudnessWorker = LoudnessWorker(
                store = loudnessStore,
                tools = toolManager,
                settingsProvider = { settings.value },
                tracksProvider = { _tracks.value },
                onGainUpdated = { controller.refreshGain() },
            )
            CoverImageCache.configure(appDataDir, newRoot)
            CoverImageCache.clear()
            refreshTools()
            startWatchingRoot(newRoot)
            rescanLibrary(force = true)
            scope.launch(Dispatchers.IO) { lanSyncManager.updateLibraryRoot(newRoot) }
        }
        if (updated.downloaderEnabled && !prev.downloaderEnabled) {
            installDownloaderTools()
        }
        if (updated.lanSyncEnabled != prev.lanSyncEnabled) {
            scope.launch(Dispatchers.IO) {
                if (updated.lanSyncEnabled) {
                    val res = lanSyncManager.start()
                    if (res.isFailure) {
                        withContext(Dispatchers.Main) {
                            showBanner("Could not turn on phone sync: ${res.exceptionOrNull()?.message ?: "unknown error"}")
                        }
                    }
                } else {
                    lanSyncManager.stop()
                }
            }
        }
    }

    // ---- Phase 7: PC-Side LAN Sync (TLS + mDNS) --------------------------------------------------

    fun setLanSyncEnabled(enabled: Boolean) {
        updateSettings { it.copy(lanSyncEnabled = enabled) }
    }

    fun startLanSyncPairing() {
        if (!settings.value.lanSyncEnabled) {
            settingsStore.update { it.copy(lanSyncEnabled = true) }
        }
        scope.launch(Dispatchers.IO) {
            val res = lanSyncManager.startPairing()
            withContext(Dispatchers.Main) {
                if (res.isFailure) {
                    showBanner("Could not start phone connection: ${res.exceptionOrNull()?.message ?: "error"}")
                }
            }
            // Keep pairing status refreshed until expiry or completion
            // Only wake up to flip the UI when the session expires; the countdown ticks in the UI itself.
            while (isActive) {
                val session = lanSyncManager.status.value.pairingSession ?: break
                val left = session.expiresAtMs - System.currentTimeMillis()
                if (left <= 0L) {
                    lanSyncManager.refreshStatus()
                    break
                }
                delay(minOf(left + 50L, 1000L))
            }
        }
    }

    fun cancelLanSyncPairing() {
        lanSyncManager.cancelPairing()
    }

    fun unpairLanSyncDevice(deviceId: String) {
        scope.launch(Dispatchers.IO) {
            if (lanSyncManager.unpairDevice(deviceId)) {
                withContext(Dispatchers.Main) { showBanner("Phone disconnected") }
            }
        }
    }

    fun updateLanSyncDeviceName(name: String) {
        scope.launch(Dispatchers.IO) {
            lanSyncManager.updateDeviceName(name)
            withContext(Dispatchers.Main) {
                showBanner("PC name updated to ${lanSyncManager.status.value.deviceName}")
            }
        }
    }

    // ---- Phase 6: Loudness, Backup/Restore, Settings Mirror, Updater & Startup ------------------

    private fun refreshPlaybackGain() {
        controller.refreshGain()
    }

    fun analyseLibraryLoudness(retryFailed: Boolean = false) {
        loudnessWorker.analyseAll(_tracks.value, retryFailed = retryFailed)
    }

    fun cancelLoudnessAnalysis() {
        loudnessWorker.cancelBatch()
    }

    fun trackLoudnessLabel(trackId: String?): String? {
        if (trackId.isNullOrBlank() || YtStream.isOnline(trackId)) return null
        val res = loudnessStore.get(File(trackId)) ?: return null
        return String.format(Locale.ROOT, "%.1f LUFS • %.1f dBTP", res.lufs, res.peakDb)
    }

    fun mirrorSettingsNow() {
        val cur = settings.value
        val channels = podcastStore.channels.value.map {
            SettingsMirror.ChannelEntry(it.id, it.name, it.auto, it.wifiOnly, it.keep, it.speed)
        }
        scope.launch(Dispatchers.IO) {
            SettingsMirror.write(File(cur.libraryRoot), cur, channels)
        }
    }

    fun createBackupZip(destFile: File) {
        val root = File(settings.value.libraryRoot)
        val cur = settings.value
        val channels = podcastStore.channels.value.map {
            SettingsMirror.ChannelEntry(it.id, it.name, it.auto, it.wifiOnly, it.keep, it.speed)
        }
        scope.launch(Dispatchers.IO) {
            _backupStatus.value = "Packing library..."
            SettingsMirror.write(root, cur, channels)
            val res = BackupManager.createBackup(root, destFile) { msg ->
                _backupStatus.value = msg
            }
            _backupStatus.value = res.fold(
                onSuccess = { "Backup saved: ${it.archive.name} (${it.songCount} songs, ${it.playlistCount} playlists)" },
                onFailure = { "Backup failed: ${it.message}" },
            )
        }
    }

    fun sharePlaylistAsZip(playlist: Playlist) {
        val root = File(settings.value.libraryRoot)
        scope.launch(Dispatchers.IO) {
            _lastSharedZip.value = null
            _playlistShareStatus.value = "Packing \"${playlist.name}\"..."
            val res = BackupManager.sharePlaylistZip(root, playlist) { msg ->
                _playlistShareStatus.value = msg
            }
            res.fold(
                onSuccess = { r ->
                    _lastSharedZip.value = r.archive
                    _playlistShareStatus.value =
                        "Saved ${r.archive.name} (${r.songCount} ${if (r.songCount == 1) "song" else "songs"}) to Downloads"
                },
                onFailure = { err ->
                    _playlistShareStatus.value = "Share failed: ${err.message}"
                },
            )
        }
    }

    fun restoreBackupZip(zipFile: File) {
        val root = File(settings.value.libraryRoot)
        scope.launch(Dispatchers.IO) {
            _backupStatus.value = "Restoring from ${zipFile.name}..."
            val res = BackupManager.restoreBackup(zipFile, root) { msg ->
                _backupStatus.value = msg
            }
            val msg = res.fold(
                onSuccess = { r ->
                    if (r.restoredComposeSettings) {
                        SettingsMirror.read(root, settings.value)?.let { snap ->
                            withContext(Dispatchers.Main) {
                                settingsStore.update { snap.updated.copy(libraryRoot = root.absolutePath) }
                                controller.crossfadeSeconds = snap.updated.crossfadeSeconds
                                controller.pauseAtZeroVolume = snap.updated.pauseAtZeroVolume
                                controller.refreshGain()
                            }
                        }
                    }
                    withContext(Dispatchers.Main) { rescanLibrary() }
                    "Restored ${r.songCount} song(s), ${r.playlistCount} playlist(s), ${r.coverCount} cover(s)."
                },
                onFailure = { "Restore failed: ${it.message}" },
            )
            _backupStatus.value = msg
        }
    }

    private fun consumePendingUpdateResult() {
        val updatesDir = File(appDataDir, "updates")
        val res = AppUpdater.readAndConsumeUpdateResult(updatesDir) ?: return
        when (res.status) {
            "ok" -> {
                if (res.targetVersion.isNotBlank() && AppUpdater.isNewer(res.targetVersion, AppVersion.CURRENT)) {
                    _updateStatus.value = "Installer finished, but Moonlight is still v${AppVersion.CURRENT}. Check updates\\msi-install.log."
                } else {
                    AppUpdater.cleanUpdatesDir(updatesDir)
                    _updateStatus.value = "Updated to v${AppVersion.CURRENT}."
                }
            }
            "failed" -> {
                _updateStatus.value = res.message.ifBlank { "Update failed (exit ${res.exitCode})." }
            }
        }
    }

    fun checkForUpdates(silentIfUpToDate: Boolean = false) {
        scope.launch(Dispatchers.IO) {
            _updateStatus.value = "Checking GitHub Releases..."
            val res = AppUpdater.checkLatest()
            res.fold(
                onSuccess = { rel ->
                    if (rel != null && AppUpdater.isNewer(rel.tag, AppVersion.CURRENT)) {
                        _updateRelease.value = rel
                        val updatesDir = File(appDataDir, "updates")
                        val existing = rel.asset?.let { AppUpdater.findVerifiedExistingAsset(it, updatesDir) }
                        if (existing != null) {
                            _downloadedUpdateFile.value = existing
                            _updateStatus.value = "Verified ${existing.name}. Ready to install and restart."
                        } else {
                            _updateStatus.value = "Update available: ${rel.tag}"
                        }
                    } else {
                        if (!silentIfUpToDate) {
                            _updateStatus.value = "Up to date (v${AppVersion.CURRENT})."
                        } else {
                            _updateStatus.value = ""
                        }
                    }
                },
                onFailure = { err ->
                    _updateStatus.value = if (silentIfUpToDate) "" else "Update check failed: ${err.message}"
                },
            )
        }
    }

    fun downloadUpdate(release: AppUpdater.ReleaseInfo) {
        val asset = release.asset ?: return
        if (!_updateDownloading.compareAndSet(expect = false, update = true)) return
        scope.launch(Dispatchers.IO) {
            try {
                val destDir = File(appDataDir, "updates")
                _updateStatus.value = "Downloading ${asset.name}..."
                val res = AppUpdater.downloadAndVerify(asset, destDir) { p ->
                    val pct = (p * 100f).toInt()
                    _updateStatus.value = "Downloading ${asset.name} ($pct%)..."
                }
                res.fold(
                    onSuccess = { file ->
                        _downloadedUpdateFile.value = file
                        _updateStatus.value = "Verified ${file.name}. Ready to install and restart."
                    },
                    onFailure = { err ->
                        _updateStatus.value = "Update download failed: ${err.message}"
                    },
                )
            } finally {
                _updateDownloading.value = false
            }
        }
    }

    /**
     * Launches the detached external Windows updater component, then exits Moonlight cleanly so zero
     * installation files remain locked while the MSI/EXE update applies and relaunches the app.
     */
    fun installDownloadedUpdate(file: File) {
        scope.launch(Dispatchers.IO) {
            val updatesDir = File(appDataDir, "updates")
            val rel = _updateRelease.value
            val isWindows = (System.getProperty("os.name") ?: "").contains("win", ignoreCase = true)
            if (isWindows) {
                _updateStatus.value = "Starting Moonlight Updater..."
                val ext = AppUpdater.launchExternalUpdater(
                    updatesDir = updatesDir,
                    installerFile = file,
                    targetVersion = rel?.tag,
                    fallbackAsset = if (file.name.endsWith(".msi", true)) rel?.fallbackAsset else null,
                )
                if (ext.isSuccess) {
                    _updateStatus.value = "Closing Moonlight to apply the update..."
                    withContext(Dispatchers.Main) {
                        release()
                        onExitApp()
                    }
                    return@launch
                }
                _updateStatus.value = "Could not launch external updater: ${ext.exceptionOrNull()?.message}"
                return@launch
            }

            val launched = AppUpdater.launchInstaller(file)
            if (launched.isSuccess) {
                _updateStatus.value = "Installer started. Follow the installer prompts to finish updating."
            } else {
                _updateStatus.value = "Could not launch installer: ${launched.exceptionOrNull()?.message}"
            }
        }
    }

    fun dismissUpdatePrompt() {
        _updateRelease.value = null
    }

    private fun evaluateStartupDialogs() {
        if (_pendingCrashReport.value != null) return
        val st = startupPrefs.load()
        when {
            !st.welcomeDone && settings.value.userName.isBlank() -> {
                _showWelcomeDialog.value = true
            }
            st.whatsNewSeen == null -> {
                startupPrefs.save(st.copy(whatsNewSeen = AppVersion.CURRENT))
            }
            st.whatsNewSeen != AppVersion.CURRENT -> {
                _showWhatsNewDialog.value = true
            }
        }
    }

    fun completeWelcome(name: String) {
        val cleaned = name.trim().take(16)
        if (cleaned.isNotEmpty()) {
            updateSettings { it.copy(userName = cleaned) }
        }
        val st = startupPrefs.load()
        startupPrefs.save(st.copy(welcomeDone = true, whatsNewSeen = st.whatsNewSeen ?: AppVersion.CURRENT))
        _showWelcomeDialog.value = false
    }

    fun openWhatsNew() {
        _showWhatsNewDialog.value = true
    }

    fun dismissWhatsNew() {
        val st = startupPrefs.load()
        startupPrefs.save(st.copy(whatsNewSeen = AppVersion.CURRENT))
        _showWhatsNewDialog.value = false
    }

    fun dismissCrashReport() {
        CrashReporter.clearPendingCrash(appDataDir)
        _pendingCrashReport.value = null
        evaluateStartupDialogs()
    }

    fun rescanLibrary(force: Boolean = false) {
        if (!force && _scanning.value && scanGeneration.get() > 0L) return
        val gen = scanGeneration.incrementAndGet()
        _scanning.value = true
        _moonPhase.value = MoonPhase.now()
        val root = File(settings.value.libraryRoot)
        val cacheFile = File(appDataDir, "library-cache.json")
        scope.launch {
            try {
                val (scannedTracks, scannedPlaylists) = withContext(Dispatchers.IO) {
                    songMemory.load()
                    val scanner = LibraryScanner(root, cacheFile)
                    val t = scanner.scan()
                    val p = songLibrary.readPlaylists()
                    t to p
                }
                if (scanGeneration.get() == gen) {
                    _tracks.value = scannedTracks
                    _playlists.value = scannedPlaylists
                    refreshMemoryFlows()
                    controller.setLibrary(scannedTracks)
                    CoverImageCache.clearNegativeEntries()
                    CoverImageCache.bumpRevision()
                }
            } finally {
                if (scanGeneration.get() == gen) {
                    _scanning.value = false
                }
            }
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

    /** Fast, non-blocking audio mute executed on close before disposing the window. */
    fun prepareImmediateClose() {
        try {
            backend.setVolume(0f)
        } catch (_: Exception) {
        }
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        synchronized(bannerLock) { bannerJob?.cancel() }
        // Uninstall tray icon first so it never lingers as a ghost icon if shutdown hits the watchdog.
        tray.uninstall()
        loudnessWorker.cancelBatch()
        lanSyncManager.stop(asyncMdns = true)
        watcher?.close()
        watcher = null
        controller.release()
        try {
            val cur = settings.value
            val channels = podcastStore.channels.value.map {
                SettingsMirror.ChannelEntry(it.id, it.name, it.auto, it.wifiOnly, it.keep, it.speed)
            }
            SettingsMirror.write(File(cur.libraryRoot), cur, channels)
        } catch (_: Exception) {
        }
        scope.cancel()
    }
}
