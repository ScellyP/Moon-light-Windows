package com.scell.moonlight.desktop

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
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
import com.scell.moonlight.desktop.state.DesktopAppState
import com.scell.moonlight.desktop.state.DesktopRoute
import com.scell.moonlight.desktop.state.RightPanelTab
import com.scell.moonlight.desktop.theme.LocalDesktopTint
import com.scell.moonlight.desktop.theme.MoonlightDesktopTheme
import com.scell.moonlight.desktop.theme.rememberDesktopTint
import com.scell.moonlight.desktop.ui.components.BottomPlayerBar
import com.scell.moonlight.desktop.ui.components.CustomTitleBar
import com.scell.moonlight.desktop.ui.components.FullscreenNowPlaying
import com.scell.moonlight.desktop.ui.components.LeftSidebar
import com.scell.moonlight.desktop.ui.components.RightPanel
import com.scell.moonlight.desktop.ui.components.Starfield
import com.scell.moonlight.desktop.ui.screens.SettingsView
import com.scell.moonlight.desktop.ui.screens.TrackListView
import com.scell.moonlight.library.SongSearch
import com.scell.moonlight.model.MoonlightInfo
import org.jetbrains.skia.Image as SkiaImage
import java.awt.Cursor

fun loadResourcePainter(path: String): Painter {
    val bytes = Thread.currentThread().contextClassLoader
        .getResourceAsStream(path)
        ?.use { it.readBytes() }
        ?: error("Missing resource: $path")
    return BitmapPainter(SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap())
}

