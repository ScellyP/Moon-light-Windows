package com.scell.moonlight.desktop.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scell.moonlight.audio.PlaybackState
import com.scell.moonlight.audio.RepeatMode
import com.scell.moonlight.audio.SleepTimer
import com.scell.moonlight.desktop.state.RightPanelTab
import com.scell.moonlight.desktop.state.rememberTrackCover
import com.scell.moonlight.desktop.theme.LocalDesktopTint
import com.scell.moonlight.model.MoonlightInfo

@Composable
fun BottomPlayerBar(
    playback: PlaybackState,
    liked: Boolean,
    loudnessLabel: String? = null,
    showRightPanel: Boolean,
    rightPanelTab: RightPanelTab,
    onToggleLike: () -> Unit,
    onToggleShuffle: () -> Unit,
    onPrevious: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onCycleRepeat: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onSetSleepTimer: (Int) -> Unit,
    onToggleRightPanel: (RightPanelTab) -> Unit,
    onOpenFullscreen: () -> Unit,
    onClearStatus: () -> Unit = {},
) {
    val tint = LocalDesktopTint.current
    val track = playback.currentTrack
    val cover = rememberTrackCover(track?.id)
    val canControl = playback.backendAvailable && (track != null || playback.queueIds.isNotEmpty())

    var lastNonZeroVolume by remember { mutableFloatStateOf(0.8f) }
    if (playback.volume > 0.01f) lastNonZeroVolume = playback.volume

    var scrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    var pendingSeekTargetMs by remember { mutableStateOf<Long?>(null) }
    val durMs = playback.durationMs.coerceAtLeast(1L)
    if (pendingSeekTargetMs != null && kotlin.math.abs(playback.positionMs - pendingSeekTargetMs!!) < 1500L) {
        pendingSeekTargetMs = null
    }
    val liveFraction = (playback.positionMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
    val shownFraction = when {
        scrubbing -> scrubFraction
        pendingSeekTargetMs != null -> (pendingSeekTargetMs!!.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
        else -> liveFraction
    }
    val shownPosMs = when {
        scrubbing -> (scrubFraction * durMs).toLong()
        pendingSeekTargetMs != null -> pendingSeekTargetMs!!
        else -> playback.positionMs
    }

    var sleepMenuOpen by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(86.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(tint.frameBg)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Left: Track cover, title/artist or explicit error banner, like button
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(tint.cardBg)
                    .clickable(enabled = track != null, onClick = onOpenFullscreen),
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
                    Icon(Icons.Default.MusicNote, contentDescription = null, tint = tint.muted)
                }
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = track?.title ?: MoonlightInfo.APP_NAME,
                    color = tint.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val statusErr = playback.statusMessage
                when {
                    !playback.backendAvailable -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = Color(0xFFEB5757),
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = "Audio engine unavailable",
                                color = Color(0xFFEB5757),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    statusErr != null -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = Color(0xFFEB5757),
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = statusErr,
                                color = Color(0xFFEB5757),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Dismiss error",
                                tint = tint.muted,
                                modifier = Modifier
                                    .size(13.dp)
                                    .clip(CircleShape)
                                    .clickable(onClick = onClearStatus),
                            )
                        }
                    }
                    else -> {
                        Text(
                            text = track?.artist?.ifBlank { "Local library" } ?: "No track playing",
                            color = tint.muted,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (track != null) {
                IconButton(onClick = onToggleLike, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = "Like",
                        tint = if (liked) tint.accent else tint.muted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        // Center: Transport buttons + Interactive Seekbar with timestamps & A-B pins
        Column(
            modifier = Modifier.weight(1.6f).padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                IconButton(
                    onClick = onToggleShuffle,
                    enabled = canControl,
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        Icons.Default.Shuffle,
                        contentDescription = "Shuffle",
                        tint = when {
                            !canControl -> tint.muted.copy(alpha = 0.35f)
                            playback.shuffleEnabled -> tint.accent
                            else -> tint.muted
                        },
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(
                    onClick = onPrevious,
                    enabled = canControl,
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        Icons.Default.SkipPrevious,
                        contentDescription = "Previous",
                        tint = if (canControl) tint.text else tint.muted.copy(alpha = 0.35f),
                        modifier = Modifier.size(22.dp),
                    )
                }
                val playInteraction = remember { MutableInteractionSource() }
                val playHovered by playInteraction.collectIsHoveredAsState()
                val playScale by animateFloatAsState(if (canControl && playHovered) 1.07f else 1f, tween(130))
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .graphicsLayer(scaleX = playScale, scaleY = playScale)
                        .clip(CircleShape)
                        .background(if (canControl) tint.text else tint.hoverBg)
                        .hoverable(playInteraction)
                        .clickable(enabled = canControl, onClick = onTogglePlay),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (playback.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (playback.isPlaying) "Pause" else "Play",
                        tint = if (canControl) tint.frameBg else tint.muted.copy(alpha = 0.45f),
                        modifier = Modifier.size(22.dp),
                    )
                }
                IconButton(
                    onClick = onNext,
                    enabled = canControl,
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        Icons.Default.SkipNext,
                        contentDescription = "Next",
                        tint = if (canControl) tint.text else tint.muted.copy(alpha = 0.35f),
                        modifier = Modifier.size(22.dp),
                    )
                }
                IconButton(
                    onClick = onCycleRepeat,
                    enabled = canControl,
                    modifier = Modifier.size(30.dp),
                ) {
                    val repeatIcon = if (playback.repeatMode == RepeatMode.ONE) {
                        Icons.Default.RepeatOne
                    } else {
                        Icons.Default.Repeat
                    }
                    Icon(
                        repeatIcon,
                        contentDescription = "Repeat",
                        tint = when {
                            !canControl -> tint.muted.copy(alpha = 0.35f)
                            playback.repeatMode != RepeatMode.OFF -> tint.accent
                            else -> tint.muted
                        },
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = formatTime(shownPosMs),
                    color = tint.muted,
                    fontSize = 11.sp,
                    textAlign = TextAlign.End,
                    modifier = Modifier.widthIn(min = 34.dp),
                )
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    SpotifyTrackSlider(
                        value = if (track != null) shownFraction else 0f,
                        enabled = track != null,
                        activeColor = tint.accent,
                        inactiveColor = tint.hoverBg,
                        thumbColor = tint.text,
                        alwaysShowThumb = false,
                        onValueChange = {
                            scrubbing = true
                            scrubFraction = it
                        },
                        onValueChangeFinished = {
                            val targetMs = (scrubFraction * durMs).toLong()
                            pendingSeekTargetMs = targetMs
                            scrubbing = false
                            onSeekTo(targetMs)
                        },
                        modifier = Modifier.fillMaxWidth().height(18.dp),
                    )
                    if (playback.loopStartMs != null) {
                        Surface(
                            color = tint.accent.copy(alpha = 0.25f),
                            shape = CircleShape,
                            modifier = Modifier.align(Alignment.TopEnd),
                        ) {
                            Text(
                                text = if (playback.loopEndMs != null) "A–B" else "A…",
                                color = tint.accent,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 5.dp),
                            )
                        }
                    }
                }
                Text(
                    text = formatTime(playback.durationMs),
                    color = tint.muted,
                    fontSize = 11.sp,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.widthIn(min = 34.dp),
                )
            }
        }

        // Right: LUFS indicator, Panels, Sleep Timer, Volume, Fullscreen
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            if (!loudnessLabel.isNullOrBlank()) {
                Text(
                    text = loudnessLabel.substringBefore(" •"),
                    color = tint.muted,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(end = 6.dp),
                )
            }
            IconButton(
                onClick = { onToggleRightPanel(RightPanelTab.NOW_PLAYING) },
                modifier = Modifier.size(30.dp),
            ) {
                Icon(
                    Icons.Default.Slideshow,
                    contentDescription = "Now Playing Panel",
                    tint = if (showRightPanel && rightPanelTab == RightPanelTab.NOW_PLAYING) tint.accent else tint.muted,
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(
                onClick = { onToggleRightPanel(RightPanelTab.QUEUE) },
                modifier = Modifier.size(30.dp),
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.QueueMusic,
                    contentDescription = "Queue Panel",
                    tint = if (showRightPanel && rightPanelTab == RightPanelTab.QUEUE) tint.accent else tint.muted,
                    modifier = Modifier.size(18.dp),
                )
            }

            Box {
                IconButton(onClick = { sleepMenuOpen = true }, modifier = Modifier.size(30.dp)) {
                    Icon(
                        Icons.Default.Bedtime,
                        contentDescription = "Sleep Timer",
                        tint = if (playback.sleepMinutes != SleepTimer.OFF) tint.accent else tint.muted,
                        modifier = Modifier.size(17.dp),
                    )
                }
                DropdownMenu(expanded = sleepMenuOpen, onDismissRequest = { sleepMenuOpen = false }) {
                    listOf(
                        SleepTimer.OFF to "Off",
                        15 to "15 minutes",
                        30 to "30 minutes",
                        60 to "60 minutes",
                        SleepTimer.END_OF_TRACK to "End of track",
                    ).forEach { (value, label) ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = if (playback.sleepMinutes == value) "✓ $label" else label,
                                    color = if (playback.sleepMinutes == value) tint.accent else Color.Unspecified,
                                )
                            },
                            onClick = {
                                onSetSleepTimer(value)
                                sleepMenuOpen = false
                            },
                        )
                    }
                }
            }

            IconButton(
                onClick = {
                    onVolumeChange(if (playback.volume <= 0.01f) lastNonZeroVolume else 0f)
                },
                modifier = Modifier.size(30.dp),
            ) {
                Icon(
                    imageVector = if (playback.volume <= 0.01f) {
                        Icons.AutoMirrored.Filled.VolumeOff
                    } else {
                        Icons.AutoMirrored.Filled.VolumeUp
                    },
                    contentDescription = "Mute",
                    tint = if (playback.volume <= 0.01f) tint.accent else tint.muted,
                    modifier = Modifier.size(18.dp),
                )
            }

            SpotifyTrackSlider(
                value = playback.volume,
                enabled = true,
                activeColor = tint.accent,
                inactiveColor = tint.hoverBg,
                thumbColor = tint.text,
                alwaysShowThumb = false,
                onValueChange = onVolumeChange,
                onValueChangeFinished = {},
                modifier = Modifier.width(94.dp).height(18.dp),
            )

            IconButton(
                onClick = onOpenFullscreen,
                enabled = track != null,
                modifier = Modifier.size(30.dp),
            ) {
                Icon(
                    Icons.Default.Fullscreen,
                    contentDescription = "Fullscreen Now Playing",
                    tint = if (track != null) tint.muted else tint.muted.copy(alpha = 0.35f),
                    modifier = Modifier.size(19.dp),
                )
            }
        }
    }
}

