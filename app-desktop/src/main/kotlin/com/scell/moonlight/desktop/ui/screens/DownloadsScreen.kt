package com.scell.moonlight.desktop.ui.screens

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scell.moonlight.desktop.downloader.DownloadEngine
import com.scell.moonlight.desktop.downloader.ToolManager
import com.scell.moonlight.desktop.theme.LocalDesktopTint
import com.scell.moonlight.desktop.ui.components.trackTextInputFocus
import java.io.File
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.filechooser.FileNameExtensionFilter

private enum class DownloadsTab(val label: String) {
    URL_OR_CHAPTERS("YouTube / Chapters"),
    SPOTIFY_IMPORT("Spotify Link"),
    MOONLIGHT_FILE(".moonlight File"),
}

/**
 * Windows Downloads & Imports Hub:
 * - yt-dlp / ffmpeg one-click toolchain installer & updater
 * - Direct YouTube/playlist/search downloader with chapter splitting
 * - Spotify playlist embed importer
 * - Portable .moonlight file importer
 * - Live active & completed download queue
 */
@Composable
fun DownloadsScreen(
    toolStatus: ToolManager.Status,
    toolInstalling: String?,
    jobs: List<DownloadEngine.DownloadJob>,
    importStatus: String,
    onInstallYtDlp: () -> Unit,
    onInstallFfmpeg: () -> Unit,
    onUpdateYtDlp: () -> Unit,
    onDownloadUrl: (rawInput: String, titleOverride: String?, playlistName: String?, splitChapters: Boolean) -> Unit,
    onImportSpotify: (String) -> Unit,
    onImportMoonlightFile: (File) -> Unit,
    onCancelJob: (String) -> Unit,
    onCancelAll: () -> Unit,
    onClearFinished: () -> Unit,
) {
    val tint = LocalDesktopTint.current
    var tab by remember { mutableStateOf(DownloadsTab.URL_OR_CHAPTERS) }

    var urlInput by remember { mutableStateOf("") }
    var titleOverride by remember { mutableStateOf("") }
    var targetPlaylist by remember { mutableStateOf("") }
    var splitChapters by remember { mutableStateOf(false) }
    var spotifyInput by remember { mutableStateOf("") }

    val listState = rememberLazyListState()
    Box(modifier = Modifier.fillMaxSize()) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item("controls") {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
        Text("Downloads & Imports", color = tint.text, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)

        // Toolchain status card
        Surface(color = tint.cardBg, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = if (toolStatus.ready) "Downloader Toolchain Ready" else "Downloader Tools Required",
                        color = tint.text,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                    )
                    val ytLine = toolStatus.ytdlp?.let { f ->
                        val ver = toolStatus.ytdlpVersion?.let { "v$it" } ?: "installed"
                        "yt-dlp $ver — ${f.absolutePath}"
                    } ?: "yt-dlp: missing"
                    val ffLine = toolStatus.ffmpeg?.let { f ->
                        val ver = toolStatus.ffmpegVersion?.let { "v$it" } ?: "installed"
                        "ffmpeg $ver — ${f.absolutePath}"
                    } ?: "ffmpeg: missing"
                    Text(
                        text = ytLine,
                        color = if (toolStatus.ytdlp != null) tint.muted else Color(0xFFF2C94C),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (toolInstalling != null) "$ffLine   •   $toolInstalling" else ffLine,
                        color = if (toolStatus.ffmpeg != null) tint.muted else Color(0xFFF2C94C),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (toolStatus.ytdlp == null) {
                        Button(
                            enabled = toolInstalling == null,
                            onClick = onInstallYtDlp,
                            colors = ButtonDefaults.buttonColors(containerColor = tint.accent, contentColor = tint.accentInk),
                        ) {
                            Icon(Icons.Default.SystemUpdateAlt, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Install yt-dlp")
                        }
                    } else {
                        OutlinedButton(enabled = toolInstalling == null, onClick = onUpdateYtDlp) {
                            Text("Update yt-dlp")
                        }
                    }
                    if (toolStatus.ffmpeg == null) {
                        Button(
                            enabled = toolInstalling == null,
                            onClick = onInstallFfmpeg,
                            colors = ButtonDefaults.buttonColors(containerColor = tint.accent, contentColor = tint.accentInk),
                        ) {
                            Icon(Icons.Default.SystemUpdateAlt, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Install ffmpeg")
                        }
                    }
                }
            }
        }

        // Source Tabs
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DownloadsTab.entries.forEach { t ->
                FilterChip(
                    selected = tab == t,
                    onClick = { tab = t },
                    label = { Text(t.label) },
                )
            }
        }

        Surface(
            color = tint.cardBg,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 236.dp),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (tab) {
                    DownloadsTab.URL_OR_CHAPTERS -> {
                        Text(
                            "Paste a YouTube / YouTube Music song, playlist URL, or search keywords",
                            color = tint.text,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                        )
                        OutlinedTextField(
                            value = urlInput,
                            onValueChange = { urlInput = it },
                            label = { Text("YouTube URL, playlist link, or search query") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().trackTextInputFocus(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = titleOverride,
                                onValueChange = { titleOverride = it },
                                label = { Text("Custom song title (optional)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f).trackTextInputFocus(),
                            )
                            OutlinedTextField(
                                value = targetPlaylist,
                                onValueChange = { targetPlaylist = it },
                                label = { Text("Add to playlist (optional)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f).trackTextInputFocus(),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = splitChapters, onCheckedChange = { splitChapters = it })
                                Text("Split video chapters into album playlist", color = tint.text, fontSize = 13.sp)
                            }
                            Button(
                                enabled = urlInput.isNotBlank() && toolStatus.ready,
                                onClick = {
                                    onDownloadUrl(
                                        urlInput.trim(),
                                        titleOverride.trim().ifBlank { null },
                                        targetPlaylist.trim().ifBlank { null },
                                        splitChapters,
                                    )
                                    urlInput = ""
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = tint.accent, contentColor = tint.accentInk),
                            ) {
                                Icon(Icons.Default.Download, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Start Download", fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    DownloadsTab.SPOTIFY_IMPORT -> {
                        Text(
                            "Import tracks from a public Spotify playlist, album, or track URL",
                            color = tint.text,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                        )
                        Text(
                            "Moonlight matches existing songs in your library and downloads missing tracks automatically.",
                            color = tint.muted,
                            fontSize = 12.sp,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = spotifyInput,
                                onValueChange = { spotifyInput = it },
                                label = { Text("https://open.spotify.com/playlist/... or spotify:playlist:...") },
                                singleLine = true,
                                modifier = Modifier.weight(1f).trackTextInputFocus(),
                            )
                            Button(
                                enabled = spotifyInput.isNotBlank(),
                                onClick = {
                                    onImportSpotify(spotifyInput.trim())
                                    spotifyInput = ""
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = tint.accent, contentColor = tint.accentInk),
                            ) {
                                Text("Import", fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    DownloadsTab.MOONLIGHT_FILE -> {
                        Text(
                            "Import a portable .moonlight playlist file from Moonlight Android",
                            color = tint.text,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                        )
                        Text(
                            "Local tracks are matched automatically; missing songs are queued via yt-dlp.",
                            color = tint.muted,
                            fontSize = 12.sp,
                        )
                        Button(
                            onClick = {
                                SwingUtilities.invokeLater {
                                    val chooser = JFileChooser().apply {
                                        dialogTitle = "Open .moonlight playlist file"
                                        fileFilter = FileNameExtensionFilter("Moonlight playlists (*.moonlight, *.json)", "moonlight", "json")
                                    }
                                    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                        chooser.selectedFile?.let(onImportMoonlightFile)
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = tint.accent, contentColor = tint.accentInk),
                        ) {
                            Icon(Icons.Default.FileOpen, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Choose .moonlight File...", fontWeight = FontWeight.Bold)
                        }
                    }
                }

                if (importStatus.isNotBlank()) {
                    Text(importStatus, color = tint.accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        // Queue Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Download Queue (${jobs.size})", color = tint.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (jobs.any { it.state in setOf(DownloadEngine.JobState.QUEUED, DownloadEngine.JobState.PROBING, DownloadEngine.JobState.DOWNLOADING, DownloadEngine.JobState.PROCESSING) }) {
                    TextButton(onClick = onCancelAll) {
                        Text("Cancel all", color = Color(0xFFEB5757))
                    }
                }
                if (jobs.any { it.state in setOf(DownloadEngine.JobState.DONE, DownloadEngine.JobState.FAILED, DownloadEngine.JobState.CANCELLED) }) {
                    TextButton(onClick = onClearFinished) {
                        Text("Clear finished", color = tint.muted)
                    }
                }
            }
        }

        if (jobs.isEmpty()) {
            Box(modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                Text("No downloads in queue.", color = tint.muted, fontSize = 13.sp)
            }
        }
        }
        }
        itemsIndexed(jobs, key = { idx, job -> "job-$idx-${job.id}" }) { _, job ->
                    Surface(color = tint.cardBg, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            when (job.state) {
                                DownloadEngine.JobState.DONE ->
                                    Icon(Icons.Default.CheckCircle, null, tint = tint.accent, modifier = Modifier.size(20.dp))
                                DownloadEngine.JobState.FAILED, DownloadEngine.JobState.CANCELLED ->
                                    Icon(Icons.Default.ErrorOutline, null, tint = Color(0xFFEB5757), modifier = Modifier.size(20.dp))
                                else ->
                                    Icon(Icons.Default.Download, null, tint = tint.muted, modifier = Modifier.size(20.dp))
                            }

                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = job.title,
                                        color = tint.text,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    job.playlistName?.let { pl ->
                                        Text("→ $pl", color = tint.accent, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                                Text(
                                    text = job.error ?: job.statusText,
                                    color = if (job.state == DownloadEngine.JobState.FAILED) Color(0xFFEB5757) else tint.muted,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (job.state == DownloadEngine.JobState.DOWNLOADING || job.state == DownloadEngine.JobState.PROCESSING) {
                                    LinearProgressIndicator(
                                        progress = { job.progress.coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth().height(4.dp),
                                        color = tint.accent,
                                        trackColor = tint.hoverBg,
                                    )
                                }
                            }

                            if (job.state in setOf(
                                    DownloadEngine.JobState.QUEUED,
                                    DownloadEngine.JobState.PROBING,
                                    DownloadEngine.JobState.DOWNLOADING,
                                    DownloadEngine.JobState.PROCESSING,
                                )
                            ) {
                                IconButton(onClick = { onCancelJob(job.id) }) {
                                    Icon(Icons.Default.Cancel, contentDescription = "Cancel", tint = tint.muted)
                                }
                            }
                        }
                    }
                }
    }
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(listState),
        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = 3.dp, top = 6.dp, bottom = 6.dp),
    )
    }
}
