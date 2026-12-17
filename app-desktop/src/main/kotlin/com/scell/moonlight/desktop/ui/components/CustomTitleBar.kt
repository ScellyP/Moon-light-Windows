package com.scell.moonlight.desktop.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.FilterNone
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowScope
import androidx.compose.ui.window.WindowState
import com.scell.moonlight.desktop.theme.LocalDesktopTint
import com.scell.moonlight.library.MoonPhase
import com.scell.moonlight.model.MoonlightInfo
import com.scell.moonlight.sync.SyncServerStatus

/**
 * Unified custom frameless titlebar blending seamlessly into the #000000 Spotify Desktop frame.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun WindowScope.CustomTitleBar(
    windowState: WindowState,
    appIcon: Painter,
    canGoBack: Boolean,
    canGoForward: Boolean,
    searchQuery: String,
    moonPhase: MoonPhase.Info,
    scanning: Boolean,
    syncStatus: SyncServerStatus = SyncServerStatus(),
    searchFocusRequester: FocusRequester,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onSearchChange: (String) -> Unit,
    onSearchStep: (Int) -> Unit = {},
    onSearchActivate: () -> Unit = {},
    onRescan: () -> Unit,
    onOpenLanSync: () -> Unit = {},
    onOpenSettings: () -> Unit,
    onClose: () -> Unit,
) {
    val tint = LocalDesktopTint.current
    val focusManager = LocalFocusManager.current

    fun toggleMaximize() {
        windowState.placement = if (windowState.placement == WindowPlacement.Maximized) {
            WindowPlacement.Floating
        } else {
            WindowPlacement.Maximized
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .background(tint.frameBg),
    ) {
        WindowDraggableArea(
            modifier = Modifier
                .fillMaxSize()
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                    onDoubleClick = ::toggleMaximize,
                ),
        ) {
            Box(Modifier.fillMaxSize())
        }

        Layout(
            modifier = Modifier.fillMaxSize(),
            content = {
                // 0: Left controls
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(end = 6.dp),
                    ) {
                        Image(
                            painter = appIcon,
                            contentDescription = MoonlightInfo.APP_NAME,
                            modifier = Modifier.size(26.dp).clip(CircleShape),
                        )
                        Text(
                            text = MoonlightInfo.APP_NAME,
                            color = tint.text,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                        )
                    }
                    IconButton(onClick = onBack, enabled = canGoBack, modifier = Modifier.size(32.dp)) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = if (canGoBack) tint.text else tint.muted.copy(alpha = 0.35f),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(onClick = onForward, enabled = canGoForward, modifier = Modifier.size(32.dp)) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = "Forward",
                            tint = if (canGoForward) tint.text else tint.muted.copy(alpha = 0.35f),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                // 1: Centered Spotify-style Search Pill
                Surface(
                    color = tint.cardBg,
                    shape = CircleShape,
                    modifier = Modifier.height(36.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = null,
                            tint = tint.muted,
                            modifier = Modifier.size(18.dp),
                        )
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "What do you want to play? (or @youtube)",
                                    color = tint.muted,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = onSearchChange,
                                singleLine = true,
                                textStyle = TextStyle(color = tint.text, fontSize = 13.sp),
                                cursorBrush = SolidColor(tint.accent),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(searchFocusRequester)
                                    .trackTextInputFocus()
                                    .onPreviewKeyEvent { ev ->
                                        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                        when (ev.key) {
                                            Key.DirectionDown -> {
                                                onSearchStep(1); true
                                            }
                                            Key.DirectionUp -> {
                                                onSearchStep(-1); true
                                            }
                                            Key.Enter -> {
                                                onSearchActivate(); true
                                            }
                                            Key.Escape -> {
                                                focusManager.clearFocus(); true
                                            }
                                            else -> false
                                        }
                                    },
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Clear search",
                                tint = tint.muted,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .clickable { onSearchChange("") },
                            )
                        }
                    }
                }

                // 2: Right controls pinned flush to the window's right edge
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        color = tint.cardBg,
                        border = BorderStroke(1.dp, tint.hoverBg),
                        shape = CircleShape,
                        modifier = Modifier
                            .height(30.dp)
                            .clip(CircleShape)
                            .clickable(enabled = !scanning, onClick = onRescan),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            if (scanning) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    strokeWidth = 2.dp,
                                    color = tint.text,
                                )
                            } else {
                                MoonPhaseIcon(
                                    fraction = moonPhase.fraction,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                            Text(
                                text = if (scanning) "Scanning..." else moonPhase.name,
                                color = tint.text,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    if (syncStatus.running || syncStatus.pairedDevices.isNotEmpty() || syncStatus.lastError != null) {
                        val dotColor = when {
                            syncStatus.lastError != null -> Color(0xFFEB5757)
                            syncStatus.pairingSession != null -> Color(0xFFF2C94C)
                            syncStatus.running -> Color(0xFF1DB954)
                            else -> tint.muted
                        }
                        val label = when {
                            syncStatus.lastError != null -> "Sync Error"
                            syncStatus.pairingSession != null -> "Connecting..."
                            syncStatus.activeConnections > 0 -> "Syncing..."
                            syncStatus.running -> if (syncStatus.pairedDevices.isEmpty()) "Phone Sync" else "Sync Ready (${syncStatus.pairedDevices.size})"
                            else -> "Sync Off"
                        }
                        Surface(
                            color = tint.cardBg,
                            border = BorderStroke(1.dp, tint.hoverBg),
                            shape = CircleShape,
                            modifier = Modifier
                                .height(30.dp)
                                .clip(CircleShape)
                                .clickable(onClick = onOpenLanSync),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(dotColor),
                                )
                                Text(
                                    text = label,
                                    color = tint.text,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }

                    IconButton(onClick = onOpenSettings, modifier = Modifier.size(32.dp)) {
                        Icon(
                            Icons.Default.Settings,
                            contentDescription = "Settings",
                            tint = tint.muted,
                            modifier = Modifier.size(18.dp),
                        )
                    }

                    Spacer(Modifier.width(4.dp))

                    CaptionButton(
                        icon = Icons.Default.Remove,
                        contentDescription = "Minimize",
                        hoverColor = tint.hoverBg,
                        iconTint = tint.text,
                        onClick = { windowState.isMinimized = true },
                    )
                    CaptionButton(
                        icon = if (windowState.placement == WindowPlacement.Maximized) {
                            Icons.Default.FilterNone
                        } else {
                            Icons.Default.CropSquare
                        },
                        contentDescription = "Maximize or Restore",
                        hoverColor = tint.hoverBg,
                        iconTint = tint.text,
                        onClick = ::toggleMaximize,
                    )
                    CaptionButton(
                        icon = Icons.Default.Close,
                        contentDescription = "Close",
                        hoverColor = Color(0xFFE81123),
                        iconTint = tint.text,
                        hoverIconTint = Color.White,
                        onClick = onClose,
                    )
                }
            },
        ) { measurables, constraints ->
            val h = constraints.maxHeight
            val w = constraints.maxWidth
            val loose = constraints.copy(minWidth = 0, minHeight = 0)
            val leftPlaceable = measurables[0].measure(loose)
            val rightPlaceable = measurables[2].measure(loose)
            val gap = 12.dp.roundToPx()
            val maxCenterAvail = (w - leftPlaceable.width - rightPlaceable.width - gap * 2).coerceAtLeast(80)
            val desiredSearchW = minOf(440.dp.roundToPx(), maxCenterAvail)
            val searchPlaceable = measurables[1].measure(
                Constraints.fixedWidth(desiredSearchW).copy(minHeight = 0, maxHeight = h),
            )
            layout(w, h) {
                leftPlaceable.placeRelative(0, (h - leftPlaceable.height) / 2)
                rightPlaceable.placeRelative(w - rightPlaceable.width, (h - rightPlaceable.height) / 2)
                val idealX = (w - searchPlaceable.width) / 2
                val minX = leftPlaceable.width + gap
                val maxX = (w - rightPlaceable.width - gap - searchPlaceable.width).coerceAtLeast(minX)
                searchPlaceable.placeRelative(idealX.coerceIn(minX, maxX), (h - searchPlaceable.height) / 2)
            }
        }
    }
}

@Composable
private fun CaptionButton(
    icon: ImageVector,
    contentDescription: String,
    hoverColor: Color,
    iconTint: Color,
    hoverIconTint: Color = iconTint,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bgColor by animateColorAsState(if (hovered) hoverColor else Color.Transparent, tween(140))
    val fgColor by animateColorAsState(if (hovered) hoverIconTint else iconTint, tween(140))
    Box(
        modifier = Modifier
            .width(42.dp)
            .height(36.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(bgColor)
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = fgColor,
            modifier = Modifier.size(16.dp),
        )
    }
}

/**
 * Astronomical moon phase disc matching Moonlight Android (MoonPhase.litPath),
 * rendered in neutral night-sky silver tones independent of track background tint.
 */
@Composable
fun MoonPhaseIcon(
    fraction: Double,
    modifier: Modifier = Modifier,
) {
    val litNormalizedPath = remember(fraction) {
        val svg = MoonPhase.litPath(fraction, 50.0, 50.0, 48.0)
        if (svg.isBlank()) null
        else try {
            PathParser().parsePathString(svg).toPath()
        } catch (_: Throwable) {
            null
        }
    }
    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = (minOf(size.width, size.height) / 2f - 0.75.dp.toPx()).coerceAtLeast(1f)
        drawCircle(
            color = Color(0xFF1C202C),
            radius = r,
            center = Offset(cx, cy),
        )
        if (litNormalizedPath != null) {
            val scale = r / 48f
            val tx = cx - 50f * scale
            val ty = cy - 50f * scale
            drawContext.canvas.save()
            drawContext.canvas.translate(tx, ty)
            drawContext.canvas.scale(scale, scale)
            drawPath(path = litNormalizedPath, color = Color(0xFFF3F6FC))
            drawContext.canvas.restore()
        }
        drawCircle(
            color = Color(0x55DCE6F7),
            radius = r,
            center = Offset(cx, cy),
            style = Stroke(width = 0.9.dp.toPx()),
        )
    }
}