fun main() = application {
    val windowState = rememberWindowState(
        size = DpSize(1280.dp, 820.dp),
        position = WindowPosition(Alignment.Center),
    )
    val appIcon = remember { loadResourcePainter("icons/moonlight.png") }

    val appState = remember {
        DesktopAppState(
            onShowWindow = {
                windowState.isMinimized = false
            },
            onExitApp = {
                exitApplication()
            },
        )
    }

    DisposableEffect(Unit) {
        onDispose { appState.release() }
    }

    val settings by appState.settings.collectAsState()
    val playback by appState.playback.collectAsState()
    val tint = rememberDesktopTint(
        trackId = playback.currentTrack?.id,
        settings = settings,
        loadCoverBytes = CoverImageCache::loadBytes,
    )

    Window(
        onCloseRequest = {
            appState.release()
            exitApplication()
        },
        state = windowState,
        undecorated = true,
        title = "${MoonlightInfo.APP_NAME} — Desktop",
        icon = appIcon,
    ) {
        MoonlightDesktopTheme(darkTheme = !settings.lightMode, tint = tint) {
            MoonlightDesktopApp(
                windowState = windowState,
                appIcon = appIcon,
                appState = appState,
                onClose = {
                    appState.release()
                    exitApplication()
                },
            )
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
    val showRightPanel by appState.showRightPanel.collectAsState()
    val rightPanelTab by appState.rightPanelTab.collectAsState()
    val fullscreen by appState.fullscreenNowPlaying.collectAsState()
    val sidebarCollapsed by appState.sidebarCollapsed.collectAsState()

    val searchFocus = remember { FocusRequester() }
    var showCredits by remember { mutableStateOf(false) }

    val frameModifier = Modifier
        .fillMaxSize()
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
                event.key == Key.F11 -> {
                    appState.setFullscreenNowPlaying(!fullscreen); true
                }
                event.key == Key.Escape && fullscreen -> {
                    appState.setFullscreenNowPlaying(false); true
                }
                event.isCtrlPressed && event.key == Key.F -> {
                    searchFocus.requestFocus(); true
                }
                event.isAltPressed && event.key == Key.DirectionLeft -> {
                    appState.goBack(); true
                }
                event.isAltPressed && event.key == Key.DirectionRight -> {
                    appState.goForward(); true
                }
                event.isCtrlPressed && event.key == Key.DirectionRight -> {
                    appState.controller.next(); true
                }
                event.isCtrlPressed && event.key == Key.DirectionLeft -> {
                    appState.controller.previous(); true
                }
                event.isCtrlPressed && event.key == Key.DirectionUp -> {
                    appState.controller.setVolume(playback.volume + 0.05f); true
                }
                event.isCtrlPressed && event.key == Key.DirectionDown -> {
                    appState.controller.setVolume(playback.volume - 0.05f); true
                }
                event.key == Key.Spacebar && !event.isCtrlPressed -> {
                    appState.controller.togglePlay(); true
                }
                event.key == Key.DirectionRight && !event.isCtrlPressed && !event.isAltPressed -> {
                    appState.controller.seekTo(playback.positionMs + 5000L); true
                }
                event.key == Key.DirectionLeft && !event.isCtrlPressed && !event.isAltPressed -> {
                    appState.controller.seekTo((playback.positionMs - 5000L).coerceAtLeast(0L)); true
                }
                event.key == Key.S && !event.isCtrlPressed -> {
                    appState.controller.toggleShuffle(); true
                }
                event.key == Key.R && !event.isCtrlPressed -> {
                    appState.controller.cycleRepeat(); true
                }
                event.key == Key.L && !event.isCtrlPressed -> {
                    playback.currentTrack?.let { appState.toggleLike(it) }; true
                }
                event.key == Key.M && !event.isCtrlPressed -> {
                    appState.controller.setVolume(if (playback.volume > 0f) 0f else 0.8f); true
                }
                event.key == Key.Q && !event.isCtrlPressed -> {
                    appState.toggleRightPanel(RightPanelTab.QUEUE); true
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
                moonPhaseName = moonPhase.name,
                scanning = scanning,
                searchFocusRequester = searchFocus,
                onBack = appState::goBack,
                onForward = appState::goForward,
                onSearchChange = appState::setSearchQuery,
                onRescan = appState::rescanLibrary,
                onOpenSettings = { appState.navigate(DesktopRoute.Settings) },
                onClose = onClose,
            )

            Row(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LeftSidebar(
                    activeRoute = route,
                    collapsed = sidebarCollapsed,
                    settings = settings,
                    playlists = playlists,
                    allSongCount = tracks.size,
                    likedCount = likedRefs.size,
                    recentCount = recentRefs.size,
                    onToggleCollapse = appState::toggleSidebarCollapsed,
                    onNavigate = appState::navigate,
                    onCreatePlaylist = { name, desc -> appState.createPlaylist(name, desc) },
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
                    Starfield(settings = settings)

                    Crossfade(targetState = route) { current ->
                        when (current) {
                            DesktopRoute.Home -> Phase3HomeOverview(
                                userName = settings.userName,
                                moonPhaseName = moonPhase.name,
                                songCount = tracks.size,
                                playlistCount = playlists.size,
                                onOpenAllSongs = { appState.navigate(DesktopRoute.AllSongs) },
                                onOpenLiked = { appState.navigate(DesktopRoute.LikedSongs) },
                                onOpenSettings = { appState.navigate(DesktopRoute.Settings) },
                                onOpenCredits = { showCredits = true },
                            )
                            DesktopRoute.Search -> {
                                val index = remember(tracks) { SongSearch.index(tracks) }
                                val plRows = remember(playlists) {
                                    playlists.map { SongSearch.PlaylistRow(it.id, it.name, it.songs.size, null) }
                                }
                                val res = remember(searchQuery, index, plRows) {
                                    SongSearch.search(searchQuery, index, plRows)
                                }
                                TrackListView(
                                    title = if (searchQuery.isBlank()) "Search" else "Results for \"$searchQuery\"",
                                    subtitle = if (searchQuery.isBlank()) {
                                        "Type in the top search bar to search local tracks"
                                    } else {
                                        "${res.songs.size} matching songs"
                                    },
                                    tracks = if (searchQuery.isBlank()) tracks.take(50) else res.songs.map { it.track },
                                    currentTrackId = playback.currentTrack?.id,
                                    isLiked = appState::isLiked,
                                    onPlayTrack = appState.controller::play,
                                    onShufflePlay = appState.controller::startShuffle,
                                    onToggleLike = appState::toggleLike,
                                )
                            }
                            DesktopRoute.AllSongs -> TrackListView(
                                title = "All Songs",
                                subtitle = "${tracks.size} stars in your library",
                                tracks = tracks,
                                currentTrackId = playback.currentTrack?.id,
                                isLiked = appState::isLiked,
                                onPlayTrack = appState.controller::play,
                                onShufflePlay = appState.controller::startShuffle,
                                onToggleLike = appState::toggleLike,
                            )
                            DesktopRoute.LikedSongs -> {
                                val likedTracks = remember(tracks, likedRefs) {
                                    val byRef = tracks.associateBy { it.ref }
                                    likedRefs.mapNotNull { byRef[it] }
                                }
                                TrackListView(
                                    title = "Liked Songs",
                                    subtitle = "${likedTracks.size} favourites",
                                    tracks = likedTracks,
                                    currentTrackId = playback.currentTrack?.id,
                                    isLiked = appState::isLiked,
                                    onPlayTrack = appState.controller::play,
                                    onShufflePlay = appState.controller::startShuffle,
                                    onToggleLike = appState::toggleLike,
                                )
                            }
                            DesktopRoute.RecentSongs -> {
                                val recentTracks = remember(tracks, recentRefs) {
                                    val byRef = tracks.associateBy { it.ref }
                                    recentRefs.mapNotNull { byRef[it] }
                                }
                                TrackListView(
                                    title = "Recently Played",
                                    subtitle = "${recentTracks.size} recent tracks",
                                    tracks = recentTracks,
                                    currentTrackId = playback.currentTrack?.id,
                                    isLiked = appState::isLiked,
                                    onPlayTrack = appState.controller::play,
                                    onShufflePlay = appState.controller::startShuffle,
                                    onToggleLike = appState::toggleLike,
                                )
                            }
                            is DesktopRoute.PlaylistDetail -> {
                                val pl = playlists.firstOrNull { it.id == current.playlistId }
                                val plTracks = remember(pl, tracks) {
                                    val byRef = tracks.associateBy { it.ref }
                                    pl?.songs?.mapNotNull { byRef[it.ref] }.orEmpty()
                                }
                                TrackListView(
                                    title = pl?.name ?: "Playlist",
                                    subtitle = pl?.description?.ifBlank { "${plTracks.size} songs" } ?: "${plTracks.size} songs",
                                    tracks = plTracks,
                                    currentTrackId = playback.currentTrack?.id,
                                    isLiked = appState::isLiked,
                                    onPlayTrack = appState.controller::play,
                                    onShufflePlay = appState.controller::startShuffle,
                                    onToggleLike = appState::toggleLike,
                                )
                            }
                            DesktopRoute.Library -> TrackListView(
                                title = "Your Library",
                                subtitle = "${playlists.size} constellations · ${tracks.size} songs",
                                tracks = tracks,
                                currentTrackId = playback.currentTrack?.id,
                                isLiked = appState::isLiked,
                                onPlayTrack = appState.controller::play,
                                onShufflePlay = appState.controller::startShuffle,
                                onToggleLike = appState::toggleLike,
                            )
                            DesktopRoute.Podcasts -> PhasePlaceholderView(
                                title = "Podcasts",
                                description = "Followed YouTube channels, 30-min background feed polling, per-channel speeds, and resume tracking arrive in Phase 5.",
                            )
                            DesktopRoute.Downloads -> PhasePlaceholderView(
                                title = "Downloads & Imports",
                                description = "yt-dlp / ffmpeg download wizard, chapter splitting, .moonlight import/export, and Spotify embed import arrive in Phase 5.",
                            )
                            DesktopRoute.Settings -> SettingsView(
                                settings = settings,
                                onUpdateSettings = appState::updateSettings,
                                onRescanLibrary = appState::rescanLibrary,
                                onOpenCredits = { showCredits = true },
                            )
                        }
                    }
                }

                if (showRightPanel) {
                    RightPanel(
                        tab = rightPanelTab,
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

            BottomPlayerBar(
                playback = playback,
                liked = playback.currentTrack?.let(appState::isLiked) == true,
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
            )
        }

        if (fullscreen) {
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

        // Edge resize grips when floating (undecorated window)
        if (windowState.placement == WindowPlacement.Floating) {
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
}

@Composable
private fun Phase3HomeOverview(
    userName: String,
    moonPhaseName: String,
    songCount: Int,
    playlistCount: Int,
    onOpenAllSongs: () -> Unit,
    onOpenLiked: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenCredits: () -> Unit,
) {
    val tint = LocalDesktopTint.current
    Column(
        modifier = Modifier.fillMaxSize().padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val greeting = if (userName.isBlank()) "Welcome to Moonlight" else "Welcome back, $userName"
        Text(greeting, color = tint.text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text(
            text = "$moonPhaseName · $playlistCount Constellations · $songCount Stars",
            color = tint.muted,
            fontSize = 14.sp,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = onOpenAllSongs,
                colors = ButtonDefaults.buttonColors(containerColor = tint.accent, contentColor = tint.accentInk),
            ) {
                Text("Browse All Songs", fontWeight = FontWeight.Bold)
            }
            Button(
                onClick = onOpenLiked,
                colors = ButtonDefaults.buttonColors(containerColor = tint.cardBg, contentColor = tint.text),
            ) {
                Text("Liked Songs")
            }
            Button(
                onClick = onOpenSettings,
                colors = ButtonDefaults.buttonColors(containerColor = tint.cardBg, contentColor = tint.text),
            ) {
                Text("Theme & Starfield")
            }
            TextButton(onClick = onOpenCredits) {
                Text("Credits", color = tint.accent)
            }
        }

        Surface(color = tint.cardBg, shape = RoundedCornerShape(10.dp)) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Phase 3 Shell Active", color = tint.accent, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(
                    text = "• Custom frameless #000000 title bar & Spotify Dark shell\n" +
                        "• Live vlcj playback, crossfade, A-B loop, sleep timer, & Up Next queue\n" +
                        "• Keyboard shortcuts: Space (play/pause), Ctrl+F (search), Ctrl+Left/Right (prev/next), Ctrl+Up/Down (vol), S (shuffle), R (repeat), L (like), M (mute), Q (queue), F11 (fullscreen)",
                    color = tint.muted,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                )
            }
        }
    }
}

@Composable
private fun PhasePlaceholderView(title: String, description: String) {
    val tint = LocalDesktopTint.current
    Column(
        modifier = Modifier.fillMaxSize().padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, color = tint.text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(description, color = tint.muted, fontSize = 14.sp)
    }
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