@Composable
internal fun SpotifyTrackSlider(
    value: Float,
    enabled: Boolean,
    activeColor: Color,
    inactiveColor: Color,
    thumbColor: Color,
    alwaysShowThumb: Boolean,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    val clamped = value.coerceIn(0f, 1f)
    val showThumb = enabled && (alwaysShowThumb || hovered || dragging)
    val thumbScale by animateFloatAsState(if (showThumb) 1f else 0f, tween(150))
    val barThicknessDp by animateFloatAsState(if (hovered || dragging) 5f else 4f, tween(150))

    Box(
        modifier = modifier
            .hoverable(interaction)
            .then(
                if (enabled) {
                    Modifier
                        .pointerInput(Unit) {
                            detectTapGestures { offset ->
                                val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                onValueChange(frac)
                                onValueChangeFinished()
                            }
                        }
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { offset ->
                                    dragging = true
                                    val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    onValueChange(frac)
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val frac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    onValueChange(frac)
                                },
                                onDragEnd = {
                                    dragging = false
                                    onValueChangeFinished()
                                },
                                onDragCancel = {
                                    dragging = false
                                    onValueChangeFinished()
                                },
                            )
                        }
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize().alpha(if (enabled) 1f else 0.45f)) {
            val trackH = barThicknessDp.dp.toPx()
            val radius = CornerRadius(trackH / 2f, trackH / 2f)
            val cy = size.height / 2f
            val thumbR = 5.5.dp.toPx() * thumbScale
            val pad = 6.dp.toPx()
            val trackW = (size.width - pad * 2).coerceAtLeast(1f)

            drawRoundRect(
                color = inactiveColor,
                topLeft = Offset(pad, cy - trackH / 2f),
                size = Size(trackW, trackH),
                cornerRadius = radius,
            )
            val activeW = trackW * clamped
            if (activeW > 0.5f) {
                drawRoundRect(
                    color = if (hovered || dragging) activeColor else activeColor.copy(alpha = 0.9f),
                    topLeft = Offset(pad, cy - trackH / 2f),
                    size = Size(activeW, trackH),
                    cornerRadius = radius,
                )
            }
            if (thumbR > 0.25f) {
                drawCircle(
                    color = thumbColor,
                    radius = thumbR,
                    center = Offset(pad + activeW, cy),
                )
            }
        }
    }
}

fun formatTime(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSec = ms / 1000L
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "$min:${sec.toString().padStart(2, '0')}"
}
