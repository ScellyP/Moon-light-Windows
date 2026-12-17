package com.scell.moonlight.desktop.ui.screens

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scell.moonlight.desktop.state.rememberRemoteCover
import com.scell.moonlight.desktop.theme.LocalDesktopTint
import com.scell.moonlight.desktop.ui.components.formatTime
import com.scell.moonlight.desktop.ui.components.trackTextInputFocus
import com.scell.moonlight.network.PodcastStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val KEEP_OPTIONS = listOf(0, 3, 5, 10, 20)
private val SPEED_OPTIONS = listOf(0.75, 1.0, 1.25, 1.5, 1.75, 2.0)

/**
 * YouTube Podcasts Hub matching Android's PodcastHub:
 * - Follow up to 10 channels via @handle, channel URL, or UC... ID
 * - Manual + 30-min background feed polling
 * - Per-channel playback speed, auto-download, retention keep count, and listened tracking
 * - Episode resume timestamps and 1-click download/play
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PodcastsScreen(
    channels: List<PodcastStore.Channel>,
    busy: Boolean,
    statusMessage: String,
    onAddChannel: (String) -> Unit,
    onRemoveChannel: (String) -> Unit,
    onRefreshAll: () -> Unit,
    onUpdateOptions: (channelId: String, auto: Boolean?, keep: Int?, speed: Double?, notify: Boolean?) -> Unit,
    onPlayEpisode: (PodcastStore.Channel, PodcastStore.Episode) -> Unit,
    onDownloadEpisode: (PodcastStore.Channel, PodcastStore.Episode) -> Unit,
    onToggleListened: (channelId: String, videoId: String) -> Unit,
) {
    val tint = LocalDesktopTint.current
    var channelInput by remember { mutableStateOf("") }
    var selectedChannelId by remember(channels.size) {
        mutableStateOf(channels.firstOrNull()?.id)
    }

    LaunchedEffect(channels) {
        if (selectedChannelId == null || channels.none { it.id == selectedChannelId }) {
            selectedChannelId = channels.firstOrNull()?.id
        }
    }

    val selected = channels.firstOrNull { it.id == selectedChannelId }
    val dateFmt = remember { SimpleDateFormat("MMM d, yyyy", Locale.US) }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text("Galaxies", color = tint.text, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
                Text("${channels.size} / ${PodcastStore.MAX_CHANNELS} YouTube channels followed", color = tint.muted, fontSize = 12.sp)
            }
            OutlinedButton(enabled = !busy && channels.isNotEmpty(), onClick = onRefreshAll) {
                Icon(Icons.Default.Refresh, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (busy) "Refreshing..." else "Refresh Feeds")
            }
        }

        // Follow channel bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedTextField(
                value = channelInput,
                onValueChange = { channelInput = it },
                label = { Text("YouTube @handle, channel URL, or UC... ID") },
                singleLine = true,
                modifier = Modifier.weight(1f).trackTextInputFocus(),
            )
            Button(
                enabled = !busy && channelInput.isNotBlank() && channels.size < PodcastStore.MAX_CHANNELS,
                onClick = {
                    onAddChannel(channelInput.trim())
                    channelInput = ""
                },
                colors = ButtonDefaults.buttonColors(containerColor = tint.accent, contentColor = tint.accentInk),
            ) {
                Text("Follow", fontWeight = FontWeight.Bold)
            }
        }

        if (statusMessage.isNotBlank()) {
            Text(statusMessage, color = tint.accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }

        if (channels.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Podcasts, null, tint = tint.muted, modifier = Modifier.size(48.dp))
                    Text("Follow a YouTube creator or podcast above", color = tint.text, fontWeight = FontWeight.SemiBold)
                    Text("New episodes appear here automatically with per-channel speed and resume progress.", color = tint.muted, fontSize = 12.sp)
                }
            }
            return
        }

        // Followed channels row
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(channels, key = { it.id }) { ch ->
                val isSelected = ch.id == selected?.id
                val avatar = rememberRemoteCover(ch.icon)
                Surface(
                    color = if (isSelected) tint.hoverBg else tint.cardBg,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .border(if (isSelected) 1.dp else 0.dp, if (isSelected) tint.accent else Color.Transparent, RoundedCornerShape(10.dp))
                        .clickable { selectedChannelId = ch.id },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier.size(36.dp).clip(CircleShape).background(tint.frameBg),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (avatar != null) {
                                Image(avatar, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            } else {
                                Icon(Icons.Default.Podcasts, null, tint = tint.muted, modifier = Modifier.size(18.dp))
                            }
                        }
                        Column {
                            Text(ch.name, color = tint.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${ch.episodes.size} episodes", color = tint.muted, fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        selected?.let { ch ->
            // Per-channel settings card
            Surface(color = tint.cardBg, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(ch.name, color = tint.text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        IconButton(onClick = { onRemoveChannel(ch.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Unfollow", tint = Color(0xFFEB5757))
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Auto-download new", color = tint.text, fontSize = 13.sp)
                            Switch(checked = ch.auto, onCheckedChange = { onUpdateOptions(ch.id, it, null, null, null) })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Notifications", color = tint.text, fontSize = 13.sp)
                            Switch(checked = ch.notify, onCheckedChange = { onUpdateOptions(ch.id, null, null, null, it) })
                        }
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Speed:", color = tint.muted, fontSize = 12.sp, modifier = Modifier.align(Alignment.CenterVertically))
                        SPEED_OPTIONS.forEach { spd ->
                            FilterChip(
                                selected = ch.speed == spd,
                                onClick = { onUpdateOptions(ch.id, null, null, spd, null) },
                                label = { Text("${spd}x", fontSize = 12.sp) },
                            )
                        }
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Keep downloads:", color = tint.muted, fontSize = 12.sp, modifier = Modifier.align(Alignment.CenterVertically))
                        KEEP_OPTIONS.forEach { k ->
                            FilterChip(
                                selected = ch.keep == k,
                                onClick = { onUpdateOptions(ch.id, null, k, null, null) },
                                label = { Text(if (k == 0) "All" else "Latest $k", fontSize = 12.sp) },
                            )
                        }
                    }
                }
            }

            // Episodes list
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                itemsIndexed(ch.episodes, key = { idx, ep -> "ep-$idx-${ep.videoId}" }) { _, ep ->
                    val downloaded = remember(ep.path) { ep.path.isNotBlank() && File(ep.path).isFile }
                    val listened = ep.finished || ep.videoId in ch.listened
                    Surface(color = tint.cardBg.copy(alpha = 0.78f), shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = ep.title,
                                    color = if (listened) tint.muted else tint.text,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val parts = buildList {
                                    if (ep.publishedMs > 0L) add(dateFmt.format(Date(ep.publishedMs)))
                                    if (ep.durationSec > 0) add(formatTime(ep.durationSec * 1000L))
                                    if (ep.positionSec > 5 && !ep.finished) add("Resume at ${formatTime(ep.positionSec * 1000L)}")
                                    if (downloaded) add("Offline MP3") else if (ep.state == "downloading" || ep.state == "queued") add(ep.state)
                                    if (ep.state == "failed" && ep.message.isNotBlank()) add("Error: ${ep.message}")
                                }
                                Text(parts.joinToString(" • "), color = tint.muted, fontSize = 12.sp)
                            }

                            IconButton(onClick = { onToggleListened(ch.id, ep.videoId) }) {
                                Icon(
                                    imageVector = if (listened) Icons.Default.CheckCircle else Icons.Default.CheckCircleOutline,
                                    contentDescription = if (listened) "Mark unplayed" else "Mark listened",
                                    tint = if (listened) tint.accent else tint.muted,
                                )
                            }

                            if (!downloaded) {
                                IconButton(
                                    enabled = ep.state != "downloading" && ep.state != "queued",
                                    onClick = { onDownloadEpisode(ch, ep) },
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = "Download episode", tint = tint.text)
                                }
                            }

                            Button(
                                onClick = { onPlayEpisode(ch, ep) },
                                colors = ButtonDefaults.buttonColors(containerColor = tint.accent, contentColor = tint.accentInk),
                            ) {
                                Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (ep.positionSec > 5 && !ep.finished) "Resume" else "Play")
                            }
                        }
                    }
                }
            }
        }
    }
}
