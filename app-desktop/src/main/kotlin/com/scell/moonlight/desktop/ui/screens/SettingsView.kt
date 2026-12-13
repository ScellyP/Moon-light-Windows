package com.scell.moonlight.desktop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scell.moonlight.desktop.theme.AccentPalette
import com.scell.moonlight.desktop.theme.LocalDesktopTint
import com.scell.moonlight.desktop.ui.components.ColorWheelDialog
import com.scell.moonlight.model.AppSettings
import java.io.File
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.filechooser.FileNameExtensionFilter
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsView(
    settings: AppSettings,
    coverFitStatus: String = "",
    hasYtmCookies: Boolean = false,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onRescanLibrary: () -> Unit,
    onFitAllCovers: () -> Unit = {},
    onOpenDuplicates: () -> Unit = {},
    onImportYtmCookies: (File) -> Unit = {},
    onClearYtmCookies: () -> Unit = {},
    onOpenCredits: () -> Unit,
) {
    val tint = LocalDesktopTint.current
    var showColorWheel by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Text("Settings", color = tint.text, fontSize = 26.sp, fontWeight = FontWeight.Bold)

        // Library Root
        SettingsCard("Library") {
            Text("Moonlight folder", color = tint.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(settings.libraryRoot, color = tint.muted, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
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
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = tint.accent, contentColor = tint.accentInk),
                ) {
                    Text("Change Folder", fontWeight = FontWeight.SemiBold)
                }
                TextButton(onClick = onRescanLibrary) {
                    Text("Scan the sky", color = tint.accent)
                }
                TextButton(onClick = onFitAllCovers) {
                    Text("Fit all covers", color = tint.accent)
                }
                TextButton(onClick = onOpenDuplicates) {
                    Text("Find duplicates", color = tint.accent)
                }
            }
            if (coverFitStatus.isNotBlank()) {
                Text(coverFitStatus, color = tint.accent, fontSize = 12.sp)
            }
            var userName by remember(settings.userName) { mutableStateOf(settings.userName) }
            OutlinedTextField(
                value = userName,
                onValueChange = {
                    userName = it.take(40)
                    onUpdateSettings { s -> s.copy(userName = userName) }
                },
                label = { Text("Your name (Home greeting)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // Theme, Starfield & Accent
        SettingsCard("Appearance & Starfield") {
            SettingSwitchRow(
                title = "Light theme",
                subtitle = "Use a light Spotify surface palette",
                checked = settings.lightMode,
                onCheckedChange = { on -> onUpdateSettings { it.copy(lightMode = on) } },
            )
            SettingSwitchRow(
                title = "Dynamic cover colour",
                subtitle = "Tint header wash and accents from the playing cover art",
                checked = settings.coverTint,
                onCheckedChange = { on -> onUpdateSettings { it.copy(coverTint = on) } },
            )

            Text("Starfield sky", color = tint.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("off" to "Off", "fixed" to "Fixed stars", "random" to "Random pattern").forEach { (id, label) ->
                    FilterChip(
                        selected = settings.starPattern == id,
                        onClick = { onUpdateSettings { it.copy(starPattern = id) } },
                        label = { Text(label, fontSize = 12.sp) },
                    )
                }
            }
            SettingSwitchRow(
                title = "Twinkling stars",
                subtitle = "Animate stars gently in fullscreen & background sky",
                checked = settings.animatedSky,
                onCheckedChange = { on -> onUpdateSettings { it.copy(animatedSky = on) } },
            )
            SettingSwitchRow(
                title = "Random comets",
                subtitle = "Occasional comet streak across the sky",
                checked = settings.randomComets,
                onCheckedChange = { on -> onUpdateSettings { it.copy(randomComets = on) } },
            )

            Text("Accent colour", color = tint.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilterChip(
                    selected = settings.accentColor == 0,
                    onClick = { onUpdateSettings { it.copy(accentColor = 0) } },
                    label = { Text("Default", fontSize = 12.sp) },
                )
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
                    Text("Colour wheel...", color = tint.accent)
                }
            }
        }

        // Playback
        SettingsCard("Playback") {
            Text(
                text = "Crossfade: ${settings.crossfadeSeconds}s",
                color = tint.text,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
            )
            Slider(
                value = settings.crossfadeSeconds.toFloat(),
                valueRange = 0f..12f,
                steps = 11,
                onValueChange = { v ->
                    onUpdateSettings { it.copy(crossfadeSeconds = v.roundToInt().coerceIn(0, 12)) }
                },
            )
            SettingSwitchRow(
                title = "Pause at 0 volume",
                subtitle = "Automatically pause playback if volume reaches 0%",
                checked = settings.pauseAtZeroVolume,
                onCheckedChange = { on -> onUpdateSettings { it.copy(pauseAtZeroVolume = on) } },
            )
            SettingSwitchRow(
                title = "Show Downloads tab",
                subtitle = "Display Downloads in the left navigation bar",
                checked = settings.downloadInDock,
                onCheckedChange = { on -> onUpdateSettings { it.copy(downloadInDock = on) } },
            )
            SettingSwitchRow(
                title = "Show Podcasts tab",
                subtitle = "Display Podcasts in the left navigation bar",
                checked = settings.podcastShown,
                onCheckedChange = { on -> onUpdateSettings { it.copy(podcastShown = on) } },
            )
            SettingSwitchRow(
                title = "Keep full chapter source audio",
                subtitle = "Retain original full audio after chapter splits so offsets can be re-trimmed",
                checked = settings.keepChapterSource,
                onCheckedChange = { on -> onUpdateSettings { it.copy(keepChapterSource = on) } },
            )
        }

        // YouTube Music & Cookies
        SettingsCard("YouTube Music") {
            Text(
                text = if (hasYtmCookies) "Cookies imported (authenticated home shelves & history sync ready)" else "Signed out (public online search & streaming available)",
                color = tint.muted,
                fontSize = 12.sp,
            )
            SettingSwitchRow(
                title = "Sync plays & likes to YouTube Music",
                subtitle = "Reports played and liked tracks when cookies are imported",
                checked = settings.syncYtm,
                onCheckedChange = { on -> onUpdateSettings { it.copy(syncYtm = on) } },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        SwingUtilities.invokeLater {
                            val chooser = JFileChooser().apply {
                                dialogTitle = "Select Netscape cookies.txt"
                                fileFilter = FileNameExtensionFilter("Cookies (*.txt)", "txt")
                            }
                            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                chooser.selectedFile?.let(onImportYtmCookies)
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = tint.accent, contentColor = tint.accentInk),
                ) {
                    Text("Import cookies.txt...", fontWeight = FontWeight.Bold)
                }
                if (hasYtmCookies) {
                    OutlinedButton(onClick = onClearYtmCookies) {
                        Text("Clear cookies")
                    }
                }
            }
        }

        // About & Credits
        SettingsCard("About & Credits") {
            Text(
                text = "Moonlight Desktop — inspired by Gurupreet's ComposeSpotifyDesktop and powered by Moonlight Android compatibility.",
                color = tint.muted,
                fontSize = 13.sp,
            )
            TextButton(onClick = onOpenCredits) {
                Text("View Credits & Notices", color = tint.accent)
            }
        }

        Spacer(Modifier.height(16.dp))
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
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit,
) {
    val tint = LocalDesktopTint.current
    Surface(
        color = tint.cardBg,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(title, color = tint.accent, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            content()
        }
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
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = tint.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = tint.muted, fontSize = 12.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
