package com.scell.moonlight.desktop.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scell.moonlight.desktop.downloader.LoudnessWorker
import com.scell.moonlight.desktop.state.AppVersion
import com.scell.moonlight.desktop.state.CoverImageCache
import com.scell.moonlight.desktop.state.rememberPlaylistCover
import com.scell.moonlight.desktop.state.rememberRemoteCover
import com.scell.moonlight.desktop.theme.AccentPalette
import com.scell.moonlight.desktop.theme.LocalDesktopTint
import com.scell.moonlight.desktop.ui.components.ColorWheelDialog
import com.scell.moonlight.desktop.ui.components.KeyboardShortcutsList
import com.scell.moonlight.desktop.ui.components.PhoneSyncPanel
import com.scell.moonlight.desktop.ui.components.SpotifyTrackSlider
import com.scell.moonlight.desktop.ui.components.trackTextInputFocus
import com.scell.moonlight.library.BackupManager
import com.scell.moonlight.model.AppSettings
import com.scell.moonlight.model.Playlist
import com.scell.moonlight.model.Track
import com.scell.moonlight.network.AppUpdater
import com.scell.moonlight.network.PodcastStore
import com.scell.moonlight.sync.SyncServerStatus
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.filechooser.FileNameExtensionFilter
import kotlin.math.roundToInt

private data class DropdownChoice<T>(
    val value: T,
    val title: String,
    val subtitle: String? = null,
)

