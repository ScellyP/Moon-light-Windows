package com.scell.moonlight.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowScope
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.scell.moonlight.desktop.state.CoverImageCache
import com.scell.moonlight.desktop.state.CrashReporter
import com.scell.moonlight.desktop.state.DesktopAppState
import com.scell.moonlight.desktop.state.DesktopRoute
import com.scell.moonlight.desktop.state.RightPanelTab
import com.scell.moonlight.desktop.state.SingleInstanceGuard
import com.scell.moonlight.desktop.state.WhatsNewParser
import com.scell.moonlight.desktop.theme.LocalDesktopTint
import com.scell.moonlight.desktop.theme.MoonlightDesktopTheme
import com.scell.moonlight.desktop.theme.rememberDesktopTint
import com.scell.moonlight.desktop.ui.components.BottomPlayerBar
import com.scell.moonlight.desktop.ui.components.CustomTitleBar
import com.scell.moonlight.desktop.ui.components.FullscreenNowPlaying
import com.scell.moonlight.desktop.ui.components.KeyboardShortcutsOverlay
import com.scell.moonlight.desktop.ui.components.LeftSidebar
import com.scell.moonlight.desktop.ui.components.LocalTextInputFocus
import com.scell.moonlight.desktop.ui.components.PhoneSyncOverlay
import com.scell.moonlight.desktop.ui.components.RightPanel
import com.scell.moonlight.desktop.ui.components.Starfield
import com.scell.moonlight.desktop.ui.components.TextInputFocusTracker
import com.scell.moonlight.desktop.ui.components.trackTextInputFocus
import com.scell.moonlight.desktop.ui.screens.ArtistBrowseScreen
import com.scell.moonlight.desktop.ui.screens.DetailScreen
import com.scell.moonlight.desktop.ui.screens.DownloadsScreen
import com.scell.moonlight.desktop.ui.screens.DuplicateReviewScreen
import com.scell.moonlight.desktop.ui.screens.HomeScreen
import com.scell.moonlight.desktop.ui.screens.LibraryScreen
import com.scell.moonlight.desktop.ui.screens.PodcastsScreen
import com.scell.moonlight.desktop.ui.screens.SearchNavAction
import com.scell.moonlight.desktop.ui.screens.SearchNavSignal
import com.scell.moonlight.desktop.ui.screens.SearchScreen
import com.scell.moonlight.desktop.ui.screens.SettingsView
import com.scell.moonlight.library.SongSearch
import com.scell.moonlight.model.MoonlightInfo
import com.scell.moonlight.model.Track
import org.jetbrains.skia.Image as SkiaImage
import java.awt.Cursor
import javax.swing.UIManager

fun loadResourcePainter(path: String): Painter {
    val bytes = Thread.currentThread().contextClassLoader
        .getResourceAsStream(path)
        ?.use { it.readBytes() }
        ?: error("Missing resource: $path")
    return BitmapPainter(SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap())
}

private fun monitorWorkArea(window: java.awt.Window): java.awt.Rectangle {
    val gc = window.graphicsConfiguration
        ?: java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration
    val b = gc.bounds
    val insets = java.awt.Toolkit.getDefaultToolkit().getScreenInsets(gc)
    return java.awt.Rectangle(
        b.x + insets.left,
        b.y + insets.top,
        (b.width - insets.left - insets.right).coerceAtLeast(320),
        (b.height - insets.top - insets.bottom).coerceAtLeast(240),
    )
}

