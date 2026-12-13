package com.scell.moonlight.desktop.ui.components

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
import androidx.compose.material.icons.filled.Brightness2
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowScope
import androidx.compose.ui.window.WindowState
import com.scell.moonlight.desktop.theme.LocalDesktopTint
import com.scell.moonlight.model.MoonlightInfo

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
    moonPhaseName: String,
    scanning: Boolean,
    searchFocusRequester: FocusRequester,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onSearchChange: (String) -> Unit,
    onRescan: () -> Unit,
    onOpenSettings: () -> Unit,
    onClose: () -> Unit,
) {
    val tint = LocalDesktopTint.current

    fun toggleMaximize() {
        windowState.placement = if (windowState.placement == WindowPlacement.Maximized) {
            WindowPlacement.Floating
        } else {
            WindowPlacement.Maximized
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .background(tint.frameBg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WindowDraggableArea(
            modifier = Modifier
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                    onDoubleClick = ::toggleMaximize,
                )
                .padding(start = 10.dp, end = 6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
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

        WindowDraggableArea(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                    onDoubleClick = ::toggleMaximize,
                ),
        ) {
            Box(Modifier.fillMaxSize())
        }

        // Centered Spotify-style Search Pill (kept outside WindowDraggableArea so typing & selection work cleanly)
        Surface(
            color = tint.cardBg,
            shape = CircleShape,
            modifier = Modifier
                .widthIn(min = 240.dp, max = 460.dp)
                .weight(2f, fill = false)
                .height(36.dp),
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
                        modifier = Modifier.fillMaxWidth().focusRequester(searchFocusRequester),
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

        WindowDraggableArea(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                    onDoubleClick = ::toggleMaximize,
                ),
        ) {
            Box(Modifier.fillMaxSize())
        }

        // Right controls: Moon Phase rescan chip + Settings + Windows caption buttons
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Surface(
                color = tint.cardBg,
                shape = CircleShape,
                modifier = Modifier
                    .height(30.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !scanning, onClick = onRescan),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (scanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 2.dp,
                            color = tint.accent,
                        )
                    } else {
                        Icon(
                            Icons.Default.Brightness2,
                            contentDescription = "Scan library",
                            tint = tint.accent,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    Text(
                        text = if (scanning) "Scanning..." else moonPhaseName,
                        color = tint.muted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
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
    Box(
        modifier = Modifier
            .width(42.dp)
            .height(36.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(if (hovered) hoverColor else Color.Transparent)
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (hovered) hoverIconTint else iconTint,
            modifier = Modifier.size(16.dp),
        )
    }
}
