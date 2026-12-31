package com.scell.moonlight.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scell.moonlight.desktop.theme.LocalDesktopTint
import com.scell.moonlight.sync.GmtSyncSchedule
import com.scell.moonlight.sync.SyncServerStatus
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Spotify-Connect-inspired PC-to-Mobile Sync UI:
 * clean dark surface, close X button, active "Current device" header with green accent icon,
 * square icon action rows, inline QR + PIN pairing card, and connected phone list.
 */
@Composable
fun PhoneSyncPanel(
    lanSyncEnabled: Boolean,
    syncStatus: SyncServerStatus,
    onSetLanSyncEnabled: (Boolean) -> Unit,
    onStartPairing: () -> Unit,
    onCancelPairing: () -> Unit,
    onUnpairDevice: (String) -> Unit,
    onUpdateDeviceName: (String) -> Unit,
    onClose: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val tint = LocalDesktopTint.current
    val clipboard = LocalClipboardManager.current
    var showRename by remember { mutableStateOf(false) }
    var deviceNameInput by remember(syncStatus.deviceName) { mutableStateOf(syncStatus.deviceName) }
    var showTrouble by remember { mutableStateOf(false) }

    val pairing = syncStatus.pairingSession
    val accentGreen = if (syncStatus.lastError != null) {
        Color(0xFFEB5757)
    } else if (syncStatus.running) {
        tint.accent
    } else {
        tint.muted
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // Header row mimicking Spotify Connect ("Current device / This computer" + X button)
        Box(modifier = Modifier.fillMaxWidth()) {
            if (onClose != null) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.align(Alignment.TopEnd).size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close Phone Sync",
                        tint = tint.text,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = if (onClose != null) 12.dp else 0.dp, end = if (onClose != null) 42.dp else 0.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(
                    modifier = Modifier.size(44.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Computer,
                        contentDescription = null,
                        tint = accentGreen,
                        modifier = Modifier.size(30.dp),
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Current device",
                        color = tint.text,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    val subtitle = when {
                        syncStatus.lastError != null -> "Error · ${syncStatus.lastError}"
                        syncStatus.activeConnections > 0 -> "This computer · Syncing now"
                        syncStatus.running -> "This computer · ${syncStatus.deviceName.ifBlank { "Moonlight PC" }}"
                        else -> "This computer · Sync paused"
                    }
                    Text(
                        text = subtitle,
                        color = accentGreen,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Text(
            text = "Keep your playlists and songs synced with your Android phone over Wi-Fi or mobile hotspot. Checks run every 15 min on GMT boundaries (:00, :15, :30, :45).",
            color = tint.muted,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )

        // Primary action row: [+] Connect a phone
        SyncActionRow(
            icon = Icons.Default.Add,
            title = if (pairing == null) "Connect a phone" else "Waiting for your phone...",
            subtitle = if (pairing == null) {
                "Pair an Android device using a QR code or 6-digit PIN"
            } else {
                "Scan the code below or tap to cancel pairing"
            },
            accentIcon = pairing != null,
            onClick = {
                if (pairing == null) onStartPairing() else onCancelPairing()
            },
        )

        // Inline pairing QR + PIN card
        AnimatedVisibility(
            visible = pairing != null,
            enter = fadeIn(tween(180)) + expandVertically(tween(220)),
            exit = fadeOut(tween(150)) + shrinkVertically(tween(180)),
        ) {
            if (pairing != null) {
                var nowMs by remember(pairing.expiresAtMs) { mutableStateOf(System.currentTimeMillis()) }
                LaunchedEffect(pairing.expiresAtMs) {
                    while (true) {
                        delay(1000L)
                        nowMs = System.currentTimeMillis()
                    }
                }
                val secsLeft = ((pairing.expiresAtMs - nowMs) / 1000L).coerceAtLeast(0L)
                val expired = secsLeft == 0L
                var copied by remember(pairing.qrPayloadJson) { mutableStateOf(false) }
                LaunchedEffect(copied) {
                    if (copied) {
                        delay(2000L)
                        copied = false
                    }
                }
                val qrPath = remember(pairing.qrPayloadJson) {
                    val n = pairing.qrSize.coerceAtLeast(1)
                    Path().apply {
                        for (y in 0 until n) {
                            var x = 0
                            while (x < n) {
                                if (pairing.qrBits[y * n + x]) {
                                    val start = x
                                    while (x < n && pairing.qrBits[y * n + x]) x++
                                    addRect(Rect(start.toFloat(), y.toFloat(), x.toFloat(), y + 1f))
                                } else {
                                    x++
                                }
                            }
                        }
                    }
                }
                Surface(
                    color = tint.cardBg,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, tint.hoverBg),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        Surface(
                            color = Color.White,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.size(136.dp),
                        ) {
                            Canvas(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                                val n = pairing.qrSize.coerceAtLeast(1)
                                scale(scaleX = size.width / n, scaleY = size.height / n, pivot = Offset.Zero) {
                                    drawPath(qrPath, Color.Black)
                                }
                            }
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "Scan in Moonlight on your phone",
                                color = tint.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = pairing.pin,
                                color = tint.accent,
                                fontSize = 28.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                letterSpacing = 4.sp,
                            )
                            Text(
                                text = if (expired) "Code expired · Generate a new one" else "Expires in ${secsLeft}s · Same Wi-Fi required",
                                color = if (expired) Color(0xFFEB5757) else tint.muted,
                                fontSize = 12.sp,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (expired) {
                                    OutlinedButton(
                                        onClick = onStartPairing,
                                        shape = CircleShape,
                                        border = BorderStroke(1.dp, tint.accent.copy(alpha = 0.7f)),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                                        modifier = Modifier.height(32.dp),
                                    ) {
                                        Text("New code", color = tint.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                } else {
                                    OutlinedButton(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(pairing.qrPayloadJson))
                                            copied = true
                                        },
                                        shape = CircleShape,
                                        border = BorderStroke(1.dp, tint.muted.copy(alpha = 0.45f)),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                                        modifier = Modifier.height(32.dp),
                                    ) {
                                        Text(
                                            text = if (copied) "Copied!" else "Copy code",
                                            color = if (copied) tint.accent else tint.text,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                                TextButton(
                                    onClick = onCancelPairing,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.height(32.dp),
                                ) {
                                    Text("Cancel", color = tint.muted, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Connected devices list
        if (syncStatus.pairedDevices.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Paired phones",
                    color = tint.muted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                val fmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.US) }
                syncStatus.pairedDevices.forEach { dev ->
                    val syncText = if (dev.lastSyncAtMs > 0L) {
                        "Last synced ${fmt.format(Date(dev.lastSyncAtMs))}"
                    } else {
                        "Paired · Waiting for first sync"
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(modifier = Modifier.size(44.dp)) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(tint.cardBg),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PhoneAndroid,
                                    contentDescription = null,
                                    tint = if (syncStatus.running) tint.accent else tint.muted,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            if (syncStatus.running) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(3.dp)
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(tint.accent),
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = dev.deviceName,
                                color = tint.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = syncText,
                                color = tint.muted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(onClick = { onUnpairDevice(dev.deviceId) }) {
                            Text("Disconnect", color = Color(0xFFEB5757), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = tint.hoverBg.copy(alpha = 0.6f))

        // Wi-Fi sync toggle row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(tint.cardBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Wifi,
                    contentDescription = null,
                    tint = if (lanSyncEnabled) tint.accent else tint.muted,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text("Allow phone sync over Wi-Fi", color = tint.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text(
                    text = if (syncStatus.running) "Discoverable on your local network" else "Turn on to accept phone syncs",
                    color = tint.muted,
                    fontSize = 12.sp,
                )
            }
            Switch(
                checked = lanSyncEnabled,
                onCheckedChange = onSetLanSyncEnabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = tint.accent,
                    checkedBorderColor = tint.accent,
                    uncheckedThumbColor = Color.White,
                    uncheckedTrackColor = tint.hoverBg,
                    uncheckedBorderColor = tint.muted.copy(alpha = 0.45f),
                ),
            )
        }

        // Rename PC row
        SyncActionRow(
            icon = Icons.Default.Edit,
            title = "Rename this PC",
            subtitle = syncStatus.deviceName.ifBlank { "Moonlight PC" },
            onClick = { showRename = !showRename },
        )
        AnimatedVisibility(visible = showRename) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 58.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = deviceNameInput,
                    onValueChange = { deviceNameInput = it.take(60) },
                    placeholder = { Text("Moonlight PC", fontSize = 12.sp) },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 13.sp),
                    modifier = Modifier.weight(1f).trackTextInputFocus(),
                )
                OutlinedButton(
                    enabled = deviceNameInput.trim().isNotEmpty() && deviceNameInput.trim() != syncStatus.deviceName,
                    onClick = {
                        onUpdateDeviceName(deviceNameInput.trim())
                        showRename = false
                    },
                    shape = CircleShape,
                    border = BorderStroke(1.dp, tint.accent.copy(alpha = 0.7f)),
                ) {
                    Text("Save", color = tint.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // Status / Troubleshooting
        val statusLine = syncStatus.lastError?.let { "Error: $it" } ?: syncStatus.lastSyncMessage
        if (statusLine.isNotBlank()) {
            Text(
                text = statusLine,
                color = if (syncStatus.lastError != null) Color(0xFFEB5757) else tint.muted,
                fontSize = 12.sp,
            )
        }
        if (syncStatus.running && syncStatus.nextScheduledCheckAtMs > 0L) {
            Text(
                text = "Next GMT check: ${GmtSyncSchedule.formatGmtTime(syncStatus.nextScheduledCheckAtMs)}",
                color = tint.muted,
                fontSize = 12.sp,
            )
        }

        if (syncStatus.running) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = if (showTrouble) "Hide network details" else "Having trouble connecting?",
                    color = tint.muted,
                    fontSize = 12.sp,
                    modifier = Modifier.clickable { showTrouble = !showTrouble },
                )
                if (showTrouble) {
                    val hosts = syncStatus.hostAddresses.joinToString(", ").ifBlank { "Unavailable" }
                    Text(
                        text = "Wi-Fi address: $hosts · Port ${syncStatus.port}",
                        color = tint.muted,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }
    }
}

@Composable
private fun SyncActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accentIcon: Boolean = false,
    onClick: () -> Unit,
) {
    val tint = LocalDesktopTint.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (hovered) tint.hoverBg.copy(alpha = 0.45f) else Color.Transparent)
            .hoverable(interaction)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(if (accentIcon) tint.accent.copy(alpha = 0.16f) else tint.cardBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (accentIcon) tint.accent else tint.text,
                modifier = Modifier.size(22.dp),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = tint.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                color = tint.muted,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Full overlay modal wrapping [PhoneSyncPanel] in a Spotify-Connect-style dark sheet.
 */
@Composable
fun PhoneSyncOverlay(
    lanSyncEnabled: Boolean,
    syncStatus: SyncServerStatus,
    onSetLanSyncEnabled: (Boolean) -> Unit,
    onStartPairing: () -> Unit,
    onCancelPairing: () -> Unit,
    onUnpairDevice: (String) -> Unit,
    onUpdateDeviceName: (String) -> Unit,
    onDismiss: () -> Unit,
) {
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
                .widthIn(min = 380.dp, max = 480.dp)
                .fillMaxWidth(0.46f)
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
            ) {
                PhoneSyncPanel(
                    lanSyncEnabled = lanSyncEnabled,
                    syncStatus = syncStatus,
                    onSetLanSyncEnabled = onSetLanSyncEnabled,
                    onStartPairing = onStartPairing,
                    onCancelPairing = onCancelPairing,
                    onUnpairDevice = onUnpairDevice,
                    onUpdateDeviceName = onUpdateDeviceName,
                    onClose = onDismiss,
                )
            }
        }
    }
}