fun main() {
    val singleInstance = SingleInstanceGuard.acquire() ?: return
    try {
        UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName())
    } catch (_: Exception) {
    }
    CrashReporter.install()
    application {
        val windowState = rememberWindowState(
            placement = WindowPlacement.Maximized,
            size = DpSize(1280.dp, 820.dp),
            position = WindowPosition(Alignment.Center),
        )
        val appIcon = remember { loadResourcePainter("icons/moonlight.png") }
        var activeWindow by remember { mutableStateOf<java.awt.Window?>(null) }
        val closing = remember { java.util.concurrent.atomic.AtomicBoolean(false) }

        fun bringWindowToFront() {
            javax.swing.SwingUtilities.invokeLater {
                windowState.isMinimized = false
                activeWindow?.let { w ->
                    w.isVisible = true
                    if (w is java.awt.Frame) {
                        w.extendedState = w.extendedState and java.awt.Frame.ICONIFIED.inv()
                    }
                    // Windows blocks focus stealing unless briefly nudged on top.
                    val wasOnTop = w.isAlwaysOnTop
                    w.isAlwaysOnTop = true
                    w.toFront()
                    w.requestFocus()
                    w.isAlwaysOnTop = wasOnTop
                }
            }
        }

        remember(singleInstance) {
            singleInstance.setOnActivate { bringWindowToFront() }
            true
        }

        lateinit var appState: DesktopAppState
        fun closeApp() {
            if (!closing.compareAndSet(false, true)) return
            // Hide & dispose immediately on the UI thread BEFORE any audio/tray/network teardown.
            activeWindow?.let { w ->
                try {
                    w.isVisible = false
                    w.dispose()
                } catch (_: Exception) {
                }
            }
            singleInstance.close()
            appState.prepareImmediateClose()
            // Hard watchdog guarantees the process can never linger even if a native/network call stalls.
            Thread({
                try {
                    Thread.sleep(1500L)
                } catch (_: InterruptedException) {
                }
                Runtime.getRuntime().halt(0)
            }, "moonlight-shutdown-watchdog").apply {
                isDaemon = true
                start()
            }
            Thread({
                try {
                    appState.release()
                } catch (_: Throwable) {
                } finally {
                    try {
                        exitApplication()
                    } catch (_: Throwable) {
                    }
                    Runtime.getRuntime().halt(0)
                }
            }, "moonlight-shutdown").apply {
                isDaemon = true
                start()
            }
        }

        appState = remember {
            DesktopAppState(
                onShowWindow = { bringWindowToFront() },
                onExitApp = { closeApp() },
            )
        }

        DisposableEffect(Unit) {
            onDispose {
                singleInstance.close()
                if (!closing.get()) appState.release()
            }
        }

        val settings by appState.settings.collectAsState()
        val playback by appState.playback.collectAsState()
        val tint = rememberDesktopTint(
            trackId = playback.currentTrack?.id,
            settings = settings,
            loadCoverBytes = { id ->
                if (id.startsWith("yt:")) {
                    appState.ytStream.coverUrl(id)?.let(CoverImageCache::loadRemoteBytes)
                } else {
                    CoverImageCache.loadBytes(id)
                }
            },
        )

        Window(
            onCloseRequest = { closeApp() },
            state = windowState,
            undecorated = true,
            title = MoonlightInfo.APP_NAME,
            icon = appIcon,
        ) {
            activeWindow = window
            val isFullscreen by appState.fullscreenNowPlaying.collectAsState()
            var placementBeforeFullscreen by remember { mutableStateOf(WindowPlacement.Maximized) }
            var boundsBeforeFullscreen by remember { mutableStateOf<java.awt.Rectangle?>(null) }

            fun syncMaximizedBounds() {
                if (isFullscreen || windowState.placement != WindowPlacement.Maximized) return
                val work = monitorWorkArea(window)
                window.maximizedBounds = work
                if (window.bounds != work) {
                    window.bounds = work
                }
            }
            remember(window) {
                syncMaximizedBounds()
                true
            }
            var wasFullscreen by remember { mutableStateOf(false) }
            LaunchedEffect(isFullscreen) {
                if (isFullscreen) {
                    wasFullscreen = true
                    placementBeforeFullscreen = windowState.placement
                    boundsBeforeFullscreen = window.bounds
                    val gc = window.graphicsConfiguration
                        ?: java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration
                    windowState.placement = WindowPlacement.Fullscreen
                    javax.swing.SwingUtilities.invokeLater {
                        window.bounds = gc.bounds
                    }
                } else if (wasFullscreen) {
                    wasFullscreen = false
                    windowState.placement = placementBeforeFullscreen
                    javax.swing.SwingUtilities.invokeLater {
                        if (placementBeforeFullscreen == WindowPlacement.Maximized) {
                            syncMaximizedBounds()
                        } else {
                            boundsBeforeFullscreen?.let { window.bounds = it }
                        }
                    }
                }
            }
            LaunchedEffect(windowState.placement) {
                if (!isFullscreen && windowState.placement == WindowPlacement.Maximized) {
                    javax.swing.SwingUtilities.invokeLater { syncMaximizedBounds() }
                }
            }
            DisposableEffect(window) {
                val listener = object : java.awt.event.WindowAdapter() {
                    override fun windowOpened(e: java.awt.event.WindowEvent?) {
                        javax.swing.SwingUtilities.invokeLater { syncMaximizedBounds() }
                    }

                    override fun windowStateChanged(e: java.awt.event.WindowEvent?) {
                        if (windowState.placement == WindowPlacement.Maximized) {
                            javax.swing.SwingUtilities.invokeLater { syncMaximizedBounds() }
                        }
                    }
                }
                window.addWindowListener(listener)
                window.addWindowStateListener(listener)
                onDispose {
                    window.removeWindowListener(listener)
                    window.removeWindowStateListener(listener)
                }
            }
            MoonlightDesktopTheme(darkTheme = !settings.lightMode, tint = tint) {
                MoonlightDesktopApp(
                    windowState = windowState,
                    appIcon = appIcon,
                    appState = appState,
                    onClose = { closeApp() },
                )
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun WindowScope.MoonlightDesktopApp(
    windowState: WindowState,
    appIcon: Painter,
    appState: DesktopAppState,
    onClose: () -> Unit,
) {
    val tint = LocalDesktopTint.current
    val settings by appState.settings.collectAsState()
    val playback by appState.playback.collectAsState()
    val tracks by appState.tracks.collectAsState()
    val playlists by appState.playlists.collectAsState()
    val likedRefs by appState.likedRefs.collectAsState()
    val recentRefs by appState.recentRefs.collectAsState()
    val scanning by appState.scanning.collectAsState()
    val moonPhase by appState.moonPhase.collectAsState()
    val route by appState.route.collectAsState()
    val canGoBack by appState.canGoBack.collectAsState()
    val canGoForward by appState.canGoForward.collectAsState()
    val searchQuery by appState.searchQuery.collectAsState()
    val recentSearches by appState.recentSearches.collectAsState()
    val duplicates by appState.duplicates.collectAsState()
    val duplicateBusy by appState.duplicateBusy.collectAsState()
    val duplicateStatus by appState.duplicateStatus.collectAsState()
    val coverFitStatus by appState.coverFitStatus.collectAsState()
    val bannerMessage by appState.bannerMessage.collectAsState()
    val showRightPanel by appState.showRightPanel.collectAsState()
    val rightPanelTab by appState.rightPanelTab.collectAsState()
    val fullscreen by appState.fullscreenNowPlaying.collectAsState()
    val sidebarCollapsed by appState.sidebarCollapsed.collectAsState()
    val downloadJobs by appState.downloadJobs.collectAsState()
    val podcastChannels by appState.podcastChannels.collectAsState()
    val toolStatus by appState.toolStatus.collectAsState()
    val toolInstalling by appState.toolInstalling.collectAsState()
    val hasYtmCookies by appState.hasYtmCookies.collectAsState()
    val ytmHomeShelves by appState.ytmHomeShelves.collectAsState()
    val ytmSearchResult by appState.ytmSearchResult.collectAsState()
    val ytmSearchBusy by appState.ytmSearchBusy.collectAsState()
    val importStatus by appState.importStatus.collectAsState()
    val podcastBusy by appState.podcastBusy.collectAsState()
    val loudnessProgress by appState.loudnessProgress.collectAsState()
    val backupStatus by appState.backupStatus.collectAsState()
    val playlistShareStatus by appState.playlistShareStatus.collectAsState()
    val lastSharedZip by appState.lastSharedZip.collectAsState()
    val updateRelease by appState.updateRelease.collectAsState()
    val updateStatus by appState.updateStatus.collectAsState()
    val updateDownloading by appState.updateDownloading.collectAsState()
    val downloadedUpdateFile by appState.downloadedUpdateFile.collectAsState()
    val syncStatus by appState.syncStatus.collectAsState()
    val pendingCrash by appState.pendingCrashReport.collectAsState()
    val showWelcome by appState.showWelcomeDialog.collectAsState()
    val showWhatsNew by appState.showWhatsNewDialog.collectAsState()

    val rootFocus = remember { FocusRequester() }
    val searchFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val textFocusTracker = remember { TextInputFocusTracker() }
    var searchSignalSeq by remember { mutableLongStateOf(0L) }
    var searchNavSignal by remember { mutableStateOf<SearchNavSignal?>(null) }
    var showCredits by remember { mutableStateOf(false) }
    var showPhoneSync by remember { mutableStateOf(false) }
    var showShortcuts by remember { mutableStateOf(false) }
    var leftSidebarWidth by remember { mutableStateOf(248.dp) }
    var rightPanelWidth by remember { mutableStateOf(308.dp) }

    LaunchedEffect(Unit) {
        try {
            rootFocus.requestFocus()
        } catch (_: Exception) {
        }
    }

    fun sendSearchNav(action: SearchNavAction) {
        if (route !is DesktopRoute.Search) appState.navigate(DesktopRoute.Search)
        searchNavSignal = SearchNavSignal(++searchSignalSeq, action)
    }

    val tracksByRef = remember(tracks) { tracks.associateBy { it.ref } }
    val likedTracks = remember(tracksByRef, likedRefs) { likedRefs.mapNotNull { tracksByRef[it] } }
    val recentTracks = remember(tracksByRef, recentRefs) { recentRefs.mapNotNull { tracksByRef[it] } }

    val anyDialogOpen = showCredits || pendingCrash != null || showWelcome || showWhatsNew || (updateRelease != null && route != DesktopRoute.Settings)
    val anyOverlayOpen = anyDialogOpen || showPhoneSync || showShortcuts

    val frameModifier = Modifier
        .fillMaxSize()
        .focusRequester(rootFocus)
        .focusable()
        .background(tint.frameBg)
        .then(
            if (windowState.placement == WindowPlacement.Floating) {
                Modifier.border(1.dp, tint.hoverBg)
            } else {
                Modifier
            },
        )
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when {
                event.key == Key.Escape -> {
                    when {
                        showShortcuts -> { showShortcuts = false; true }
                        showPhoneSync -> { showPhoneSync = false; true }
                        fullscreen -> { appState.setFullscreenNowPlaying(false); true }
                        textFocusTracker.isFocused -> {
                            focusManager.clearFocus()
                            try { rootFocus.requestFocus() } catch (_: Exception) {}
                            true
                        }
                        else -> false
                    }
                }
                event.key == Key.F11 -> {
                    appState.setFullscreenNowPlaying(!fullscreen); true
                }
                event.key == Key.F1 -> {
                    showShortcuts = !showShortcuts; true
                }
                event.isCtrlPressed && (event.key == Key.F || event.key == Key.K) -> {
                    showShortcuts = false
                    showPhoneSync = false
                    if (fullscreen) appState.setFullscreenNowPlaying(false)
                    searchFocus.requestFocus(); true
                }
                event.isCtrlPressed && event.key == Key.Comma -> {
                    showShortcuts = false
                    showPhoneSync = false
                    if (fullscreen) appState.setFullscreenNowPlaying(false)
                    appState.navigate(DesktopRoute.Settings); true
                }
                event.isAltPressed && event.key == Key.DirectionLeft -> {
                    appState.goBack(); true
                }
                event.isAltPressed && event.key == Key.DirectionRight -> {
                    appState.goForward(); true
                }
                !textFocusTracker.isFocused && event.isCtrlPressed && event.key == Key.DirectionRight -> {
                    appState.controller.next(); true
                }
                !textFocusTracker.isFocused && event.isCtrlPressed && event.key == Key.DirectionLeft -> {
                    appState.controller.previous(); true
                }
                !textFocusTracker.isFocused && event.isCtrlPressed && event.key == Key.DirectionUp -> {
                    appState.controller.setVolume(playback.volume + 0.05f); true
                }
                !textFocusTracker.isFocused && event.isCtrlPressed && event.key == Key.DirectionDown -> {
                    appState.controller.setVolume(playback.volume - 0.05f); true
                }
                // Media keys fallback
                event.key == Key.MediaPlayPause -> {
                    appState.controller.togglePlay(); true
                }
                event.key == Key.MediaNext -> {
                    appState.controller.next(); true
                }
                event.key == Key.MediaPrevious -> {
                    appState.controller.previous(); true
                }
                event.key == Key.MediaStop -> {
                    appState.controller.pause(); true
                }
                // Non-modifier playback & app shortcuts (in Preview so focused buttons/chips don't swallow Spacebar)
                !textFocusTracker.isFocused && !anyOverlayOpen && !event.isMetaPressed -> when {
                    route is DesktopRoute.Search && searchQuery.isNotBlank() && event.key == Key.DirectionDown -> {
                        sendSearchNav(SearchNavAction.STEP_DOWN); true
                    }
                    route is DesktopRoute.Search && searchQuery.isNotBlank() && event.key == Key.DirectionUp -> {
                        sendSearchNav(SearchNavAction.STEP_UP); true
                    }
                    route is DesktopRoute.Search && searchQuery.isNotBlank() && event.key == Key.Enter -> {
                        sendSearchNav(SearchNavAction.ACTIVATE); true
                    }
                    (event.key == Key.Spacebar || event.key == Key.K) && !event.isCtrlPressed && !event.isAltPressed -> {
                        appState.controller.togglePlay(); true
                    }
                    event.key == Key.J && !event.isCtrlPressed && !event.isAltPressed -> {
                        appState.controller.seekTo((playback.positionMs - 10_000L).coerceAtLeast(0L)); true
                    }
                    event.key == Key.N && !event.isCtrlPressed && !event.isAltPressed -> {
                        appState.controller.next(); true
                    }
                    event.key == Key.P && !event.isCtrlPressed && !event.isAltPressed -> {
                        appState.controller.previous(); true
                    }
                    event.key == Key.DirectionRight && !event.isCtrlPressed && !event.isAltPressed -> {
                        appState.controller.seekTo(playback.positionMs + 5000L); true
                    }
                    event.key == Key.DirectionLeft && !event.isCtrlPressed && !event.isAltPressed -> {
                        appState.controller.seekTo((playback.positionMs - 5000L).coerceAtLeast(0L)); true
                    }
                    event.key == Key.S && !event.isCtrlPressed && !event.isAltPressed -> {
                        appState.controller.toggleShuffle(); true
                    }
                    event.key == Key.R && !event.isCtrlPressed && !event.isAltPressed -> {
                        appState.controller.cycleRepeat(); true
                    }
                    event.key == Key.L && !event.isCtrlPressed && !event.isAltPressed -> {
                        playback.currentTrack?.let { appState.toggleLike(it) }; true
                    }
                    event.key == Key.M && !event.isCtrlPressed && !event.isAltPressed -> {
                        appState.controller.setVolume(if (playback.volume > 0f) 0f else 0.8f); true
                    }
                    event.key == Key.Q && !event.isCtrlPressed && !event.isAltPressed -> {
                        appState.toggleRightPanel(RightPanelTab.QUEUE); true
                    }
                    ((event.isShiftPressed && event.key == Key.Slash) || event.utf16CodePoint == '?'.code) &&
                        !event.isCtrlPressed && !event.isAltPressed -> {
                        showShortcuts = true; true
                    }
                    else -> false
                }
                else -> false
            }
        }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val ev = awaitPointerEvent()
                    if (ev.type == PointerEventType.Press) {
                        when (ev.button) {
                            PointerButton.Back -> appState.goBack()
                            PointerButton.Forward -> appState.goForward()
                            else -> Unit
                        }
                    }
                }
            }
        }

    CompositionLocalProvider(LocalTextInputFocus provides textFocusTracker) {
    Box(modifier = frameModifier) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CustomTitleBar(
                windowState = windowState,
                appIcon = appIcon,
                canGoBack = canGoBack,
                canGoForward = canGoForward,
                searchQuery = searchQuery,
                moonPhase = moonPhase,
                scanning = scanning,
                syncStatus = syncStatus,
                searchFocusRequester = searchFocus,
                onBack = appState::goBack,
                onForward = appState::goForward,
                onSearchChange = appState::setSearchQuery,
                onSearchStep = { delta ->
                    sendSearchNav(if (delta >= 0) SearchNavAction.STEP_DOWN else SearchNavAction.STEP_UP)
                },
                onSearchActivate = { sendSearchNav(SearchNavAction.ACTIVATE) },
                onRescan = appState::rescanLibrary,
                onOpenLanSync = { showPhoneSync = true },
                onOpenSettings = { appState.navigate(DesktopRoute.Settings) },
                onClose = onClose,
            )

            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val minCenterWidth = 360.dp
                val dividerWidth = 8.dp
                val handlesTotal = dividerWidth + if (showRightPanel) dividerWidth else 0.dp
                val clampedRightWidth = if (showRightPanel) {
                    rightPanelWidth.coerceIn(
                        240.dp,
                        (maxWidth - (if (sidebarCollapsed) 72.dp else 180.dp) - minCenterWidth - handlesTotal)
                            .coerceAtLeast(240.dp),
                    )
                } else {
                    0.dp
                }
                val maxLeftWidth = (maxWidth - clampedRightWidth - minCenterWidth - handlesTotal)
                    .coerceAtLeast(180.dp)
                val clampedLeftWidth = leftSidebarWidth.coerceIn(180.dp, maxLeftWidth.coerceAtMost(480.dp))
                val currentLeftFootprint = if (sidebarCollapsed) 72.dp else clampedLeftWidth
                val maxRightWidth = (maxWidth - currentLeftFootprint - minCenterWidth - handlesTotal)
                    .coerceAtLeast(240.dp)
                val density = LocalDensity.current

                Row(modifier = Modifier.fillMaxSize()) {
                    LeftSidebar(
                        activeRoute = route,
                        collapsed = sidebarCollapsed,
                        expandedWidth = clampedLeftWidth,
                        settings = settings,
                        playlists = playlists,
                        tracks = tracks,
                        onToggleCollapse = appState::toggleSidebarCollapsed,
                        onNavigate = appState::navigate,
                        onCreatePlaylist = { name, desc -> appState.createPlaylist(name, desc) },
                    )

                    PaneResizeHandle(
                        enabled = !sidebarCollapsed,
                        onDragDeltaPx = { dx ->
                            val deltaDp = (dx / density.density).dp
                            val cap = maxLeftWidth.coerceAtMost(480.dp)
                            leftSidebarWidth = (leftSidebarWidth.coerceIn(180.dp, cap) + deltaDp)
                                .coerceIn(180.dp, cap)
                        },
                    )

                    // Main Content Panel
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(tint.headerWash, tint.panelBg, tint.panelBg),
                                ),
                            ),
                    ) {
                    if (!fullscreen) {
                        Starfield(settings = settings)
                    }

                    Crossfade(targetState = route, animationSpec = tween(180)) { current ->
                        when (current) {
                            DesktopRoute.Home -> HomeScreen(
                                userName = settings.userName,
                                moonPhase = moonPhase,
                                tracks = tracks,
                                playlists = playlists,
                                likedRefs = likedRefs,
                                recentRefs = recentRefs,
                                scanning = scanning,
                                podcastChannels = podcastChannels,
                                ytmHomeShelves = ytmHomeShelves,
                                onPlayPodcastEpisode = appState::playPodcastEpisode,
                                onPlayYtmTracks = appState::playYtmTracks,
                                onNavigate = appState::navigate,
                                onPlayIds = appState.controller::play,
                                onRescan = appState::rescanLibrary,
                            )
                            DesktopRoute.Search -> SearchScreen(
                                query = searchQuery,
                                tracks = tracks,
                                playlists = playlists,
                                recentTracks = recentTracks,
                                recentSearches = recentSearches,
                                ytmSearchResult = ytmSearchResult,
                                ytmSearchBusy = ytmSearchBusy,
                                navSignal = searchNavSignal,
                                onSearchYtm = appState::searchYtm,
                                onPlayYtmTracks = appState::playYtmTracks,
                                onDownloadYtmTrack = { yt -> appState.downloadYtmTracks(listOf(yt), null) },
                                onSelectRecent = appState::setSearchQuery,
                                onCommitSearch = appState::commitSearchQuery,
                                onNavigate = appState::navigate,
                                onPlayIds = appState.controller::play,
                            )
                            DesktopRoute.Library -> LibraryScreen(
                                tracks = tracks,
                                playlists = playlists,
                                likedTracks = likedTracks,
                                recentTracks = recentTracks,
                                scanning = scanning,
                                onNavigate = appState::navigate,
                                onPlayIds = appState.controller::play,
                                onOpenDuplicates = {
                                    appState.scanDuplicates()
                                    appState.navigate(DesktopRoute.Duplicates)
                                },
                            )
                            DesktopRoute.Duplicates -> DuplicateReviewScreen(
                                duplicates = duplicates,
                                busy = duplicateBusy,
                                status = duplicateStatus,
                                onScan = appState::scanDuplicates,
                                onMerge = appState::mergeCurrentDuplicate,
                                onKeepBoth = appState::keepBothCurrentDuplicate,
                            )
                            DesktopRoute.AllSongs -> DetailScreenForCollection(
                                badge = "Library",
                                title = "All Songs",
                                description = "${tracks.size} ${if (tracks.size == 1) "star" else "stars"} in your sky",
                                coverKey = "@all",
                                placeholderIcon = Icons.Default.MusicNote,
                                list = tracks,
                                appState = appState,
                                playlists = playlists,
                                currentTrackId = playback.currentTrack?.id,
                            )
                            DesktopRoute.LikedSongs -> {
                                DetailScreenForCollection(
                                    badge = "Collection",
                                    title = "Liked Songs",
                                    description = "${likedTracks.size} ${if (likedTracks.size == 1) "liked song" else "liked songs"}",
                                    coverKey = "@liked",
                                    placeholderIcon = Icons.Default.Favorite,
                                    list = likedTracks,
                                    appState = appState,
                                    playlists = playlists,
                                    currentTrackId = playback.currentTrack?.id,
                                )
                            }
                            DesktopRoute.RecentSongs -> {
                                DetailScreenForCollection(
                                    badge = "History",
                                    title = "Recently Played",
                                    description = "${recentTracks.size} recent ${if (recentTracks.size == 1) "track" else "tracks"}",
                                    coverKey = "@recent",
                                    placeholderIcon = Icons.Default.History,
                                    list = recentTracks,
                                    appState = appState,
                                    playlists = playlists,
                                    currentTrackId = playback.currentTrack?.id,
                                )
                            }
                            is DesktopRoute.PlaylistDetail -> {
                                val pl = playlists.firstOrNull { it.id == current.playlistId }
                                val isBuiltInUnsorted = pl != null && com.scell.moonlight.library.SongLibrary.isUnsortedName(pl.name)
                                val plTracks = remember(pl, tracks) {
                                    val byRef = tracks.associateBy { it.ref }
                                    pl?.songs?.mapNotNull { byRef[it.ref] }.orEmpty()
                                }
                                DetailScreen(
                                    badge = if (isBuiltInUnsorted) "Built-in" else "Constellation",
                                    title = pl?.name ?: "Playlist",
                                    description = if (isBuiltInUnsorted) "Songs not in any other playlist yet." else pl?.description ?: "",
                                    playlist = pl,
                                    playlistCoverKey = pl?.id,
                                    availableTracks = plTracks,
                                    allPlaylists = playlists,
                                    currentTrackId = playback.currentTrack?.id,
                                    isLiked = appState::isLiked,
                                    hasTrimUndo = appState::hasTrimUndo,
                                    onPlayIds = appState.controller::play,
                                    onShuffleIds = appState.controller::startShuffle,
                                    onToggleLike = appState::toggleLike,
                                    onAddNext = { t -> appState.controller.addNext(t.id) },
                                    onLoopSong = { t, ctx -> appState.controller.loopSong(t.id, ctx) },
                                    onPlaySimilar = appState::playSimilarSongs,
                                    onAddToPlaylist = appState::addSongsToPlaylist,
                                    onCreateAndAddToPlaylist = { name, list ->
                                        if (appState.createPlaylist(name)) appState.addSongsToPlaylist(name, list)
                                    },
                                    onRemoveFromPlaylist = if (isBuiltInUnsorted) null else pl?.let { p -> { ref -> appState.removeSongFromPlaylist(p.name, ref) } },
                                    onReorderPlaylist = pl?.let { p -> { refs -> appState.reorderPlaylist(p.name, refs) } },
                                    onRenamePlaylist = if (isBuiltInUnsorted) null else pl?.let { p -> { newName -> appState.renamePlaylist(p.name, newName) } },
                                    onSetPlaylistDescription = pl?.let { p -> { desc -> appState.setPlaylistDescription(p.name, desc) } },
                                    onSetPlaylistCover = pl?.let { p -> { bytes, x, y, sz -> appState.setPlaylistCover(p.id, bytes, x, y, sz) } },
                                    onClearPlaylistCover = pl?.let { p -> { appState.clearPlaylistCover(p.id) } },
                                    onExportMoonlight = pl?.let { p -> { appState.exportMoonlightFile(p.name, p.description, plTracks) } },
                                    onDeletePlaylist = if (isBuiltInUnsorted) null else pl?.let { p -> { appState.deletePlaylist(p.name) } },
                                    onSaveTrackEdit = appState::saveTrackEdit,
                                    onResetTrackEdit = appState::resetTrackEdit,
                                    onTrimMp3 = appState::trimMp3,
                                    onUndoTrim = appState::undoMp3Trim,
                                    onRevealInExplorer = appState::revealInExplorer,
                                    onMoveToTrash = appState::moveTrackToTrash,
                                )
                            }
                            is DesktopRoute.ArtistDetail -> {
                                val artistTracks = remember(current.artistName, tracks) {
                                    val key = SongSearch.normalize(current.artistName)
                                    tracks.filter { t ->
                                        (t.artists.ifEmpty { listOf(t.artist) } + t.albumArtist)
                                            .any { SongSearch.normalize(it) == key }
                                    }
                                }
                                DetailScreenForCollection(
                                    badge = "Artist",
                                    title = current.artistName,
                                    description = "${artistTracks.size} ${if (artistTracks.size == 1) "song" else "songs"} in your library",
                                    coverKey = null,
                                    placeholderIcon = Icons.Default.Person,
                                    list = artistTracks,
                                    appState = appState,
                                    playlists = playlists,
                                    currentTrackId = playback.currentTrack?.id,
                                )
                            }
                            is DesktopRoute.AlbumDetail -> {
                                val albumTracks = remember(current.albumName, tracks) {
                                    SongSearch.index(tracks).tracksOf("album", current.albumName)
                                }
                                DetailScreenForCollection(
                                    badge = "Album",
                                    title = current.albumName,
                                    description = "${albumTracks.size} ${if (albumTracks.size == 1) "song" else "songs"}",
                                    coverKey = null,
                                    placeholderIcon = Icons.Default.Album,
                                    list = albumTracks,
                                    appState = appState,
                                    playlists = playlists,
                                    currentTrackId = playback.currentTrack?.id,
                                )
                            }
                            is DesktopRoute.GenreDetail -> {
                                val genreTracks = remember(current.genreName, tracks) {
                                    SongSearch.index(tracks).tracksOf("genre", current.genreName)
                                }
                                DetailScreenForCollection(
                                    badge = "Genre",
                                    title = current.genreName,
                                    description = "${genreTracks.size} ${if (genreTracks.size == 1) "song" else "songs"}",
                                    coverKey = null,
                                    placeholderIcon = Icons.Default.Category,
                                    list = genreTracks,
                                    appState = appState,
                                    playlists = playlists,
                                    currentTrackId = playback.currentTrack?.id,
                                )
                            }
                            is DesktopRoute.YtmArtist -> ArtistBrowseScreen(
                                artistId = current.artistId,
                                artistName = current.artistName,
                                loadSections = appState::loadArtistSections,
                                loadSectionTracks = appState::loadSectionTracks,
                                onPlayTracks = appState::playYtmTracks,
                                onDownloadTracks = appState::downloadYtmTracks,
                            )
                            DesktopRoute.Podcasts -> PodcastsScreen(
                                channels = podcastChannels,
                                busy = podcastBusy,
                                statusMessage = importStatus,
                                onAddChannel = appState::addPodcastChannel,
                                onRemoveChannel = appState::removePodcastChannel,
                                onRefreshAll = { appState.refreshPodcasts(notify = false) },
                                onUpdateOptions = appState::updatePodcastOptions,
                                onPlayEpisode = appState::playPodcastEpisode,
                                onDownloadEpisode = appState::downloadPodcastEpisode,
                                onToggleListened = appState::togglePodcastListened,
                            )
                            DesktopRoute.Downloads -> DownloadsScreen(
                                toolStatus = toolStatus,
                                toolInstalling = toolInstalling,
                                jobs = downloadJobs,
                                importStatus = importStatus,
                                onInstallYtDlp = appState::installYtDlp,
                                onInstallFfmpeg = appState::installFfmpeg,
                                onUpdateYtDlp = appState::updateYtDlp,
                                onDownloadUrl = appState::downloadUrlOrPlaylist,
                                onImportSpotify = appState::importSpotifyUrl,
                                onImportMoonlightFile = appState::importMoonlightFile,
                                onCancelJob = appState::cancelDownload,
                                onCancelAll = appState::cancelAllDownloads,
                                onClearFinished = appState::clearFinishedDownloads,
                            )
                            DesktopRoute.Settings -> SettingsView(
                                settings = settings,
                                tracks = tracks,
                                playlists = playlists,
                                podcastChannels = podcastChannels,
                                coverFitStatus = coverFitStatus,
                                hasYtmCookies = hasYtmCookies,
                                loudnessProgress = loudnessProgress,
                                backupStatus = backupStatus,
                                playlistShareStatus = playlistShareStatus,
                                lastSharedZip = lastSharedZip,
                                importStatus = importStatus,
                                updateRelease = updateRelease,
                                updateStatus = updateStatus,
                                updateDownloading = updateDownloading,
                                downloadedUpdateFile = downloadedUpdateFile,
                                syncStatus = syncStatus,
                                hasCustomPlaylistCover = appState::hasCustomPlaylistCover,
                                onUpdateSettings = appState::updateSettings,
                                onRescanLibrary = appState::rescanLibrary,
                                onFitAllCovers = appState::fitAllCovers,
                                onOpenDuplicates = {
                                    appState.scanDuplicates()
                                    appState.navigate(DesktopRoute.Duplicates)
                                },
                                onOpenPodcasts = { appState.navigate(DesktopRoute.Podcasts) },
                                onSetPlaylistCover = appState::setPlaylistCover,
                                onClearPlaylistCover = appState::clearPlaylistCover,
                                onSharePlaylistZip = appState::sharePlaylistAsZip,
                                onSharePlaylistMoonlight = appState::sharePlaylistAsMoonlight,
                                onRevealFile = appState::revealFileInExplorer,
                                onImportSpotify = appState::importSpotifyUrl,
                                onImportMoonlightFile = appState::importMoonlightFile,
                                onImportMoonlightText = appState::importMoonlightText,
                                onImportYtmCookies = appState::importYoutubeCookies,
                                onClearYtmCookies = appState::clearYoutubeCookies,
                                onAnalyseLoudness = { appState.analyseLibraryLoudness(retryFailed = false) },
                                onCancelLoudness = appState::cancelLoudnessAnalysis,
                                onCreateBackup = appState::createBackupZip,
                                onRestoreBackup = appState::restoreBackupZip,
                                onMirrorSettings = appState::mirrorSettingsNow,
                                onSetLanSyncEnabled = appState::setLanSyncEnabled,
                                onStartLanSyncPairing = appState::startLanSyncPairing,
                                onCancelLanSyncPairing = appState::cancelLanSyncPairing,
                                onUnpairLanSyncDevice = appState::unpairLanSyncDevice,
                                onUpdateLanSyncDeviceName = appState::updateLanSyncDeviceName,
                                onCheckUpdates = { appState.checkForUpdates(silentIfUpToDate = false) },
                                onDownloadUpdate = appState::downloadUpdate,
                                onInstallUpdate = appState::installDownloadedUpdate,
                                onOpenWhatsNew = appState::openWhatsNew,
                                onOpenCredits = { showCredits = true },
                            )
                        }
                    }

                    BannerToast(
                        message = bannerMessage,
                        cardBg = tint.cardBg,
                        textColor = tint.text,
                        accentColor = tint.accent,
                        onDismiss = { appState.showBanner(null) },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                    )
                }

                    AnimatedVisibility(
                        visible = showRightPanel,
                        enter = fadeIn(tween(180)) + expandHorizontally(tween(200)),
                        exit = fadeOut(tween(150)) + shrinkHorizontally(tween(180)),
                    ) {
                        Row(modifier = Modifier.fillMaxHeight()) {
                            PaneResizeHandle(
                                enabled = true,
                                onDragDeltaPx = { dx ->
                                    val deltaDp = (dx / density.density).dp
                                    val cap = maxRightWidth.coerceAtMost(540.dp)
                                    rightPanelWidth = (rightPanelWidth.coerceIn(240.dp, cap) - deltaDp)
                                        .coerceIn(240.dp, cap)
                                },
                            )

                            RightPanel(
                                tab = rightPanelTab,
                                panelWidth = clampedRightWidth,
                                playback = playback,
                                liked = playback.currentTrack?.let(appState::isLiked) == true,
                                resolveTrack = appState.controller::trackById,
                                onSelectTab = { appState.toggleRightPanel(it) },
                                onClosePanel = { appState.toggleRightPanel(null) },
                                onToggleLike = { playback.currentTrack?.let(appState::toggleLike) },
                                onCycleLoop = appState.controller::cycleLoop,
                                onPlayQueueIndex = appState.controller::playQueueIndex,
                                onMoveQueueItem = { from, to -> appState.controller.moveInQueue(from, to) },
                                onRemoveQueueItem = { id -> appState.controller.removeFromQueue(id) },
                            )
                        }
                    }
                }
            }

            BottomPlayerBar(
                playback = playback,
                liked = playback.currentTrack?.let(appState::isLiked) == true,
                loudnessLabel = remember(playback.currentTrack?.id, loudnessProgress.analyzedCount, settings.gainMode) {
                    appState.trackLoudnessLabel(playback.currentTrack?.id)
                },
                showRightPanel = showRightPanel,
                rightPanelTab = rightPanelTab,
                onToggleLike = { playback.currentTrack?.let(appState::toggleLike) },
                onToggleShuffle = appState.controller::toggleShuffle,
                onPrevious = appState.controller::previous,
                onTogglePlay = appState.controller::togglePlay,
                onNext = appState.controller::next,
                onCycleRepeat = appState.controller::cycleRepeat,
                onSeekTo = appState.controller::seekTo,
                onVolumeChange = appState.controller::setVolume,
                onSetSleepTimer = appState.controller::setSleepTimer,
                onToggleRightPanel = appState::toggleRightPanel,
                onOpenFullscreen = { appState.setFullscreenNowPlaying(true) },
                onClearStatus = appState.controller::clearStatusMessage,
            )
        }

        AnimatedVisibility(
            visible = fullscreen,
            enter = fadeIn(tween(200)) + slideInVertically(tween(240)) { it / 6 },
            exit = fadeOut(tween(180)) + slideOutVertically(tween(200)) { it / 6 },
        ) {
            FullscreenNowPlaying(
                playback = playback,
                settings = settings,
                liked = playback.currentTrack?.let(appState::isLiked) == true,
                onClose = { appState.setFullscreenNowPlaying(false) },
                onToggleLike = { playback.currentTrack?.let(appState::toggleLike) },
                onToggleShuffle = appState.controller::toggleShuffle,
                onPrevious = appState.controller::previous,
                onTogglePlay = appState.controller::togglePlay,
                onNext = appState.controller::next,
                onCycleRepeat = appState.controller::cycleRepeat,
                onSeekTo = appState.controller::seekTo,
            )
        }

        AnimatedVisibility(
            visible = showPhoneSync,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(150)),
        ) {
            PhoneSyncOverlay(
                lanSyncEnabled = settings.lanSyncEnabled,
                syncStatus = syncStatus,
                onSetLanSyncEnabled = appState::setLanSyncEnabled,
                onStartPairing = appState::startLanSyncPairing,
                onCancelPairing = appState::cancelLanSyncPairing,
                onUnpairDevice = appState::unpairLanSyncDevice,
                onUpdateDeviceName = appState::updateLanSyncDeviceName,
                onDismiss = { showPhoneSync = false },
            )
        }

        AnimatedVisibility(
            visible = showShortcuts,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(130)),
        ) {
            KeyboardShortcutsOverlay(onDismiss = { showShortcuts = false })
        }

        // Edge resize grips when floating (undecorated window)
        if (windowState.placement == WindowPlacement.Floating && !fullscreen) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .width(5.dp)
                    .fillMaxHeight()
                    .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR)))
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            val newW = (windowState.size.width + dragAmount.x.dp).coerceAtLeast(900.dp)
                            windowState.size = windowState.size.copy(width = newW)
                        }
                    },
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .height(5.dp)
                    .fillMaxWidth()
                    .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.S_RESIZE_CURSOR)))
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            val newH = (windowState.size.height + dragAmount.y.dp).coerceAtLeast(600.dp)
                            windowState.size = windowState.size.copy(height = newH)
                        }
                    },
            )
        }
    }

    if (showCredits) {
        CreditsDialog(onDismiss = { showCredits = false })
    }
    pendingCrash?.let { trace ->
        CrashReportDialog(trace = trace, onDismiss = appState::dismissCrashReport)
    }
    if (showWelcome) {
        WelcomeNameDialog(onDone = appState::completeWelcome)
    }
    if (showWhatsNew) {
        WhatsNewDialog(onDismiss = appState::dismissWhatsNew)
    }
    updateRelease?.let { rel ->
        if (route != DesktopRoute.Settings) {
            UpdatePromptDialog(
                release = rel,
                status = updateStatus,
                downloading = updateDownloading,
                downloadedFile = downloadedUpdateFile,
                onDownload = { appState.downloadUpdate(rel) },
                onInstall = { downloadedUpdateFile?.let(appState::installDownloadedUpdate) },
                onDismiss = appState::dismissUpdatePrompt,
            )
        }
    }
    }
}

