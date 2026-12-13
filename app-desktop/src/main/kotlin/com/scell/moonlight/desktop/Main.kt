package com.scell.moonlight.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.scell.moonlight.desktop.theme.MoonlightDesktopTheme
import com.scell.moonlight.desktop.theme.SpotifyColors
import com.scell.moonlight.model.MoonlightInfo
import org.jetbrains.skia.Image as SkiaImage

enum class NavTab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Default.Home),
    SEARCH("Search", Icons.Default.Search),
    LIBRARY("Your Library", Icons.Default.LibraryMusic),
    PODCASTS("Podcasts", Icons.Default.Podcasts),
    DOWNLOADS("Downloads", Icons.Default.Download),
}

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

    Window(
        onCloseRequest = ::exitApplication,
        state = windowState,
        title = "${MoonlightInfo.APP_NAME} — Desktop",
        icon = appIcon,
    ) {
        MoonlightDesktopTheme(darkTheme = true) {
            MoonlightPhase0Shell(appIcon = appIcon)
        }
    }
}

@Composable
fun MoonlightPhase0Shell(appIcon: Painter = remember { loadResourcePainter("icons/moonlight.png") }) {
    var activeTab by remember { mutableStateOf(NavTab.HOME) }
    var showRightPanel by remember { mutableStateOf(true) }
    var showCredits by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SpotifyColors.FrameBlack)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TopNavigationBar(
            appIcon = appIcon,
            onCreditsClick = { showCredits = true },
            onToggleRightPanel = { showRightPanel = !showRightPanel },
        )

        Row(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LeftSidebar(
                activeTab = activeTab,
                onSelectTab = { activeTab = it },
            )

            MainViewport(
                activeTab = activeTab,
                onOpenCredits = { showCredits = true },
                modifier = Modifier.weight(1f),
            )

            if (showRightPanel) {
                RightPanel()
            }
        }

        BottomPlayerBar()
    }

    if (showCredits) {
        CreditsDialog(onDismiss = { showCredits = false })
    }
}

@Composable
private fun TopNavigationBar(
    appIcon: Painter,
    onCreditsClick: () -> Unit,
    onToggleRightPanel: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Image(
                painter = appIcon,
                contentDescription = "Moonlight",
                modifier = Modifier.size(30.dp).clip(CircleShape),
            )
            Text(
                text = MoonlightInfo.APP_NAME,
                color = SpotifyColors.TextPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
            )
            Spacer(Modifier.width(8.dp))
            IconButton(onClick = {}, modifier = Modifier.size(32.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = SpotifyColors.TextSecondary)
            }
            IconButton(onClick = {}, modifier = Modifier.size(32.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Forward", tint = SpotifyColors.TextSecondary)
            }
        }

        Surface(
            color = SpotifyColors.CardDark,
            shape = CircleShape,
            modifier = Modifier.widthIn(min = 260.dp, max = 460.dp).height(38.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Default.Search, contentDescription = null, tint = SpotifyColors.TextSecondary, modifier = Modifier.size(18.dp))
                Text(
                    text = "Search songs, playlists, or @youtube...",
                    color = SpotifyColors.TextSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AssistChip(
                onClick = onCreditsClick,
                label = { Text("Credits", fontSize = 12.sp) },
                leadingIcon = { Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(16.dp)) },
            )
            IconButton(onClick = onToggleRightPanel) {
                Icon(
                    Icons.AutoMirrored.Filled.QueueMusic,
                    contentDescription = "Toggle Queue Panel",
                    tint = SpotifyColors.TextSecondary,
                )
            }
        }
    }
}

