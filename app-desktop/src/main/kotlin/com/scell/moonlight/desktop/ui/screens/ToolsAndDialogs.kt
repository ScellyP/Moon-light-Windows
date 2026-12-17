package com.scell.moonlight.desktop.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scell.moonlight.audio.Mp3Trim
import com.scell.moonlight.desktop.state.CoverImageCache
import com.scell.moonlight.desktop.theme.LocalDesktopTint
import com.scell.moonlight.desktop.ui.components.trackTextInputFocus
import com.scell.moonlight.desktop.ui.components.formatTime
import com.scell.moonlight.library.DuplicateFinder
import com.scell.moonlight.model.Playlist
import com.scell.moonlight.model.PlaylistSource
import com.scell.moonlight.model.Track
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun EditTrackDialog(
    track: Track,
    onSave: (String, String, String) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    val tint = LocalDesktopTint.current
    var title by remember(track.id) { mutableStateOf(track.title) }
    var artist by remember(track.id) { mutableStateOf(track.artist) }
    var album by remember(track.id) { mutableStateOf(track.album) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tint.cardBg,
        titleContentColor = tint.text,
        textContentColor = tint.muted,
        title = { Text("Edit Song Info", fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.width(360.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Overlay stored in song-edits.json (audio file is untouched).", fontSize = 12.sp)
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.trackTextInputFocus())
                OutlinedTextField(value = artist, onValueChange = { artist = it }, label = { Text("Artist (; for multiple)") }, singleLine = true, modifier = Modifier.trackTextInputFocus())
                OutlinedTextField(value = album, onValueChange = { album = it }, label = { Text("Album") }, singleLine = true, modifier = Modifier.trackTextInputFocus())
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(title, artist, album) }) {
                Text("Save", color = tint.accent)
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onReset) { Text("Reset to file", color = tint.muted) }
                TextButton(onClick = onDismiss) { Text("Cancel", color = tint.muted) }
            }
        },
    )
}