@Composable
private fun BannerToast(
    message: String?,
    cardBg: Color,
    textColor: Color,
    accentColor: Color,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Keep the last non-null message visible while the exit animation runs.
    var lastMessage by remember { mutableStateOf(message) }
    if (message != null) lastMessage = message

    Box(modifier = modifier) {
        AnimatedVisibility(
            visible = message != null,
            enter = fadeIn(tween(180)) + slideInVertically(tween(200)) { it / 2 },
            exit = fadeOut(tween(160)) + slideOutVertically(tween(180)) { it / 2 },
        ) {
            lastMessage?.let { msg ->
                Surface(color = cardBg, shape = RoundedCornerShape(8.dp)) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(msg, color = textColor, fontSize = 13.sp)
                        TextButton(onClick = onDismiss) {
                            Text("Dismiss", color = accentColor, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PaneResizeHandle(
    enabled: Boolean,
    onDragDeltaPx: (Float) -> Unit,
) {
    val tint = LocalDesktopTint.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    val latestOnDrag by rememberUpdatedState(onDragDeltaPx)

    Box(
        modifier = Modifier
            .width(8.dp)
            .fillMaxHeight()
            .then(
                if (enabled) {
                    Modifier
                        .hoverable(interaction)
                        .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR)))
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures(
                                onDragStart = { dragging = true },
                                onDragEnd = { dragging = false },
                                onDragCancel = { dragging = false },
                                onHorizontalDrag = { change, dragAmount ->
                                    change.consume()
                                    latestOnDrag(dragAmount)
                                },
                            )
                        }
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (enabled) {
            Box(
                modifier = Modifier
                    .width(if (hovered || dragging) 3.dp else 2.dp)
                    .height(if (hovered || dragging) 64.dp else 32.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(
                        when {
                            dragging -> tint.accent
                            hovered -> tint.accent.copy(alpha = 0.75f)
                            else -> Color.Transparent
                        },
                    ),
            )
        }
    }
}

@Composable
private fun DetailScreenForCollection(
    badge: String,
    title: String,
    description: String,
    coverKey: String?,
    placeholderIcon: ImageVector = Icons.AutoMirrored.Filled.QueueMusic,
    list: List<Track>,
    appState: DesktopAppState,
    playlists: List<com.scell.moonlight.model.Playlist>,
    currentTrackId: String?,
) {
    DetailScreen(
        badge = badge,
        title = title,
        description = description,
        playlist = null,
        playlistCoverKey = coverKey,
        placeholderIcon = placeholderIcon,
        availableTracks = list,
        allPlaylists = playlists,
        currentTrackId = currentTrackId,
        isLiked = appState::isLiked,
        hasTrimUndo = appState::hasTrimUndo,
        onPlayIds = appState.controller::play,
        onShuffleIds = appState.controller::startShuffle,
        onToggleLike = appState::toggleLike,
        onAddNext = { t -> appState.controller.addNext(t.id) },
        onLoopSong = { t, ctx -> appState.controller.loopSong(t.id, ctx) },
        onPlaySimilar = appState::playSimilarSongs,
        onAddToPlaylist = appState::addSongsToPlaylist,
        onCreateAndAddToPlaylist = { name, chosen ->
            if (appState.createPlaylist(name)) appState.addSongsToPlaylist(name, chosen)
        },
        onSetPlaylistCover = coverKey?.let { key -> { bytes, x, y, sz -> appState.setPlaylistCover(key, bytes, x, y, sz) } },
        onClearPlaylistCover = coverKey?.let { key -> { appState.clearPlaylistCover(key) } },
        onSaveTrackEdit = appState::saveTrackEdit,
        onResetTrackEdit = appState::resetTrackEdit,
        onTrimMp3 = appState::trimMp3,
        onUndoTrim = appState::undoMp3Trim,
        onRevealInExplorer = appState::revealInExplorer,
        onMoveToTrash = appState::moveTrackToTrash,
    )
}

@Composable
private fun CreditsDialog(onDismiss: () -> Unit) {
    val tint = LocalDesktopTint.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tint.cardBg,
        titleContentColor = tint.text,
        textContentColor = tint.muted,
        title = { Text("Credits & Acknowledgements", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("• ComposeSpotifyDesktop by Gurupreet — visual & structural UI design reference (github.com/Gurupreet/ComposeSpotifyDesktop).")
                Text("• Jetpack Compose Samples (Jetsnack) — Apache-2.0 layout/modifier pattern reference.")
                Text("• Moonlight Android (ScellyP/Moon-light) — feature & storage compatibility specification.")
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = tint.accent)
            }
        },
    )
}

@Suppress("DEPRECATION")
@Composable
private fun CrashReportDialog(trace: String, onDismiss: () -> Unit) {
    val tint = LocalDesktopTint.current
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tint.cardBg,
        titleContentColor = tint.text,
        textContentColor = tint.muted,
        title = { Text("Moonlight crashed last time", fontWeight = FontWeight.Bold) },
        text = {
            Box(modifier = Modifier.height(220.dp).verticalScroll(rememberScrollState())) {
                Text(trace, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
        },
        dismissButton = {
            TextButton(onClick = { clipboard.setText(AnnotatedString(trace)) }) {
                Text("Copy", color = tint.accent)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Continue", color = tint.accent)
            }
        },
    )
}

@Composable
private fun WelcomeNameDialog(onDone: (String) -> Unit) {
    val tint = LocalDesktopTint.current
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { onDone("") },
        containerColor = tint.cardBg,
        titleContentColor = tint.text,
        textContentColor = tint.muted,
        title = { Text("Welcome to Moonlight", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("What should we call you in your Home greeting? (Optional)")
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= 16) name = it },
                    label = { Text("Your name") },
                    singleLine = true,
                    modifier = Modifier.trackTextInputFocus(),
                )
            }
        },
        dismissButton = {
            TextButton(onClick = { onDone("") }) { Text("Skip", color = tint.muted) }
        },
        confirmButton = {
            Button(
                onClick = { onDone(name) },
                colors = ButtonDefaults.buttonColors(containerColor = tint.accent, contentColor = tint.accentInk),
            ) {
                Text("Continue", fontWeight = FontWeight.Bold)
            }
        },
    )
}

