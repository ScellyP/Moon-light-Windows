package com.scell.moonlight.desktop.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scell.moonlight.desktop.theme.LocalDesktopTint

data class ShortcutEntry(val keys: String, val description: String)
data class ShortcutGroup(val heading: String, val items: List<ShortcutEntry>)

object KeyboardShortcutsCatalog {
    val groups: List<ShortcutGroup> = listOf(
        ShortcutGroup(
            heading = "Playback",
            items = listOf(
                ShortcutEntry("Space / K", "Play or pause"),
                ShortcutEntry("Left / Right", "Seek backward / forward 5 seconds"),
                ShortcutEntry("J", "Seek backward 10 seconds"),
                ShortcutEntry("Ctrl + Left / P", "Previous track"),
                ShortcutEntry("Ctrl + Right / N", "Next track"),
                ShortcutEntry("Ctrl + Up / Down", "Volume up / down 5%"),
                ShortcutEntry("M", "Mute or unmute"),
                ShortcutEntry("S", "Toggle shuffle"),
                ShortcutEntry("R", "Cycle repeat mode"),
                ShortcutEntry("L", "Like or unlike current song"),
            ),
        ),
        ShortcutGroup(
            heading = "Navigation & Views",
            items = listOf(
                ShortcutEntry("Ctrl + F / Ctrl + K", "Focus search"),
                ShortcutEntry("Alt + Left / Right", "Go back / forward"),
                ShortcutEntry("Q", "Toggle Queue panel"),
                ShortcutEntry("F11", "Toggle fullscreen Now Playing"),
                ShortcutEntry("Ctrl + ,", "Open Settings"),
                ShortcutEntry("Shift + / (?) / F1", "Show keyboard shortcuts"),
                ShortcutEntry("Esc", "Close overlay / fullscreen / go back"),
            ),
        ),
        ShortcutGroup(
            heading = "Search Results",
            items = listOf(
                ShortcutEntry("Up / Down", "Highlight previous / next result"),
                ShortcutEntry("Enter", "Play or open highlighted result"),
            ),
        ),
    )
}

@Composable
fun KeyboardShortcutsList(modifier: Modifier = Modifier) {
    val tint = LocalDesktopTint.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        KeyboardShortcutsCatalog.groups.forEachIndexed { idx, group ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = group.heading,
                    color = tint.accent,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
                group.items.forEach { entry ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = entry.description,
                            color = tint.text,
                            fontSize = 13.sp,
                            modifier = Modifier.weight(1f).padding(end = 16.dp),
                        )
                        Surface(
                            color = tint.cardBg,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, tint.hoverBg),
                        ) {
                            Text(
                                text = entry.keys,
                                color = tint.text,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }
            if (idx < KeyboardShortcutsCatalog.groups.lastIndex) {
                HorizontalDivider(color = tint.hoverBg.copy(alpha = 0.6f))
            }
        }
    }
}

@Composable
fun KeyboardShortcutsOverlay(onDismiss: () -> Unit) {
    val tint = LocalDesktopTint.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.72f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = tint.panelBg,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, tint.hoverBg),
            modifier = Modifier
                .widthIn(min = 420.dp, max = 560.dp)
                .fillMaxWidth(0.54f)
                .padding(16.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Keyboard shortcuts",
                        color = tint.text,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = tint.text)
                    }
                }
                KeyboardShortcutsList()
            }
        }
    }
}
