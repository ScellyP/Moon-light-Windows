package com.scell.moonlight.desktop.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scell.moonlight.audio.PlaybackState
import com.scell.moonlight.audio.SleepTimer
import com.scell.moonlight.desktop.state.RightPanelTab
import com.scell.moonlight.desktop.state.rememberTrackCover
import com.scell.moonlight.desktop.theme.LocalDesktopTint
import com.scell.moonlight.model.Track

@Composable
fun RightPanel(
    tab: RightPanelTab,
    panelWidth: Dp = 308.dp,
    playback: PlaybackState,
    liked: Boolean,
    resolveTrack: (String) -> Track?,
    onSelectTab: (RightPanelTab) -> Unit,
    onClosePanel: () -> Unit,
    onToggleLike: () -> Unit,
    onCycleLoop: () -> Unit,
    onPlayQueueIndex: (Int) -> Unit,
    onMoveQueueItem: (Int, Int) -> Unit,
    onRemoveQueueItem: (String) -> Unit,
) {
    val tint = LocalDesktopTint.current

    Column(
        modifier = Modifier
            .width(panelWidth)
            .fillMaxHeight()
            .clip(RoundedCornerShape(10.dp))
            .background(tint.panelBg)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PanelTabPill("Now Playing", tab == RightPanelTab.NOW_PLAYING) {
                    onSelectTab(RightPanelTab.NOW_PLAYING)
                }
                PanelTabPill("Queue", tab == RightPanelTab.QUEUE) {
                    onSelectTab(RightPanelTab.QUEUE)
                }
            }
            IconButton(onClick = onClosePanel, modifier = Modifier.size(26.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Close panel", tint = tint.muted, modifier = Modifier.size(16.dp))
            }
        }

        when (tab) {
            RightPanelTab.NOW_PLAYING -> NowPlayingTabContent(
                playback = playback,
                liked = liked,
                resolveTrack = resolveTrack,
                onToggleLike = onToggleLike,
                onCycleLoop = onCycleLoop,
                onOpenQueue = { onSelectTab(RightPanelTab.QUEUE) },
            )
            RightPanelTab.QUEUE -> QueueTabContent(
                playback = playback,
                resolveTrack = resolveTrack,
                onPlayIndex = onPlayQueueIndex,
                onMove = onMoveQueueItem,
                onRemove = onRemoveQueueItem,
            )
        }
    }
}

@Composable
private fun PanelTabPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val tint = LocalDesktopTint.current
    Surface(
        color = if (selected) tint.hoverBg else Color.Transparent,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            color = if (selected) tint.text else tint.muted,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun NowPlayingTabContent(
    playback: PlaybackState,
    liked: Boolean,
    resolveTrack: (String) -> Track?,
    onToggleLike: () -> Unit,
    onCycleLoop: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    val tint = LocalDesktopTint.current
    val track = playback.currentTrack
    val cover = rememberTrackCover(track?.id)

    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(8.dp))
                .background(tint.cardBg),
            contentAlignment = Alignment.Center,
        ) {
            if (cover != null) {
                Image(
                    bitmap = cover,
                    contentDescription = track?.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(Icons.Default.Album, contentDescription = null, tint = tint.muted, modifier = Modifier.size(68.dp))
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track?.title ?: "No track selected",
                    color = tint.text,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = track?.artist?.ifBlank { "Local library" } ?: "Pick a song to begin",
                    color = tint.muted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (track != null) {
                IconButton(onClick = onToggleLike) {
                    Icon(
                        if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = "Like",
                        tint = if (liked) tint.accent else tint.muted,
                    )
                }
            }
        }

        if (track != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val loopA = playback.loopStartMs
                val loopB = playback.loopEndMs
                val loopLabel = when {
                    loopA != null && loopB != null ->
                        "A–B ${formatTime(loopA)}–${formatTime(loopB)}"
                    loopA != null -> "Mark B (${formatTime(loopA)})"
                    else -> "A–B Loop"
                }
                AssistChip(
                    onClick = onCycleLoop,
                    label = { Text(loopLabel, fontSize = 11.sp) },
                    leadingIcon = { Icon(Icons.Default.Loop, contentDescription = null, modifier = Modifier.size(15.dp)) },
                )
                if (playback.sleepMinutes != SleepTimer.OFF) {
                    AssistChip(
                        onClick = {},
                        label = {
                            val txt = if (playback.sleepMinutes == SleepTimer.END_OF_TRACK) {
                                "End of track"
                            } else {
                                "${playback.sleepMinutes}m sleep"
                            }
                            Text(txt, fontSize = 11.sp)
                        },
                    )
                }
            }
        }

        val nextId = playback.queueIds.getOrNull(playback.queueIndex + 1)
        val nextTrack = nextId?.let(resolveTrack)
        if (nextTrack != null) {
            Surface(
                color = tint.cardBg,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onOpenQueue),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Next in queue", color = tint.muted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text(nextTrack.title, color = tint.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(nextTrack.artist.ifBlank { "Local library" }, color = tint.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun QueueTabContent(
    playback: PlaybackState,
    resolveTrack: (String) -> Track?,
    onPlayIndex: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onRemove: (String) -> Unit,
) {
    val tint = LocalDesktopTint.current
    if (playback.queueIds.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Queue is empty", color = tint.muted, fontSize = 13.sp)
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        itemsIndexed(playback.queueIds, key = { idx, id -> "$idx-$id" }) { idx, id ->
            val track = resolveTrack(id)
            val isCurrent = idx == playback.queueIndex
            if (idx == playback.queueIndex + 1) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp), color = tint.hoverBg)
                Text(
                    text = "Next up",
                    color = tint.muted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (isCurrent) tint.hoverBg else Color.Transparent)
                    .clickable { onPlayIndex(idx) }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track?.title ?: id.substringAfterLast('/'),
                        color = if (isCurrent) tint.accent else tint.text,
                        fontSize = 13.sp,
                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = track?.artist?.ifBlank { "Local library" } ?: "",
                        color = tint.muted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!isCurrent) {
                    if (idx > 0) {
                        IconButton(onClick = { onMove(idx, idx - 1) }, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Default.ArrowUpward, contentDescription = "Move up", tint = tint.muted, modifier = Modifier.size(14.dp))
                        }
                    }
                    if (idx < playback.queueIds.lastIndex) {
                        IconButton(onClick = { onMove(idx, idx + 1) }, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Default.ArrowDownward, contentDescription = "Move down", tint = tint.muted, modifier = Modifier.size(14.dp))
                        }
                    }
                    IconButton(onClick = { onRemove(id) }, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Remove", tint = tint.muted, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }
    }
}