@Composable
private fun WhatsNewDialog(onDismiss: () -> Unit) {
    val tint = LocalDesktopTint.current
    val lines = remember { WhatsNewParser.loadBundled() }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tint.cardBg,
        titleContentColor = tint.text,
        textContentColor = tint.muted,
        title = { Text("What's New in Moonlight", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (item in lines) {
                    when (item) {
                        is WhatsNewParser.Line.Heading ->
                            Text(item.text, color = tint.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        is WhatsNewParser.Line.Bullet ->
                            Text("• ${item.text.replace("**", "")}", color = tint.muted, fontSize = 13.sp)
                        is WhatsNewParser.Line.Paragraph ->
                            Text(item.text.replace("**", ""), color = tint.muted, fontSize = 13.sp)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Got it", color = tint.accent)
            }
        },
    )
}

@Composable
private fun UpdatePromptDialog(
    release: com.scell.moonlight.network.AppUpdater.ReleaseInfo,
    status: String,
    downloading: Boolean,
    downloadedFile: java.io.File?,
    onDownload: () -> Unit,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
) {
    val tint = LocalDesktopTint.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tint.cardBg,
        titleContentColor = tint.text,
        textContentColor = tint.muted,
        title = { Text("Update Available: ${release.tag}", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(release.name, color = tint.text, fontWeight = FontWeight.SemiBold)
                if (release.body.isNotBlank()) {
                    Text(release.body.take(500), fontSize = 12.sp)
                }
                if (status.isNotBlank()) {
                    Text(status, color = tint.accent, fontSize = 12.sp)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Later", color = tint.muted) }
        },
        confirmButton = {
            when {
                downloadedFile != null -> Button(
                    onClick = onInstall,
                    colors = ButtonDefaults.buttonColors(containerColor = tint.accent, contentColor = tint.accentInk),
                ) { Text("Install & Restart", fontWeight = FontWeight.Bold) }
                release.asset != null -> Button(
                    onClick = onDownload,
                    enabled = !downloading,
                    colors = ButtonDefaults.buttonColors(containerColor = tint.accent, contentColor = tint.accentInk),
                ) { Text(if (downloading) "Downloading..." else "Download", fontWeight = FontWeight.Bold) }
                else -> TextButton(onClick = onDismiss) { Text("Close", color = tint.accent) }
            }
        },
    )
}
