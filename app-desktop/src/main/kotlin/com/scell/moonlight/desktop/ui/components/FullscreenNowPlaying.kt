package com.scell.moonlight.desktop.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scell.moonlight.audio.PlaybackState
import com.scell.moonlight.audio.RepeatMode
import com.scell.moonlight.desktop.state.rememberTrackCover
import com.scell.moonlight.desktop.theme.LocalDesktopTint
import com.scell.moonlight.model.AppSettings

@Composable
fun FullscreenNowPlaying(
    playback: PlaybackState,
    settings: AppSettings,
    liked: Boolean,
    onClose: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleShuffle: () -> Unit,
    onPrevious: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onCycleRepeat: () -> Unit,
    onSeekTo: (Long) -> Unit,
) {
    val tint = LocalDesktopTint.current
    val track = playback.currentTrack
    val cover = rememberTrackCover(track?.id)

    var scrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    val durMs = playback.durationMs.coerceAtLeast(1L)
    val liveFraction = (playback.positionMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
    val shownFraction = if (scrubbing) scrubFraction else liveFraction
    val shownPosMs = if (scrubbing) (scrubFraction * durMs).toLong() else playback.positionMs

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .background(
                Brush.verticalGradient(
                    colors = listOf(tint.headerWash, tint.panelBg, tint.frameBg),
                ),
            ),
    ) {
        val compact = maxHeight < 620.dp
        val artSide = if (compact) 210.dp else 300.dp
        Starfield(settings = settings)

        IconButton(
            onClick = onClose,
            modifier = Modifier.align(Alignment.TopEnd).padding(20.dp),
        ) {
            Icon(Icons.Default.CloseFullscreen, contentDescription = "Exit Fullscreen", tint = tint.text)
        }

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .widthIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 32.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (compact) 14.dp else 18.dp),
        ) {
            Box(
                modifier = Modifier
                    .sizeIn(maxWidth = artSide, maxHeight = artSide)
                    .size(artSide)
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(14.dp))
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
                    Icon(Icons.Default.Album, contentDescription = null, tint = tint.muted, modifier = Modifier.size(96.dp))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track?.title ?: "No track loaded",
                        color = tint.text,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = track?.artist?.ifBlank { "Local library" } ?: "",
                        color = tint.muted,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (track != null) {
                    IconButton(onClick = onToggleLike) {
                        Icon(
                            imageVector = if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = "Like",
                            tint = if (liked) tint.accent else tint.muted,
                        )
                    }
                }
            }

            Column(modifier = Modifier.fillMaxWidth()) {
                SpotifyTrackSlider(
                    value = if (track != null) shownFraction else 0f,
                    enabled = track != null,
                    activeColor = tint.accent,
                    inactiveColor = tint.hoverBg,
                    thumbColor = tint.text,
                    alwaysShowThumb = true,
                    onValueChange = { scrubbing = true; scrubFraction = it },
                    onValueChangeFinished = {
                        scrubbing = false
                        onSeekTo((scrubFraction * durMs).toLong())
                    },
                    modifier = Modifier.fillMaxWidth().height(20.dp),
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(formatTime(shownPosMs), color = tint.muted, fontSize = 12.sp)
                    Text(formatTime(playback.durationMs), color = tint.muted, fontSize = 12.sp)
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                IconButton(onClick = onToggleShuffle) {
                    Icon(Icons.Default.Shuffle, contentDescription = "Shuffle", tint = if (playback.shuffleEnabled) tint.accent else tint.muted)
                }
                IconButton(onClick = onPrevious) {
                    Icon(Icons.Default.SkipPrevious, contentDescription = "Previous", tint = tint.text, modifier = Modifier.size(34.dp))
                }
                val playInteraction = remember { MutableInteractionSource() }
                val playHovered by playInteraction.collectIsHoveredAsState()
                val playScale by animateFloatAsState(if (playHovered) 1.07f else 1f, tween(130))
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .graphicsLayer(scaleX = playScale, scaleY = playScale)
                        .clip(CircleShape)
                        .background(tint.text)
                        .hoverable(playInteraction)
                        .clickable(onClick = onTogglePlay),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (playback.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (playback.isPlaying) "Pause" else "Play",
                        tint = tint.frameBg,
                        modifier = Modifier.size(32.dp),
                    )
                }
                IconButton(onClick = onNext) {
                    Icon(Icons.Default.SkipNext, contentDescription = "Next", tint = tint.text, modifier = Modifier.size(34.dp))
                }
                IconButton(onClick = onCycleRepeat) {
                    val icon = if (playback.repeatMode == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat
                    Icon(icon, contentDescription = "Repeat", tint = if (playback.repeatMode != RepeatMode.OFF) tint.accent else tint.muted)
                }
            }

            Spacer(Modifier.height(4.dp))
        }
    }
}