@Composable
private fun LeftSidebar(
    activeTab: NavTab,
    onSelectTab: (NavTab) -> Unit,
) {
    Column(
        modifier = Modifier
            .width(240.dp)
            .fillMaxHeight()
            .clip(RoundedCornerShape(10.dp))
            .background(SpotifyColors.PanelDark)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        NavTab.entries.forEach { tab ->
            val selected = tab == activeTab
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (selected) SpotifyColors.HoverSurface else Color.Transparent)
                    .clickable { onSelectTab(tab) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = tab.icon,
                    contentDescription = tab.label,
                    tint = if (selected) SpotifyColors.TextPrimary else SpotifyColors.TextSecondary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = tab.label,
                    color = if (selected) SpotifyColors.TextPrimary else SpotifyColors.TextSecondary,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    fontSize = 14.sp,
                )
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = SpotifyColors.CardElevated)

        Text(
            text = "CONSTELLATIONS",
            color = SpotifyColors.TextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp),
        )

        listOf("All Songs", "Liked Songs", "Recently Played").forEach { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Default.MusicNote, contentDescription = null, tint = SpotifyColors.SpotifyGreen, modifier = Modifier.size(16.dp))
                Text(item, color = SpotifyColors.TextSecondary, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun MainViewport(
    activeTab: NavTab,
    onOpenCredits: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(10.dp))
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF1B3A2A), SpotifyColors.PanelDark, SpotifyColors.PanelDark),
                ),
            )
            .padding(24.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(
                text = "Moonlight Desktop — ${activeTab.label}",
                color = SpotifyColors.TextPrimary,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "Phase 0 project scaffold is live with multi-module Kotlin architecture, Spotify Dark palette, and packaging setup.",
                color = SpotifyColors.TextSecondary,
                fontSize = 14.sp,
            )
            Surface(
                color = SpotifyColors.CardDark,
                shape = RoundedCornerShape(10.dp),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Ready for Phase 1–7", color = SpotifyColors.SpotifyGreen, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "• Next: Port Moonlight Android storage & library scanner (Songs/, Audio/, playlists/*.json)\n" +
                            "• Audio: Dual-player vlcj (libvlc) + crossfade + BS.1770 loudness\n" +
                            "• UI Reference: Gurupreet's ComposeSpotifyDesktop",
                        color = SpotifyColors.TextSecondary,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                    )
                    Button(
                        onClick = onOpenCredits,
                        colors = ButtonDefaults.buttonColors(containerColor = SpotifyColors.SpotifyGreen, contentColor = Color.Black),
                    ) {
                        Text("View Credits & References", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun RightPanel() {
    Column(
        modifier = Modifier
            .width(280.dp)
            .fillMaxHeight()
            .clip(RoundedCornerShape(10.dp))
            .background(SpotifyColors.PanelDark)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Now Playing", color = SpotifyColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(8.dp))
                .background(SpotifyColors.CardElevated),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.Album, contentDescription = null, tint = SpotifyColors.TextMuted, modifier = Modifier.size(64.dp))
        }
        Text("No track loaded", color = SpotifyColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        Text("Phase 2 wires vlcj playback & queue", color = SpotifyColors.TextSecondary, fontSize = 12.sp)
    }
}

@Composable
private fun BottomPlayerBar() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(78.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(SpotifyColors.FrameBlack)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                modifier = Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)).background(SpotifyColors.CardElevated),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.MusicNote, contentDescription = null, tint = SpotifyColors.TextMuted)
            }
            Column {
                Text("Moonlight Desktop", color = SpotifyColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text("Ready", color = SpotifyColors.TextSecondary, fontSize = 11.sp)
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(Icons.Default.Shuffle, contentDescription = "Shuffle", tint = SpotifyColors.TextSecondary, modifier = Modifier.size(20.dp))
            Icon(Icons.Default.SkipPrevious, contentDescription = "Previous", tint = SpotifyColors.TextSecondary, modifier = Modifier.size(24.dp))
            Box(
                modifier = Modifier.size(36.dp).clip(CircleShape).background(SpotifyColors.TextPrimary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = "Play", tint = Color.Black, modifier = Modifier.size(22.dp))
            }
            Icon(Icons.Default.SkipNext, contentDescription = "Next", tint = SpotifyColors.TextSecondary, modifier = Modifier.size(24.dp))
            Icon(Icons.Default.Repeat, contentDescription = "Repeat", tint = SpotifyColors.TextSecondary, modifier = Modifier.size(20.dp))
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = "Volume", tint = SpotifyColors.TextSecondary, modifier = Modifier.size(20.dp))
            Box(
                modifier = Modifier.width(88.dp).height(4.dp).clip(CircleShape).background(SpotifyColors.HoverSurface),
            ) {
                Box(modifier = Modifier.fillMaxWidth(0.75f).fillMaxHeight().background(SpotifyColors.SpotifyGreen))
            }
        }
    }
}

@Composable
private fun CreditsDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SpotifyColors.CardDark,
        titleContentColor = SpotifyColors.TextPrimary,
        textContentColor = SpotifyColors.TextSecondary,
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
                Text("Close", color = SpotifyColors.SpotifyGreen)
            }
        },
    )
}