@Composable
fun TrimMp3Dialog(
    track: Track,
    onTrim: (String, String, (String?) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    val tint = LocalDesktopTint.current
    val durMs = (track.durationSec * 1000.0).roundToInt().toLong()
    var startText by remember(track.id) { mutableStateOf("0:00") }
    var endText by remember(track.id) { mutableStateOf(Mp3Trim.formatTime(durMs)) }
    var errorText by remember(track.id) { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tint.cardBg,
        titleContentColor = tint.text,
        textContentColor = tint.muted,
        title = { Text("Trim MP3 (Lossless)", fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.width(340.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${track.title} · Total ${Mp3Trim.formatTime(durMs)}", fontSize = 12.sp)
                OutlinedTextField(value = startText, onValueChange = { startText = it; errorText = null }, label = { Text("Start (m:ss)") }, singleLine = true, modifier = Modifier.trackTextInputFocus())
                OutlinedTextField(value = endText, onValueChange = { endText = it; errorText = null }, label = { Text("End (m:ss)") }, singleLine = true, modifier = Modifier.trackTextInputFocus())
                if (errorText != null) {
                    Text(errorText!!, color = Color(0xFFEB5757), fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onTrim(startText, endText) { err ->
                    if (err == null) onDismiss() else errorText = err
                }
            }) {
                Text("Trim", color = tint.accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = tint.muted) }
        },
    )
}

@Composable
fun PlaylistPickerDialog(
    playlists: List<Playlist>,
    onPick: (String) -> Unit,
    onCreateAndAdd: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val tint = LocalDesktopTint.current
    var newName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tint.cardBg,
        titleContentColor = tint.text,
        textContentColor = tint.muted,
        title = { Text("Add to Playlist", fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.width(340.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it.take(60) },
                        label = { Text("New playlist name") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).trackTextInputFocus(),
                    )
                    TextButton(enabled = newName.isNotBlank(), onClick = { onCreateAndAdd(newName) }) {
                        Text("Create", color = tint.accent)
                    }
                }
                LazyColumn(modifier = Modifier.heightIn(max = 240.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(playlists.filter { it.source != PlaylistSource.CURATED }, key = { it.id }) { pl ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { onPick(pl.name) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(pl.name, color = tint.text, fontSize = 13.sp)
                            Text("${pl.songs.size}", color = tint.muted, fontSize = 12.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close", color = tint.muted) }
        },
    )
}

@Composable
fun EditPlaylistDialog(
    initialName: String,
    initialDescription: String,
    onSave: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val tint = LocalDesktopTint.current
    var name by remember { mutableStateOf(initialName) }
    var desc by remember { mutableStateOf(initialDescription) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tint.cardBg,
        titleContentColor = tint.text,
        textContentColor = tint.muted,
        title = { Text("Edit Playlist", fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.width(340.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it.take(60) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.trackTextInputFocus())
                OutlinedTextField(value = desc, onValueChange = { desc = it.take(500) }, label = { Text("Description") }, modifier = Modifier.trackTextInputFocus())
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = { onSave(name, desc) }) {
                Text("Save", color = tint.accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = tint.muted) }
        },
    )
}

@Composable
fun CoverCropDialog(
    imageBytes: ByteArray,
    onCrop: (Float, Float, Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val tint = LocalDesktopTint.current
    val bmp = remember(imageBytes) { CoverImageCache.decodeBitmap(imageBytes) }
    var x by remember { mutableFloatStateOf(0f) }
    var y by remember { mutableFloatStateOf(0f) }
    var sizeFrac by remember { mutableFloatStateOf(1f) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tint.cardBg,
        titleContentColor = tint.text,
        textContentColor = tint.muted,
        title = { Text("Crop Playlist Cover", fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.width(340.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (bmp != null) {
                    val ratio = bmp.width.toFloat() / bmp.height.coerceAtLeast(1)
                    Box(modifier = Modifier.fillMaxWidth().aspectRatio(ratio.coerceIn(0.6f, 2f))) {
                        Image(bitmap = bmp, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                        Canvas(Modifier.fillMaxSize()) {
                            val side = min(size.width, size.height) * sizeFrac
                            val left = (x * (size.width - side)).coerceIn(0f, size.width - side)
                            val top = (y * (size.height - side)).coerceIn(0f, size.height - side)
                            drawRect(Color.White, topLeft = Offset(left, top), size = Size(side, side), style = Stroke(2.dp.toPx()))
                        }
                    }
                }
                Text("Horizontal", fontSize = 11.sp)
                Slider(value = x, onValueChange = { x = it })
                Text("Vertical", fontSize = 11.sp)
                Slider(value = y, onValueChange = { y = it })
                Text("Zoom / Size", fontSize = 11.sp)
                Slider(value = sizeFrac, valueRange = 0.25f..1f, onValueChange = { sizeFrac = it })
            }
        },
        confirmButton = {
            TextButton(onClick = { onCrop(x, y, sizeFrac) }) {
                Text("Apply", color = tint.accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = tint.muted) }
        },
    )
}

@Composable
fun DuplicateReviewScreen(
    duplicates: List<DuplicateFinder.DuplicatePair>,
    busy: Boolean,
    status: String,
    onScan: () -> Unit,
    onMerge: () -> Unit,
    onKeepBoth: () -> Unit,
) {
    val tint = LocalDesktopTint.current
    val pair = duplicates.firstOrNull()

    Column(
        modifier = Modifier.fillMaxSize().padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text("Duplicate Review", color = tint.text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text(status.ifBlank { "Find duplicate songs by metadata or YouTube source link." }, color = tint.muted, fontSize = 13.sp)
            }
            Button(
                onClick = onScan,
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(containerColor = tint.accent, contentColor = tint.accentInk),
            ) {
                Text(if (busy) "Scanning..." else "Scan Library", fontWeight = FontWeight.Bold)
            }
        }

        if (busy) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = tint.accent)
            }
        } else if (pair == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No pending duplicates to review.", color = tint.muted, fontSize = 14.sp)
            }
        } else {
            Text("${duplicates.size} pair(s) remaining", color = tint.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                DuplicateCard("Keep (Recommended)", pair.keep, Modifier.weight(1f))
                DuplicateCard("Move to Duplicates/", pair.drop, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = onMerge,
                    colors = ButtonDefaults.buttonColors(containerColor = tint.accent, contentColor = tint.accentInk),
                ) {
                    Text("Keep Left & Move Copy", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(onClick = onKeepBoth) {
                    Text("Keep Both (Ignore)", color = tint.text)
                }
            }
        }
    }
}

@Composable
private fun DuplicateCard(label: String, track: Track, modifier: Modifier = Modifier) {
    val tint = LocalDesktopTint.current
    Surface(color = tint.cardBg, shape = RoundedCornerShape(10.dp), modifier = modifier) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, color = tint.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(track.title, color = tint.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(track.artist.ifBlank { "Unknown artist" }, color = tint.muted, fontSize = 13.sp)
            Text("Duration: ${formatTime((track.durationSec * 1000.0).roundToInt().toLong())}", color = tint.muted, fontSize = 12.sp)
            Text("Playlists: ${track.playlists.joinToString().ifBlank { "None" }}", color = tint.muted, fontSize = 12.sp)
            Text("Ref: ${track.ref}", color = tint.muted, fontSize = 11.sp)
        }
    }
}
