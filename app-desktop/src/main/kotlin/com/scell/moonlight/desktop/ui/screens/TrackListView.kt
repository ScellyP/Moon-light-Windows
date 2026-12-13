package com.scell.moonlight.desktop.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scell.moonlight.desktop.state.rememberTrackCover
import com.scell.moonlight.desktop.theme.LocalDesktopTint
import com.scell.moonlight.desktop.ui.components.formatTime
import com.scell.moonlight.model.Track
import kotlin.math.roundToInt

/**
 * Interactive Spotify-style track list used in Phase 3 for All Songs, Liked, Recents,
 * Playlist Detail, and Search results (expanded with collapsing headers & context menus in Phase 4).
 */
@Composable
fun TrackListView(
    title: String,
    subtitle: String,
    tracks: List<Track>,
    currentTrackId: String?,
    isLiked: (Track) -> Boolean,
    onPlayTrack: (List<String>, String) -> Unit,
    onShufflePlay: (List<String>) -> Unit,
    onToggleLike: (Track) -> Unit,
) {
    val tint = LocalDesktopTint.current
    val ids = tracks.map { it.id }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = tint.text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text(subtitle, color = tint.muted, fontSize = 13.sp)
            }
            if (tracks.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { onPlayTrack(ids, ids.first()) },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = tint.accent, contentColor = tint.accentInk),
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Play", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(onClick = { onShufflePlay(ids) }, shape = CircleShape) {
                        Icon(Icons.Default.Shuffle, contentDescription = null, tint = tint.text, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Shuffle", color = tint.text)
                    }
                }
            }
        }

        if (tracks.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "No songs found yet. Place audio files in your Moonlight/Songs folder or click Scan in Settings.",
                    color = tint.muted,
                    fontSize = 14.sp,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                itemsIndexed(tracks, key = { _, t -> t.id }) { index, track ->
                    val active = track.id == currentTrackId
                    val liked = isLiked(track)
                    val cover = rememberTrackCover(track.id)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (active) tint.hoverBg else Color.Transparent)
                            .clickable { onPlayTrack(ids, track.id) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${index + 1}",
                            color = if (active) tint.accent else tint.muted,
                            fontSize = 13.sp,
                            modifier = Modifier.width(32.dp),
                        )
                        Box(
                            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)).background(tint.cardBg),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (cover != null) {
                                Image(bitmap = cover, contentDescription = track.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            } else {
                                Icon(Icons.Default.MusicNote, contentDescription = null, tint = tint.muted, modifier = Modifier.size(18.dp))
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1.4f)) {
                            Text(
                                text = track.title,
                                color = if (active) tint.accent else tint.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = track.artist.ifBlank { "Unknown artist" },
                                color = tint.muted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = track.album,
                            color = tint.muted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                        )
                        IconButton(onClick = { onToggleLike(track) }, modifier = Modifier.size(30.dp)) {
                            Icon(
                                if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                contentDescription = "Like",
                                tint = if (liked) tint.accent else tint.muted,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = formatTime((track.durationSec * 1000.0).roundToInt().toLong()),
                            color = tint.muted,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }
    }
}
