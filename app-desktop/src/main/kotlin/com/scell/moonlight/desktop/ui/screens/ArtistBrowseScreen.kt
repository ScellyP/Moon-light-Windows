package com.scell.moonlight.desktop.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scell.moonlight.desktop.state.rememberRemoteCover
import com.scell.moonlight.desktop.theme.LocalDesktopTint
import com.scell.moonlight.desktop.ui.components.trackTextInputFocus
import com.scell.moonlight.network.YtMusicBrowse
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Online YouTube Music artist catalog browser with paginated sections,
 * multi-select queue/download, and optional target playlist naming.
 */
@Composable
fun ArtistBrowseScreen(
    artistId: String,
    artistName: String,
    loadSections: suspend (String) -> List<YtMusicBrowse.Section>,
    loadSectionTracks: suspend (String, String?, String?) -> YtMusicBrowse.TracksPage,
    onPlayTracks: (List<YtMusicBrowse.YtmTrack>, String) -> Unit,
    onDownloadTracks: (List<YtMusicBrowse.YtmTrack>, String?) -> Unit,
) {
    val tint = LocalDesktopTint.current
    val scope = rememberCoroutineScope()

    var loadingSections by remember(artistId) { mutableStateOf(true) }
    var sections by remember(artistId) { mutableStateOf<List<YtMusicBrowse.Section>>(emptyList()) }
    var selectedSection by remember(artistId) { mutableStateOf<YtMusicBrowse.Section?>(null) }

    var loadingTracks by remember(artistId) { mutableStateOf(false) }
    var loadingMore by remember(artistId) { mutableStateOf(false) }
    var tracks by remember(artistId) { mutableStateOf<List<YtMusicBrowse.YtmTrack>>(emptyList()) }
    var albums by remember(artistId) { mutableStateOf<List<YtMusicBrowse.AlbumItem>>(emptyList()) }
    var continuation by remember(artistId) { mutableStateOf<String?>(null) }
    var selectedVideoIds by remember(artistId) { mutableStateOf<Set<String>>(emptySet()) }
    var multiSelect by remember(artistId) { mutableStateOf(false) }
    var playlistTargetName by remember(artistId) { mutableStateOf("") }
    var sectionJob by remember(artistId) { mutableStateOf<Job?>(null) }

    fun openSection(sec: YtMusicBrowse.Section) {
        sectionJob?.cancel()
        selectedSection = sec
        loadingTracks = true
        tracks = emptyList()
        albums = emptyList()
        continuation = null
        selectedVideoIds = emptySet()
        sectionJob = scope.launch {
            val page = loadSectionTracks(sec.id, null, sec.params)
            tracks = page.tracks
            albums = page.albums
            continuation = page.continuation
            loadingTracks = false
        }
    }

    LaunchedEffect(artistId) {
        loadingSections = true
        val list = loadSections(artistId)
        sections = list
        loadingSections = false
        val initial = list.firstOrNull { it.type == "songs" } ?: list.firstOrNull()
        if (initial != null) {
            openSection(initial)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("YOUTUBE MUSIC ARTIST", color = tint.muted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = artistName,
                    color = tint.text,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (tracks.isNotEmpty()) {
                    Button(
                        onClick = { onPlayTracks(tracks, tracks.first().videoId) },
                        colors = ButtonDefaults.buttonColors(containerColor = tint.accent, contentColor = tint.accentInk),
                    ) {
                        Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Stream All", fontWeight = FontWeight.Bold)
                    }
                    FilterChip(
                        selected = multiSelect,
                        onClick = {
                            multiSelect = !multiSelect
                            if (!multiSelect) selectedVideoIds = emptySet()
                        },
                        label = { Text(if (multiSelect) "Done (${selectedVideoIds.size})" else "Select") },
                    )
                }
            }
        }

        if (loadingSections) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = tint.accent)
            }
            return
        }

        if (sections.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(sections, key = { idx, it -> "sec-$idx-${it.id}-${it.title}" }) { _, sec ->
                    FilterChip(
                        selected = selectedSection?.id == sec.id && selectedSection?.title == sec.title,
                        onClick = { openSection(sec) },
                        label = { Text(sec.title) },
                    )
                }
            }
        }

        if (multiSelect && tracks.isNotEmpty()) {
            Surface(color = tint.cardBg, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TextButton(onClick = { selectedVideoIds = tracks.map { it.videoId }.toSet() }) {
                        Text("Select all (${tracks.size})", color = tint.accent)
                    }
                    OutlinedTextField(
                        value = playlistTargetName,
                        onValueChange = { playlistTargetName = it },
                        label = { Text("Add downloaded to playlist (optional)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).trackTextInputFocus(),
                    )
                    val chosen = tracks.filter { it.videoId in selectedVideoIds }
                    Button(
                        enabled = chosen.isNotEmpty(),
                        onClick = {
                            onDownloadTracks(chosen, playlistTargetName.trim().ifBlank { null })
                            multiSelect = false
                            selectedVideoIds = emptySet()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = tint.accent, contentColor = tint.accentInk),
                    ) {
                        Icon(Icons.Default.Download, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Download (${chosen.size})")
                    }
                }
            }
        }

        if (loadingTracks) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = tint.accent)
            }
            return
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            if (albums.isNotEmpty()) {
                item("albums-row") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Releases & Albums", color = tint.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            itemsIndexed(albums, key = { idx, al -> "al-$idx-${al.id}" }) { _, al ->
                                val bmp = rememberRemoteCover(al.coverUrl)
                                Surface(
                                    color = tint.cardBg,
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier
                                        .width(156.dp)
                                        .clickable {
                                            openSection(
                                                YtMusicBrowse.Section(
                                                    title = al.title,
                                                    id = al.id,
                                                    type = "album",
                                                    params = al.params,
                                                ),
                                            )
                                        },
                                ) {
                                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Box(
                                            modifier = Modifier.size(136.dp).clip(RoundedCornerShape(6.dp)).background(tint.hoverBg),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            if (bmp != null) {
                                                Image(bmp, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                            } else {
                                                Icon(Icons.Default.MusicNote, null, tint = tint.muted, modifier = Modifier.size(40.dp))
                                            }
                                        }
                                        Text(al.title, color = tint.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        al.subtitle?.takeIf { it.isNotBlank() }?.let { sub ->
                                            Text(sub, color = tint.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }

            if (tracks.isEmpty() && albums.isEmpty()) {
                item("empty") {
                    Text("No songs available in this section.", color = tint.muted, fontSize = 13.sp)
                }
            }

            itemsIndexed(tracks, key = { idx, t -> "${t.videoId}-$idx" }) { idx, track ->
                val checked = track.videoId in selectedVideoIds
                val cover = rememberRemoteCover(track.coverUrl)
                Surface(
                    color = tint.cardBg.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (multiSelect) {
                                selectedVideoIds = if (checked) selectedVideoIds - track.videoId else selectedVideoIds + track.videoId
                            } else {
                                onPlayTracks(tracks, track.videoId)
                            }
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (multiSelect) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { on ->
                                    selectedVideoIds = if (on) selectedVideoIds + track.videoId else selectedVideoIds - track.videoId
                                },
                            )
                        } else {
                            Text("${idx + 1}", color = tint.muted, fontSize = 12.sp, modifier = Modifier.width(26.dp))
                        }

                        Box(
                            modifier = Modifier.size(42.dp).clip(RoundedCornerShape(4.dp)).background(tint.hoverBg),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (cover != null) {
                                Image(cover, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            } else {
                                Icon(Icons.Default.MusicNote, null, tint = tint.muted, modifier = Modifier.size(20.dp))
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(track.title, color = tint.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val sub = listOfNotNull(track.artist.ifBlank { null }, track.album?.ifBlank { null }).joinToString(" • ")
                            Text(sub.ifBlank { artistName }, color = tint.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }

                        track.duration?.let { dur ->
                            Text(dur, color = tint.muted, fontSize = 12.sp)
                        }

                        IconButton(onClick = { onPlayTracks(tracks, track.videoId) }) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Stream", tint = tint.accent)
                        }
                        IconButton(onClick = { onDownloadTracks(listOf(track), playlistTargetName.trim().ifBlank { null }) }) {
                            Icon(Icons.Default.Download, contentDescription = "Download MP3", tint = tint.text)
                        }
                    }
                }
            }

            if (continuation != null && selectedSection != null) {
                item("load-more") {
                    Box(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
                        TextButton(
                            enabled = !loadingMore,
                            onClick = {
                                val sec = selectedSection ?: return@TextButton
                                val cont = continuation ?: return@TextButton
                                loadingMore = true
                                scope.launch {
                                    val next = loadSectionTracks(sec.id, cont, sec.params)
                                    val seen = tracks.mapTo(HashSet()) { it.videoId }
                                    tracks = tracks + next.tracks.filter { it.videoId !in seen }
                                    continuation = next.continuation
                                    loadingMore = false
                                }
                            },
                        ) {
                            Text(if (loadingMore) "Loading more..." else "Load more tracks", color = tint.accent)
                        }
                    }
                }
            }
        }
    }
}