private data class SettingsCategory(
    val id: String,
    val title: String,
    val subtitle: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsView(
    settings: AppSettings,
    tracks: List<Track> = emptyList(),
    playlists: List<Playlist> = emptyList(),
    podcastChannels: List<PodcastStore.Channel> = emptyList(),
    coverFitStatus: String = "",
    hasYtmCookies: Boolean = false,
    loudnessProgress: LoudnessWorker.Progress = LoudnessWorker.Progress(),
    backupStatus: String = "",
    playlistShareStatus: String = "",
    lastSharedZip: File? = null,
    importStatus: String = "",
    updateRelease: AppUpdater.ReleaseInfo? = null,
    updateStatus: String = "",
    updateDownloading: Boolean = false,
    downloadedUpdateFile: File? = null,
    syncStatus: SyncServerStatus = SyncServerStatus(),
    hasCustomPlaylistCover: (String) -> Boolean = { false },
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onRescanLibrary: () -> Unit,
    onFitAllCovers: () -> Unit = {},
    onOpenDuplicates: () -> Unit = {},
    onOpenPodcasts: () -> Unit = {},
    onSetPlaylistCover: (String, ByteArray, Float, Float, Float) -> Unit = { _, _, _, _, _ -> },
    onClearPlaylistCover: (String) -> Unit = {},
    onSharePlaylistZip: (Playlist) -> Unit = {},
    onSharePlaylistMoonlight: (Playlist) -> Unit = {},
    onRevealFile: (File) -> Unit = {},
    onImportSpotify: (String) -> Unit = {},
    onImportMoonlightFile: (File) -> Unit = {},
    onImportMoonlightText: (String) -> Unit = {},
    onImportYtmCookies: (File) -> Unit = {},
    onClearYtmCookies: () -> Unit = {},
    onAnalyseLoudness: () -> Unit = {},
    onCancelLoudness: () -> Unit = {},
    onCreateBackup: (File) -> Unit = {},
    onRestoreBackup: (File) -> Unit = {},
    onMirrorSettings: () -> Unit = {},
    onSetLanSyncEnabled: (Boolean) -> Unit = {},
    onStartLanSyncPairing: () -> Unit = {},
    onCancelLanSyncPairing: () -> Unit = {},
    onUnpairLanSyncDevice: (String) -> Unit = {},
    onUpdateLanSyncDeviceName: (String) -> Unit = {},
    onCheckUpdates: () -> Unit = {},
    onDownloadUpdate: (AppUpdater.ReleaseInfo) -> Unit = {},
    onInstallUpdate: (File) -> Unit = {},
    onOpenWhatsNew: () -> Unit = {},
    onOpenCredits: () -> Unit,
) {
    val tint = LocalDesktopTint.current
    val clipboard = LocalClipboardManager.current
    var showColorWheel by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchText by remember { mutableStateOf("") }
    val searchFieldFocus = remember { FocusRequester() }
    var activePage by remember { mutableStateOf<String?>(null) }
    var spotifyInput by remember { mutableStateOf("") }
    var pendingCoverCrop by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }
    val coverRev by CoverImageCache.revision.collectAsState()

    LaunchedEffect(searchOpen) {
        if (searchOpen) {
            try {
                searchFieldFocus.requestFocus()
            } catch (_: Exception) {
            }
        }
    }

    val categories = remember {
        listOf(
            SettingsCategory("Content and display", "Content and display", "Your name • Sky effects • Light theme", Icons.Default.Tune),
            SettingsCategory("Colours", "Colours", "Cover colours • Accent colour", Icons.Default.Palette),
            SettingsCategory("Playback", "Playback", "Crossfade • Volume normalisation • Share button", Icons.Default.PlayArrow),
            SettingsCategory("Downloads", "Downloads", "yt-dlp • ffmpeg • Chapter splitting", Icons.Default.Download),
            SettingsCategory("YouTube Music", "YouTube Music", "Sign in • Sync listening history", Icons.Default.LibraryMusic),
            SettingsCategory("Galaxies", "Galaxies", "Followed channels • Sidebar toggle", Icons.Default.Podcasts),
            SettingsCategory("Import & Playlist files", "Import & Playlist files", "Spotify • .moonlight files", Icons.AutoMirrored.Filled.QueueMusic),
            SettingsCategory("Playlists", "Playlists", "Share ZIP • .moonlight • Playlist covers", Icons.AutoMirrored.Filled.QueueMusic),
            SettingsCategory("Library", "Library", "Moonlight folder • Covers • Duplicates • Backup", Icons.Default.LibraryMusic),
            SettingsCategory("Phone Sync", "Phone Sync", "Auto-sync playlists and songs with your phone", Icons.Default.PhoneAndroid),
            SettingsCategory("Keyboard shortcuts", "Keyboard shortcuts", "Space to play/pause • Arrows • App controls", Icons.Default.Keyboard),
            SettingsCategory("About and updates", "About and updates", "Version • App updates • Credits", Icons.Default.Info),
        )
    }

    val isSearching = searchText.trim().isNotEmpty()
    val sectionKeywords = remember {
        mapOf(
            "Content and display" to listOf("content", "display", "name", "greeting", "star", "twinkling", "comets", "light", "theme"),
            "Colours" to listOf("colours", "colors", "cover", "accent", "wheel"),
            "Playback" to listOf("playback", "crossfade", "volume", "normalisation", "normalization", "level", "lufs", "measure", "clipping", "share", "mp3"),
            "Downloads" to listOf("downloads", "chapters", "dock", "sidebar", "yt-dlp", "ffmpeg"),
            "YouTube Music" to listOf("youtube", "sign", "cookies", "sync"),
            "Galaxies" to listOf("galaxies", "podcasts", "channels", "episodes", "sidebar"),
            "Import & Playlist files" to listOf("import", "spotify", "moonlight", "playlist", "file"),
            "Playlists" to listOf("playlists", "share", "zip", "downloads", "covers", "playlist"),
            "Library" to listOf("library", "folder", "scan", "covers", "fit", "duplicates", "backup", "restore", "export"),
            "Phone Sync" to listOf("lan", "sync", "phone", "android", "pair", "qr", "pin", "wifi", "playlist", "connect", "device", "name"),
            "Keyboard shortcuts" to listOf("keyboard", "shortcut", "hotkey", "space", "pause", "play", "arrow", "seek", "shuffle", "repeat", "mute", "queue"),
            "About and updates" to listOf("about", "updates", "version", "credits", "whats new"),
        )
    }
    fun showSection(sectionId: String, vararg keywords: String): Boolean {
        if (isSearching) return keywords.any { it.contains(searchText.trim(), ignoreCase = true) }
        return activePage == sectionId
    }
    val hasAnySearchHit = !isSearching || sectionKeywords.values.any { list ->
        list.any { it.contains(searchText.trim(), ignoreCase = true) }
    }

    val tracksByRef = remember(tracks) { tracks.associateBy { it.ref } }

    var selectedPlaylistId by remember {
        mutableStateOf(
            playlists.firstOrNull { it.songs.isNotEmpty() }?.id ?: playlists.firstOrNull()?.id,
        )
    }
    val selectedPlaylist = remember(playlists, selectedPlaylistId) {
        playlists.firstOrNull { it.id == selectedPlaylistId }
            ?: playlists.firstOrNull { it.songs.isNotEmpty() }
            ?: playlists.firstOrNull()
    }

    fun matches(vararg keywords: String): Boolean {
        val q = searchText.trim()
        if (q.isEmpty()) return true
        return keywords.any { it.contains(q, ignoreCase = true) }
    }

    val scrollState = rememberScrollState()
    LaunchedEffect(activePage) {
        scrollState.scrollTo(0)
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    when {
                        searchOpen -> {
                            searchText = ""
                            searchOpen = false
                            true
                        }
                        activePage != null -> {
                            activePage = null
                            true
                        }
                        else -> false
                    }
                } else {
                    false
                }
            },
    ) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 28.dp, vertical = 24.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(26.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (activePage != null && !isSearching) {
                        IconButton(
                            onClick = { activePage = null },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back to Settings",
                                tint = tint.text,
                            )
                        }
                    }
                    Text(
                        text = if (isSearching) "Settings" else activePage ?: "Settings",
                        color = tint.text,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (searchOpen) {
                    Surface(
                        color = tint.cardBg,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, tint.hoverBg),
                        modifier = Modifier.width(240.dp).height(34.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Default.Search, contentDescription = null, tint = tint.muted, modifier = Modifier.size(16.dp))
                            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                if (searchText.isEmpty()) {
                                    Text("Search settings...", color = tint.muted, fontSize = 12.sp)
                                }
                                BasicTextField(
                                    value = searchText,
                                    onValueChange = { searchText = it },
                                    singleLine = true,
                                    textStyle = TextStyle(color = tint.text, fontSize = 12.sp),
                                    cursorBrush = SolidColor(tint.accent),
                                    modifier = Modifier.fillMaxWidth().focusRequester(searchFieldFocus).trackTextInputFocus(),
                                )
                            }
                            IconButton(
                                onClick = {
                                    searchText = ""
                                    searchOpen = false
                                },
                                modifier = Modifier.size(20.dp),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Close search", tint = tint.muted, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                } else {
                    IconButton(onClick = { searchOpen = true }) {
                        Icon(Icons.Default.Search, contentDescription = "Search settings", tint = tint.muted)
                    }
                }
            }

            // Android-style top-level category headings list
            if (!isSearching && activePage == null) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    categories.forEach { cat ->
                        SettingsMenuRow(
                            icon = cat.icon,
                            title = cat.title,
                            subtitle = cat.subtitle,
                            onClick = { activePage = cat.id },
                        )
                    }
                }
            }

            // Content and display
            if (showSection("Content and display", "content", "display", "name", "greeting", "star", "twinkling", "comets", "light", "theme")) {
                SettingsSection("Content and display", showDivider = isSearching) {
                    if (matches("content", "display", "name", "greeting")) {
                        var userName by remember(settings.userName) { mutableStateOf(settings.userName) }
                        SettingRow(
                            title = "Your name",
                            subtitle = "Shown in the Home greeting",
                        ) {
                            OutlinedTextField(
                                value = userName,
                                onValueChange = {
                                    userName = it.take(40)
                                    onUpdateSettings { s -> s.copy(userName = userName) }
                                },
                                placeholder = { Text("Optional", fontSize = 12.sp) },
                                singleLine = true,
                                textStyle = TextStyle(fontSize = 13.sp),
                                modifier = Modifier.width(210.dp).trackTextInputFocus(),
                            )
                        }
                    }
                    if (matches("content", "display", "star", "sky")) {
                        val starChoices = listOf(
                            DropdownChoice("off", "Off", "Plain background without starfield"),
                            DropdownChoice("fixed", "Fixed stars", "Consistent constellation star layout"),
                            DropdownChoice("random", "Random pattern", "Random starfield pattern in the background"),
                        )
                        SettingRow(
                            title = "Star pattern",
                            subtitle = "Random starfield pattern in the background",
                        ) {
                            SpotifyDropdownControl(
                                selectedValue = settings.starPattern,
                                placeholder = "Off",
                                choices = starChoices,
                                onSelect = { id -> onUpdateSettings { it.copy(starPattern = id) } },
                                modifier = Modifier.width(175.dp),
                            )
                        }
                    }
                    if (matches("content", "display", "twinkling", "stars")) {
                        SettingSwitchRow(
                            title = "Twinkling stars",
                            subtitle = "Turn off for still stars. Calmer, and a little easier on the battery.",
                            checked = settings.animatedSky,
                            onCheckedChange = { on -> onUpdateSettings { it.copy(animatedSky = on) } },
                        )
                    }
                    if (matches("content", "display", "comets", "sky")) {
                        SettingSwitchRow(
                            title = "Random comets",
                            subtitle = "Occasional shooting stars drifting across the night sky",
                            checked = settings.randomComets,
                            onCheckedChange = { on -> onUpdateSettings { it.copy(randomComets = on) } },
                        )
                    }
                    if (matches("content", "display", "light", "theme")) {
                        SettingSwitchRow(
                            title = "Light theme",
                            subtitle = "Light surfaces with dark text. The cover colours are not used while it is on.",
                            checked = settings.lightMode,
                            onCheckedChange = { on -> onUpdateSettings { it.copy(lightMode = on) } },
                        )
                    }
                }
            }

            // Colours
            if (showSection("Colours", "colours", "colors", "cover", "accent", "wheel")) {
                SettingsSection("Colours", showDivider = isSearching) {
                    if (matches("colours", "colors", "cover")) {
                        SettingSwitchRow(
                            title = "Colours from the cover",
                            subtitle = "Tint the screens with the colours of the song that is playing",
                            checked = settings.coverTint,
                            onCheckedChange = { on -> onUpdateSettings { it.copy(coverTint = on) } },
                        )
                    }
                    if (matches("colours", "colors", "accent", "wheel")) {
                        SettingRow(
                            title = "Accent colour",
                            subtitle = "Buttons, switches and highlights. Overrides the cover colour for these.",
                        ) {
                            Spacer(Modifier.width(1.dp))
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            OutlinedButton(
                                onClick = { onUpdateSettings { it.copy(accentColor = 0) } },
                                shape = CircleShape,
                                border = BorderStroke(
                                    width = if (settings.accentColor == 0) 2.dp else 1.dp,
                                    color = if (settings.accentColor == 0) tint.text else tint.muted.copy(alpha = 0.45f),
                                ),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                modifier = Modifier.height(34.dp),
                            ) {
                                Text("Default", color = tint.text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                            AccentPalette.presets.forEach { sw ->
                                val selected = settings.accentColor == sw.argb
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(Color(sw.argb))
                                        .border(if (selected) 3.dp else 0.dp, tint.text, CircleShape)
                                        .clickable { onUpdateSettings { it.copy(accentColor = sw.argb) } },
                                )
                            }
                            TextButton(onClick = { showColorWheel = true }) {
                                Text("Colour wheel...", color = tint.accent, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            // Playback
            if (showSection("Playback", "playback", "crossfade", "volume", "normalisation", "normalization", "level", "lufs", "measure", "clipping", "share", "mp3")) {
                SettingsSection("Playback", showDivider = isSearching) {
                    if (matches("playback", "crossfade")) {
                        SettingRow(
                            title = "Crossfade",
                            subtitle = "Overlap the end of a song with the start of the next. Not used on repeat one.",
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                SpotifyTrackSlider(
                                    value = (settings.crossfadeSeconds / 12f).coerceIn(0f, 1f),
                                    enabled = true,
                                    activeColor = tint.accent,
                                    inactiveColor = tint.hoverBg,
                                    thumbColor = tint.text,
                                    alwaysShowThumb = true,
                                    onValueChange = { frac ->
                                        val secs = (frac * 12f).roundToInt().coerceIn(0, 12)
                                        if (secs != settings.crossfadeSeconds) {
                                            onUpdateSettings { it.copy(crossfadeSeconds = secs) }
                                        }
                                    },
                                    onValueChangeFinished = {},
                                    modifier = Modifier.width(180.dp).height(24.dp),
                                )
                                Text(
                                    text = if (settings.crossfadeSeconds == 0) "Off" else "${settings.crossfadeSeconds} s",
                                    color = if (settings.crossfadeSeconds > 0) tint.text else tint.muted,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.width(36.dp),
                                )
                            }
                        }
                    }
                    if (matches("playback", "volume", "normalisation", "normalization")) {
                        val gainChoices = listOf(
                            DropdownChoice("off", "Off", "Play songs at their original mastered volume"),
                            DropdownChoice("track", "Track", "Every song the same loudness"),
                            DropdownChoice("album", "Album", "Keeps an album's own dynamics"),
                        )
                        SettingRow(
                            title = "Volume normalisation",
                            subtitle = "Measures how loud each song really is and sets its volume to the level below",
                        ) {
                            SpotifyDropdownControl(
                                selectedValue = settings.gainMode,
                                placeholder = "Off",
                                choices = gainChoices,
                                onSelect = { mode -> onUpdateSettings { it.copy(gainMode = mode) } },
                                modifier = Modifier.width(175.dp),
                            )
                        }
                    }
                    if (matches("playback", "level", "lufs")) {
                        val levelChoices = listOf(
                            DropdownChoice("quiet", "Quiet (-19 LUFS)", "Extra headroom for quiet listening"),
                            DropdownChoice("normal", "Normal (-14 LUFS)", "Standard balanced loudness"),
                            DropdownChoice("loud", "Loud (-11 LUFS)", "Loud (-11 LUFS, with a limiter)"),
                        )
                        SettingRow(
                            title = "Level",
                            subtitle = "Target loudness for volume normalisation",
                        ) {
                            SpotifyDropdownControl(
                                selectedValue = settings.loudLevel,
                                placeholder = "Normal (-14 LUFS)",
                                choices = levelChoices,
                                onSelect = { lvl -> onUpdateSettings { it.copy(loudLevel = lvl) } },
                                modifier = Modifier.width(175.dp),
                            )
                        }
                    }
                    if (matches("playback", "measure", "auto")) {
                        SettingSwitchRow(
                            title = "Measure songs automatically",
                            subtitle = "New and unmeasured songs are measured in the background, one at a time",
                            checked = settings.autoAnalyse,
                            onCheckedChange = { on -> onUpdateSettings { it.copy(autoAnalyse = on) } },
                        )
                    }
                    if (matches("playback", "save", "mp3", "tags", "measure")) {
                        SettingSwitchRow(
                            title = "Save results in the song files",
                            subtitle = "MP3 only. Written to a copy and swapped in, so other tags and the picture stay.",
                            checked = settings.writeLoudnessTags,
                            onCheckedChange = { on -> onUpdateSettings { it.copy(writeLoudnessTags = on) } },
                        )
                    }
                    if (matches("playback", "measure", "loudness", "library")) {
                        SettingRow(
                            title = "${loudnessProgress.analyzedCount} songs measured",
                            subtitle = if (loudnessProgress.running) {
                                "${loudnessProgress.done}/${loudnessProgress.total}: ${loudnessProgress.currentName}"
                            } else {
                                "Cached in loudness.tsv"
                            },
                        ) {
                            SpotifyPillButton(
                                label = if (loudnessProgress.running) "Cancel" else "Measure library now",
                                onClick = if (loudnessProgress.running) onCancelLoudness else onAnalyseLoudness,
                            )
                        }
                        if (loudnessProgress.running && loudnessProgress.total > 0) {
                            LinearProgressIndicator(
                                progress = { (loudnessProgress.done.toFloat() / loudnessProgress.total).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(4.dp),
                                color = tint.accent,
                                trackColor = tint.hoverBg,
                            )
                        }
                    }
                    if (matches("playback", "clipping", "prevent")) {
                        SettingSwitchRow(
                            title = "Prevent clipping",
                            subtitle = "Never raise a song past its own peak (Loud mode lets the limiter handle it)",
                            checked = settings.preventClipping,
                            onCheckedChange = { on -> onUpdateSettings { it.copy(preventClipping = on) } },
                        )
                    }
                    if (matches("playback", "pause", "zero", "volume")) {
                        SettingSwitchRow(
                            title = "Pause at zero volume",
                            subtitle = "Songs and podcasts pause by themselves when the volume is turned all the way down",
                            checked = settings.pauseAtZeroVolume,
                            onCheckedChange = { on -> onUpdateSettings { it.copy(pauseAtZeroVolume = on) } },
                        )
                    }
                    if (matches("playback", "share", "button")) {
                        val shareChoices = listOf(
                            DropdownChoice("file", "The song file", "Share the local audio file"),
                            DropdownChoice("link", "Its YouTube link", "Share the embedded YouTube source URL"),
                            DropdownChoice("text", "Name and artist as text", "Share title and artist text"),
                        )
                        SettingRow(
                            title = "Share button",
                            subtitle = "What sharing a song sends by default",
                        ) {
                            SpotifyDropdownControl(
                                selectedValue = settings.shareMode,
                                placeholder = "The song file",
                                choices = shareChoices,
                                onSelect = { m -> onUpdateSettings { it.copy(shareMode = m) } },
                                modifier = Modifier.width(195.dp),
                            )
                        }
                    }
                }
            }

            // Downloads
            if (showSection("Downloads", "downloads", "chapters", "dock", "sidebar", "yt-dlp", "ffmpeg")) {
                SettingsSection("Downloads", showDivider = isSearching) {
                    SettingSwitchRow(
                        title = "Enable downloader (yt-dlp + ffmpeg)",
                        subtitle = "Off by default. Turning this on downloads the yt-dlp and ffmpeg helper tools (~100 MB) once; nothing is installed or run until then.",
                        checked = settings.downloaderEnabled,
                        onCheckedChange = { on -> onUpdateSettings { it.copy(downloaderEnabled = on) } },
                    )
                    if (settings.downloaderEnabled && matches("downloads", "dock", "sidebar")) {
                        SettingSwitchRow(
                            title = "Show Downloads in sidebar",
                            subtitle = "Display Downloads & Imports in the left navigation bar",
                            checked = settings.downloadInDock,
                            onCheckedChange = { on -> onUpdateSettings { it.copy(downloadInDock = on) } },
                        )
                    }
                    if (settings.downloaderEnabled && matches("downloads", "chapters", "keep")) {
                        SettingSwitchRow(
                            title = "Keep the full audio of chapter videos",
                            subtitle = "A video with chapters becomes a playlist of songs. With this on, the whole video's audio is also kept so a chapter song can be re-trimmed.",
                            checked = settings.keepChapterSource,
                            onCheckedChange = { on -> onUpdateSettings { it.copy(keepChapterSource = on) } },
                        )
                    }
                }
            }

            // YouTube Music
            if (showSection("YouTube Music", "youtube", "sign", "cookies", "sync")) {
                SettingsSection("YouTube Music", showDivider = isSearching) {
                    SettingRow(
                        title = if (hasYtmCookies) "Signed in" else "Sign in",
                        subtitle = if (hasYtmCookies) {
                            "Cookies imported — authenticated home shelves & history sync ready"
                        } else {
                            "Import Netscape cookies.txt if YouTube asks to confirm you're not a bot or for personalized shelves"
                        },
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SpotifyPillButton(if (hasYtmCookies) "Import cookies again" else "Import cookies.txt") {
                                SwingUtilities.invokeLater {
                                    val chooser = JFileChooser().apply {
                                        dialogTitle = "Select Netscape cookies.txt"
                                        fileFilter = FileNameExtensionFilter("Cookies (*.txt)", "txt")
                                    }
                                    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                        chooser.selectedFile?.let(onImportYtmCookies)
                                    }
                                }
                            }
                            if (hasYtmCookies) {
                                SpotifyPillButton("Sign out") { onClearYtmCookies() }
                            }
                        }
                    }
                    SettingSwitchRow(
                        title = "Sync listening to YouTube Music",
                        subtitle = "Adds the songs you play and like here to your YouTube Music history",
                        checked = settings.syncYtm,
                        onCheckedChange = { on -> onUpdateSettings { it.copy(syncYtm = on) } },
                    )
                }
            }

            // Galaxies (Podcasts)
            if (showSection("Galaxies", "galaxies", "podcasts", "channels", "episodes", "sidebar")) {
                SettingsSection("Galaxies", showDivider = isSearching) {
                    SettingSwitchRow(
                        title = "Show Galaxies in sidebar",
                        subtitle = "Display Galaxies (podcasts) in the left navigation bar",
                        checked = settings.podcastShown,
                        onCheckedChange = { on -> onUpdateSettings { it.copy(podcastShown = on) } },
                    )
                    SettingRow(
                        title = "Followed channels (${podcastChannels.size})",
                        subtitle = "Manage notifications, auto-download, retention, and playback speed",
                    ) {
                        SpotifyPillButton("Open Galaxies", onClick = onOpenPodcasts)
                    }
                    podcastChannels.forEach { ch ->
                        val avatar = rememberRemoteCover(ch.icon)
                        val unplayed = ch.episodes.count { !it.finished }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier.size(36.dp).clip(CircleShape).background(tint.cardBg),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (avatar != null) {
                                    Image(avatar, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                } else {
                                    Icon(Icons.Default.Podcasts, null, tint = tint.muted, modifier = Modifier.size(18.dp))
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(ch.name, color = tint.text, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    text = if (unplayed > 0) "$unplayed to listen to · ${ch.speed}x speed" else "Nothing new · ${ch.speed}x speed",
                                    color = tint.muted,
                                    fontSize = 11.sp,
                                )
                            }
                            Text(
                                text = if (ch.auto) "Auto" else "Manual",
                                color = tint.muted,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
            }

            // Import from Spotify & Open a playlist file
            if (showSection("Import & Playlist files", "import", "spotify", "moonlight", "playlist", "file")) {
                SettingsSection("Import & Playlist files", showDivider = isSearching) {
                    if (matches("import", "spotify")) {
                        SettingRow(
                            title = "Import from Spotify",
                            subtitle = "Paste a public Spotify playlist or album link to match and queue missing songs",
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedTextField(
                                    value = spotifyInput,
                                    onValueChange = { spotifyInput = it },
                                    placeholder = { Text("https://open.spotify.com/playlist/...", fontSize = 12.sp) },
                                    singleLine = true,
                                    textStyle = TextStyle(fontSize = 12.sp),
                                    modifier = Modifier.width(230.dp).trackTextInputFocus(),
                                )
                                SpotifyPillButton(
                                    label = "Load",
                                    enabled = spotifyInput.isNotBlank(),
                                    onClick = {
                                        onImportSpotify(spotifyInput.trim())
                                        spotifyInput = ""
                                    },
                                )
                            }
                        }
                    }
                    if (matches("open", "playlist", "file", "moonlight", "paste")) {
                        SettingRow(
                            title = "Open a playlist file",
                            subtitle = "Choose a .moonlight / .bin file or paste playlist links from clipboard",
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SpotifyPillButton("Paste") {
                                    val txt = clipboard.getText()?.text.orEmpty()
                                    if (txt.isNotBlank()) onImportMoonlightText(txt)
                                }
                                SpotifyPillButton("Choose file") {
                                    SwingUtilities.invokeLater {
                                        val chooser = JFileChooser().apply {
                                            dialogTitle = "Open .moonlight playlist file"
                                            fileFilter = FileNameExtensionFilter("Moonlight playlists (*.moonlight, *.bin, *.json)", "moonlight", "bin", "json")
                                        }
                                        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                            chooser.selectedFile?.let(onImportMoonlightFile)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (importStatus.isNotBlank()) {
                        Text(importStatus, color = tint.accent, fontSize = 12.sp)
                    }
                }
            }

            // Playlists (Share as ZIP + Playlist covers)
            if (showSection("Playlists", "playlists", "share", "zip", "downloads", "covers", "playlist")) {
                SettingsSection("Playlists", showDivider = isSearching) {
                    val playlistChoices = remember(playlists) {
                        playlists.map { pl ->
                            val songWord = if (pl.songs.size == 1) "song" else "songs"
                            DropdownChoice(
                                value = pl.id,
                                title = pl.name,
                                subtitle = "${pl.songs.size} $songWord",
                            )
                        }
                    }
                    SettingRow(
                        title = "Share playlist",
                        subtitle = "Save a playlist directly to your Downloads folder as a full .zip archive or lightweight .moonlight file",
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SpotifyDropdownControl(
                                selectedValue = selectedPlaylist?.id,
                                placeholder = "No playlists",
                                choices = playlistChoices,
                                enabled = playlistChoices.isNotEmpty(),
                                onSelect = { id -> selectedPlaylistId = id },
                                modifier = Modifier.width(200.dp),
                            )
                            SpotifyPillButton(
                                label = "Save ZIP",
                                enabled = selectedPlaylist != null && selectedPlaylist.songs.isNotEmpty(),
                                onClick = { selectedPlaylist?.let(onSharePlaylistZip) },
                            )
                            SpotifyPillButton(
                                label = "Save .moonlight",
                                enabled = selectedPlaylist != null && selectedPlaylist.songs.isNotEmpty(),
                                onClick = { selectedPlaylist?.let(onSharePlaylistMoonlight) },
                            )
                        }
                    }
                    if (playlistShareStatus.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(playlistShareStatus, color = tint.accent, fontSize = 12.sp)
                            if (lastSharedZip != null && lastSharedZip.exists()) {
                                TextButton(
                                    onClick = { onRevealFile(lastSharedZip) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    Text("Show in Explorer", color = tint.text, fontSize = 12.sp)
                                }
                            }
                        }
                    }

                    if (playlists.isNotEmpty()) {
                        Text("Playlist covers", color = tint.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        playlists.forEach { pl ->
                            val plIds = remember(pl, tracksByRef) {
                                pl.songs.mapNotNull { tracksByRef[it.ref]?.id }
                            }
                            val cover = rememberPlaylistCover(listOf(pl.id, pl.name), plIds)
                            val isChosen by produceState(false, pl.id, pl.name, coverRev) {
                                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    hasCustomPlaylistCover(pl.id) || hasCustomPlaylistCover(pl.name)
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable {
                                        SwingUtilities.invokeLater {
                                            val chooser = JFileChooser().apply {
                                                dialogTitle = "Choose cover for ${pl.name}"
                                            }
                                            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                                try {
                                                    pendingCoverCrop = pl.id to chooser.selectedFile.readBytes()
                                                } catch (_: Exception) {
                                                }
                                            }
                                        }
                                    }
                                    .padding(vertical = 4.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Box(
                                    modifier = Modifier.size(38.dp).clip(RoundedCornerShape(4.dp)).background(tint.cardBg),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (cover != null) {
                                        Image(cover, pl.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    } else {
                                        Icon(Icons.AutoMirrored.Filled.QueueMusic, null, tint = tint.muted, modifier = Modifier.size(18.dp))
                                    }
                                }
                                Text(
                                    text = pl.name,
                                    color = tint.text,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = if (isChosen) "Chosen" else "Automatic",
                                    color = if (isChosen) tint.text else tint.muted,
                                    fontSize = 12.sp,
                                )
                                if (isChosen) {
                                    TextButton(
                                        onClick = { onClearPlaylistCover(pl.id) },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                    ) {
                                        Text("Reset", color = tint.muted, fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Library
            if (showSection("Library", "library", "folder", "scan", "covers", "fit", "duplicates", "backup", "restore", "export")) {
                SettingsSection("Library", showDivider = isSearching) {
                    if (matches("library", "folder")) {
                        SettingRow(
                            title = "Moonlight folder",
                            subtitle = settings.libraryRoot,
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SpotifyPillButton("Change folder") {
                                    SwingUtilities.invokeLater {
                                        val chooser = JFileChooser(File(settings.libraryRoot).takeIf { it.exists() }).apply {
                                            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                                            dialogTitle = "Choose Moonlight Library Folder"
                                        }
                                        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                            val chosen = chooser.selectedFile.absolutePath
                                            onUpdateSettings { it.copy(libraryRoot = chosen) }
                                        }
                                    }
                                }
                                SpotifyPillButton("Scan the sky", onClick = onRescanLibrary)
                            }
                        }
                    }
                    if (matches("library", "covers", "fit")) {
                        SettingRow(
                            title = "Fit all covers",
                            subtitle = coverFitStatus.ifBlank {
                                "Cuts black bars off and keeps the main part of a cover that is not square. The picture inside the song file is never changed."
                            },
                        ) {
                            SpotifyPillButton("Fit all covers", onClick = onFitAllCovers)
                        }
                    }
                    if (matches("library", "duplicates")) {
                        SettingRow(
                            title = "Find duplicate songs",
                            subtitle = "Songs with the same title, artist and length, or from the same link",
                        ) {
                            SpotifyPillButton("Find duplicates", onClick = onOpenDuplicates)
                        }
                    }
                    if (matches("library", "backup", "restore", "zip")) {
                        SettingRow(
                            title = "Backup",
                            subtitle = backupStatus.ifBlank {
                                "A backup is a ZIP file in your Downloads folder with your songs, playlists and covers"
                            },
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SpotifyPillButton("Create backup") {
                                    SwingUtilities.invokeLater {
                                        val def = BackupManager.defaultBackupFile()
                                        val chooser = JFileChooser(def.parentFile).apply {
                                            dialogTitle = "Save Portable Moonlight Backup (.zip)"
                                            selectedFile = def
                                            fileFilter = FileNameExtensionFilter("Moonlight Backup (*.zip)", "zip")
                                        }
                                        if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
                                            val chosen = chooser.selectedFile ?: return@invokeLater
                                            val finalZip = if (chosen.name.endsWith(".zip", true)) chosen else File("${chosen.absolutePath}.zip")
                                            onCreateBackup(finalZip)
                                        }
                                    }
                                }
                                SpotifyPillButton("Restore from backup") {
                                    SwingUtilities.invokeLater {
                                        val chooser = JFileChooser().apply {
                                            dialogTitle = "Select Moonlight Backup (.zip)"
                                            fileFilter = FileNameExtensionFilter("Moonlight Backup (*.zip)", "zip")
                                        }
                                        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                            chooser.selectedFile?.let(onRestoreBackup)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (matches("library", "settings", "mirror", "export")) {
                        SettingRow(
                            title = "Mirror settings and channels",
                            subtitle = "Export compose-settings.json in your Moonlight folder for Moonlight Android compatibility",
                        ) {
                            SpotifyPillButton("Export settings", onClick = onMirrorSettings)
                        }
                    }
                }
            }

            // Phone Sync (Spotify-Connect-style panel)
            if (showSection("Phone Sync", "lan", "sync", "phone", "android", "pair", "qr", "pin", "wifi", "playlist", "connect", "device", "name")) {
                SettingsSection("Phone Sync", showDivider = isSearching) {
                    PhoneSyncPanel(
                        lanSyncEnabled = settings.lanSyncEnabled,
                        syncStatus = syncStatus,
                        onSetLanSyncEnabled = onSetLanSyncEnabled,
                        onStartPairing = onStartLanSyncPairing,
                        onCancelPairing = onCancelLanSyncPairing,
                        onUnpairDevice = onUnpairLanSyncDevice,
                        onUpdateDeviceName = onUpdateLanSyncDeviceName,
                    )
                }
            }

            // Keyboard shortcuts
            if (showSection("Keyboard shortcuts", "keyboard", "shortcut", "hotkey", "space", "pause", "play", "arrow", "seek", "shuffle", "repeat", "mute", "queue")) {
                SettingsSection("Keyboard shortcuts", showDivider = isSearching) {
                    KeyboardShortcutsList()
                }
            }

            // About and updates
            if (showSection("About and updates", "about", "updates", "version", "credits", "whats new")) {
                SettingsSection("About and updates", showDivider = false) {
                    SettingRow(
                        title = "Moonlight",
                        subtitle = updateStatus.ifBlank { "Version v${AppVersion.CURRENT}" },
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SpotifyPillButton("Check for updates", onClick = onCheckUpdates)
                            SpotifyPillButton("What's New", onClick = onOpenWhatsNew)
                            SpotifyPillButton("Credits", onClick = onOpenCredits)
                        }
                    }
                    val rel = updateRelease
                    if (rel != null && rel.asset != null && downloadedUpdateFile == null) {
                        Button(
                            onClick = { onDownloadUpdate(rel) },
                            enabled = !updateDownloading,
                            colors = ButtonDefaults.buttonColors(containerColor = tint.accent, contentColor = tint.accentInk),
                            shape = CircleShape,
                        ) {
                            Text(
                                text = if (updateDownloading) "Downloading ${rel.tag}..." else "Download ${rel.tag} (${rel.asset!!.name})",
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    if (downloadedUpdateFile != null) {
                        Button(
                            onClick = { onInstallUpdate(downloadedUpdateFile) },
                            colors = ButtonDefaults.buttonColors(containerColor = tint.accent, contentColor = tint.accentInk),
                            shape = CircleShape,
                        ) {
                            Text("Install & Restart (${downloadedUpdateFile.name})", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            if (!hasAnySearchHit) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "No settings match \"${searchText.trim()}\"",
                        color = tint.muted,
                        fontSize = 14.sp,
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(scrollState),
        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = 3.dp, top = 6.dp, bottom = 6.dp),
    )
    }

    if (showColorWheel) {
        ColorWheelDialog(
            title = "Accent colour",
            initialArgb = if (settings.accentColor == 0) 0xFF1DB954.toInt() else settings.accentColor,
            onDone = { picked ->
                onUpdateSettings { it.copy(accentColor = picked) }
                showColorWheel = false
            },
            onCancel = { showColorWheel = false },
        )
    }

    pendingCoverCrop?.let { (playlistId, bytes) ->
        CoverCropDialog(
            imageBytes = bytes,
            onCrop = { x, y, sz ->
                onSetPlaylistCover(playlistId, bytes, x, y, sz)
                pendingCoverCrop = null
            },
            onDismiss = { pendingCoverCrop = null },
        )
    }
}

@Composable
private fun SettingsMenuRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val tint = LocalDesktopTint.current
    Surface(
        color = tint.cardBg.copy(alpha = 0.7f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, tint.hoverBg.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(tint.hoverBg.copy(alpha = 0.7f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint.accent,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = tint.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = tint.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = tint.muted,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    showDivider: Boolean = true,
    content: @Composable () -> Unit,
) {
    val tint = LocalDesktopTint.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(title, color = tint.text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        content()
        if (showDivider) {
            Spacer(Modifier.height(4.dp))
            HorizontalDivider(color = tint.hoverBg.copy(alpha = 0.65f))
        }
    }
}

@Composable
private fun SettingRow(
    title: String,
    subtitle: String? = null,
    control: @Composable () -> Unit,
) {
    val tint = LocalDesktopTint.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 24.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = tint.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, color = tint.muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        control()
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val tint = LocalDesktopTint.current
    SettingRow(title = title, subtitle = subtitle) {
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = tint.accent,
                checkedBorderColor = tint.accent,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = tint.hoverBg,
                uncheckedBorderColor = tint.muted.copy(alpha = 0.45f),
            ),
        )
    }
}

@Composable
private fun SpotifyPillButton(
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val tint = LocalDesktopTint.current
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        border = BorderStroke(1.dp, if (enabled) tint.muted.copy(alpha = 0.5f) else tint.hoverBg),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        modifier = Modifier.height(34.dp),
    ) {
        Text(
            text = label,
            color = if (enabled) tint.text else tint.muted.copy(alpha = 0.45f),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun <T> SpotifyDropdownControl(
    selectedValue: T?,
    placeholder: String,
    choices: List<DropdownChoice<T>>,
    enabled: Boolean = true,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tint = LocalDesktopTint.current
    var expanded by remember { mutableStateOf(false) }
    val current = choices.firstOrNull { it.value == selectedValue }

    Box(modifier = modifier) {
        Surface(
            color = tint.cardBg,
            shape = RoundedCornerShape(4.dp),
            border = BorderStroke(1.dp, tint.hoverBg),
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .clip(RoundedCornerShape(4.dp))
                .clickable(enabled = enabled) { expanded = true },
        ) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = current?.title ?: placeholder,
                    color = if (enabled) tint.text else tint.muted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    Icons.Default.ArrowDropDown,
                    contentDescription = null,
                    tint = tint.muted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.background(tint.cardBg).widthIn(min = 240.dp, max = 320.dp),
        ) {
            choices.forEach { choice ->
                val isSelected = choice.value == selectedValue
                DropdownMenuItem(
                    onClick = {
                        expanded = false
                        onSelect(choice.value)
                    },
                    text = {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = choice.title,
                                    color = if (isSelected) tint.accent else tint.text,
                                    fontSize = 13.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                choice.subtitle?.let { sub ->
                                    Text(
                                        text = sub,
                                        color = if (isSelected) tint.accent.copy(alpha = 0.85f) else tint.muted,
                                        fontSize = 11.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (isSelected) {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = "Selected",
                                    tint = tint.text,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    },
                )
            }
        }
    }
}
