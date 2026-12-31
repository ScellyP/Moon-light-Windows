package com.scell.moonlight.desktop.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.PointerMatcher
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.rememberScrollbarAdapter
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.onClick
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scell.moonlight.desktop.state.CoverImageCache
import com.scell.moonlight.desktop.state.rememberPlaylistCover
import com.scell.moonlight.desktop.state.rememberTrackCover
import com.scell.moonlight.desktop.theme.LocalDesktopTint
import com.scell.moonlight.desktop.theme.extractCoverTint
import com.scell.moonlight.desktop.ui.components.formatTime
import com.scell.moonlight.desktop.ui.components.trackTextInputFocus
import com.scell.moonlight.library.SongSearch
import com.scell.moonlight.model.Playlist
import com.scell.moonlight.model.PlaylistSource
import com.scell.moonlight.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import kotlin.math.roundToInt

enum class DetailSort(val label: String) {
    DEFAULT("Default"),
    TITLE("Title"),
    ARTIST("Artist"),
}

sealed class DetailRowItem {
    data class Available(val track: Track, val originalIndex: Int) : DetailRowItem()
    data class Missing(val ref: String, val title: String, val originalIndex: Int) : DetailRowItem()
}

/**
 * Collapsing-header Spotify Detail screen for playlists, All Songs, Liked, Recents,
 * Artist, Album, and Genre views (inspired by Gurupreet's SpotifyDetailScreen).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DetailScreen(
    badge: String,
    title: String,
    description: String,
    playlist: Playlist? = null,
    playlistCoverKey: String? = null,
    placeholderIcon: ImageVector = Icons.AutoMirrored.Filled.QueueMusic,
    availableTracks: List<Track>,
    allPlaylists: List<Playlist>,
    currentTrackId: String?,
    isLiked: (Track) -> Boolean,
    hasTrimUndo: (Track) -> Boolean,
    onPlayIds: (List<String>, String) -> Unit,
    onShuffleIds: (List<String>) -> Unit,
    onToggleLike: (Track) -> Unit,
    onAddNext: (Track) -> Unit,
    onLoopSong: (Track, List<String>) -> Unit,
    onPlaySimilar: ((Track) -> Unit)? = null,
    onAddToPlaylist: (String, List<Track>) -> Unit,
    onCreateAndAddToPlaylist: (String, List<Track>) -> Unit,
    onRemoveFromPlaylist: ((String) -> Unit)? = null,
    onReorderPlaylist: ((List<String>) -> Unit)? = null,
    onRenamePlaylist: ((String) -> Unit)? = null,
    onSetPlaylistDescription: ((String) -> Unit)? = null,
    onSetPlaylistCover: ((ByteArray, Float, Float, Float) -> Unit)? = null,
    onClearPlaylistCover: (() -> Unit)? = null,
    onExportMoonlight: (() -> Unit)? = null,
    onDeletePlaylist: (() -> Unit)? = null,
    onSaveTrackEdit: (Track, String, String, String) -> Unit,
    onResetTrackEdit: (Track) -> Unit,
    onTrimMp3: (Track, String, String, (String?) -> Unit) -> Unit,
    onUndoTrim: (Track) -> Unit,
    onRevealInExplorer: (Track) -> Unit,
    onMoveToTrash: (Track) -> Unit,
) {
    val tint = LocalDesktopTint.current
    val listState = rememberLazyListState()

    var filterText by remember(title, playlist?.id) { mutableStateOf("") }
    var sortMode by remember(title, playlist?.id) { mutableStateOf(DetailSort.DEFAULT) }
    var multiSelectMode by remember { mutableStateOf(false) }
    var selectedIds by remember(title, playlist?.id) { mutableStateOf(setOf<String>()) }

    // Dialog states
    var editingTrack by remember { mutableStateOf<Track?>(null) }
    var trimmingTrack by remember { mutableStateOf<Track?>(null) }
    var pickerTracks by remember { mutableStateOf<List<Track>?>(null) }
    var showPlaylistEditDialog by remember { mutableStateOf(false) }
    var pendingCropBytes by remember { mutableStateOf<ByteArray?>(null) }
    var headerMenuOpen by remember { mutableStateOf(false) }

    // Build rows (preserving missing refs for Playlists)
    val baseRows: List<DetailRowItem> = remember(playlist, availableTracks) {
        if (playlist != null) {
            val byRef = availableTracks.associateBy { it.ref }
            playlist.songs.mapIndexed { idx, ps ->
                val t = byRef[ps.ref]
                if (t != null) DetailRowItem.Available(t, idx)
                else DetailRowItem.Missing(ps.ref, ps.title.ifBlank { ps.ref.substringAfterLast('/') }, idx)
            }
        } else {
            availableTracks.mapIndexed { idx, t -> DetailRowItem.Available(t, idx) }
        }
    }

    val filteredRows = remember(baseRows, filterText, sortMode) {
        val q = SongSearch.normalize(filterText)
        val filtered = if (q.isEmpty()) {
            baseRows
        } else {
            baseRows.filter { row ->
                when (row) {
                    is DetailRowItem.Available ->
                        SongSearch.normalize("${row.track.title} ${row.track.artist} ${row.track.album}").contains(q)
                    is DetailRowItem.Missing ->
                        SongSearch.normalize(row.title).contains(q)
                }
            }
        }
        when (sortMode) {
            DetailSort.DEFAULT -> filtered
            DetailSort.TITLE -> filtered.sortedBy {
                when (it) {
                    is DetailRowItem.Available -> it.track.title.lowercase()
                    is DetailRowItem.Missing -> it.title.lowercase()
                }
            }
            DetailSort.ARTIST -> filtered.sortedBy {
                when (it) {
                    is DetailRowItem.Available -> it.track.artist.lowercase()
                    is DetailRowItem.Missing -> "zzz"
                }
            }
        }
    }

    val playableIds = remember(filteredRows) {
        filteredRows.filterIsInstance<DetailRowItem.Available>().map { it.track.id }
    }

    val firstCoverTrackId = availableTracks.firstOrNull()?.id
    val headerCoverKeys = remember(playlistCoverKey, playlist?.id, playlist?.name, title) {
        buildList {
            playlistCoverKey?.let {
                add(it)
                when (it) {
                    "@all" -> { add("all"); add("All Songs") }
                    "@liked" -> { add("liked"); add("Liked Songs") }
                    "@recent" -> { add("recent"); add("Recently Played") }
                }
            }
            playlist?.let { add(it.id); add(it.name) }
        }.distinct()
    }
    val headerCoverIds = remember(availableTracks) { availableTracks.map { it.id } }
    val headerCover = rememberPlaylistCover(headerCoverKeys, headerCoverIds)
    val dominantBg by produceState(tint.headerWash, firstCoverTrackId, playlistCoverKey) {
        value = withContext(Dispatchers.IO) {
            val pal = firstCoverTrackId?.let { extractCoverTint(it, CoverImageCache::loadBytes) }
            if (pal != null) Color(pal.bgArgb) else tint.headerWash
        }
    }

    val scrollOffset by remember {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 240f else listState.firstVisibleItemScrollOffset.toFloat()
        }
    }
    val toolbarAlpha by animateFloatAsState((scrollOffset / 180f).coerceIn(0f, 1f), tween(120))
    val heroArtSize = 168.dp

    val canReorder = playlist != null &&
        playlist.source == PlaylistSource.USER &&
        sortMode == DetailSort.DEFAULT &&
        filterText.isBlank() &&
        onReorderPlaylist != null

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(dominantBg, tint.panelBg, tint.panelBg))),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Sticky top bar fading in as user scrolls
            Surface(
                color = dominantBg.copy(alpha = toolbarAlpha * 0.92f),
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = title,
                        color = tint.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.alpha(toolbarAlpha),
                    )
                    if (playableIds.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .alpha(toolbarAlpha)
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(tint.accent)
                                .clickable { onPlayIds(playableIds, playableIds.first()) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Play", tint = tint.accentInk, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }

            if (multiSelectMode && selectedIds.isNotEmpty()) {
                val chosenTracks = availableTracks.filter { it.id in selectedIds }
                Surface(color = tint.cardBg, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), shape = RoundedCornerShape(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("${chosenTracks.size} selected", color = tint.accent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Spacer(Modifier.weight(1f))
                        FilterChip(
                            selected = false,
                            onClick = {
                                chosenTracks.forEach(onAddNext)
                                selectedIds = emptySet()
                                multiSelectMode = false
                            },
                            label = { Text("Add to Queue", fontSize = 12.sp) },
                        )
                        FilterChip(
                            selected = false,
                            onClick = { pickerTracks = chosenTracks },
                            label = { Text("Add to Playlist", fontSize = 12.sp) },
                        )
                        FilterChip(
                            selected = false,
                            onClick = {
                                chosenTracks.forEach(onMoveToTrash)
                                selectedIds = emptySet()
                                multiSelectMode = false
                            },
                            label = { Text("Trash", fontSize = 12.sp) },
                        )
                        IconButton(onClick = { selectedIds = emptySet(); multiSelectMode = false }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Clear", tint = tint.muted, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                // Hero Header
                item("hero") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 18.dp),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(heroArtSize)
                                .clip(RoundedCornerShape(8.dp))
                                .background(tint.cardBg),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (headerCover != null) {
                                Image(bitmap = headerCover, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            } else {
                                Icon(placeholderIcon, contentDescription = null, tint = tint.muted, modifier = Modifier.size(64.dp))
                            }
                        }

                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(badge.uppercase(), color = tint.text.copy(alpha = 0.8f), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Text(title, color = tint.text, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (description.isNotBlank()) {
                                Text(description, color = tint.muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            val totalMs = availableTracks.sumOf { (it.durationSec * 1000.0).roundToInt().toLong() }
                            val songWord = if (baseRows.size == 1) "song" else "songs"
                            Text(
                                text = "${baseRows.size} $songWord · ${formatTime(totalMs)}",
                                color = tint.muted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }

                // Action Bar (Play, Shuffle, Filter, Sort, Multi-select, Playlist menu)
                item("actions") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(if (playableIds.isNotEmpty()) tint.accent else tint.hoverBg)
                                .clickable(enabled = playableIds.isNotEmpty()) {
                                    onPlayIds(playableIds, playableIds.first())
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Play", tint = tint.accentInk, modifier = Modifier.size(28.dp))
                        }

                        IconButton(
                            onClick = { if (playableIds.isNotEmpty()) onShuffleIds(playableIds) },
                            enabled = playableIds.isNotEmpty(),
                        ) {
                            Icon(Icons.Default.Shuffle, contentDescription = "Shuffle", tint = tint.muted)
                        }

                        // In-list search input
                        Surface(
                            color = tint.cardBg.copy(alpha = 0.85f),
                            shape = CircleShape,
                            modifier = Modifier.width(220.dp).height(34.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Default.Search, contentDescription = null, tint = tint.muted, modifier = Modifier.size(16.dp))
                                Box(modifier = Modifier.weight(1f)) {
                                    if (filterText.isEmpty()) {
                                        Text("Filter in list...", color = tint.muted, fontSize = 12.sp)
                                    }
                                    BasicTextField(
                                        value = filterText,
                                        onValueChange = { filterText = it },
                                        singleLine = true,
                                        textStyle = TextStyle(color = tint.text, fontSize = 12.sp),
                                        cursorBrush = SolidColor(tint.accent),
                                        modifier = Modifier.fillMaxWidth().trackTextInputFocus(),
                                    )
                                }
                                if (filterText.isNotEmpty()) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Clear",
                                        tint = tint.muted,
                                        modifier = Modifier.size(14.dp).clickable { filterText = "" },
                                    )
                                }
                            }
                        }

                        FilterChip(
                            selected = sortMode != DetailSort.DEFAULT,
                            enabled = baseRows.size > 1,
                            onClick = {
                                val entries = DetailSort.entries
                                sortMode = entries[(sortMode.ordinal + 1) % entries.size]
                            },
                            label = { Text("Sort: ${sortMode.label}", fontSize = 11.sp) },
                        )

                        TooltipArea(
                            tooltip = {
                                Surface(color = tint.cardBg, shape = RoundedCornerShape(6.dp)) {
                                    Text(
                                        text = "Select multiple tracks for queue, playlist, or delete",
                                        color = tint.text,
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            },
                        ) {
                            FilterChip(
                                selected = multiSelectMode,
                                enabled = playableIds.isNotEmpty(),
                                onClick = {
                                    multiSelectMode = !multiSelectMode
                                    if (!multiSelectMode) selectedIds = emptySet()
                                },
                                leadingIcon = {
                                    Icon(
                                        if (multiSelectMode) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                label = { Text(if (multiSelectMode) "Selecting" else "Select", fontSize = 11.sp) },
                            )
                        }

                        if (playlist != null || onExportMoonlight != null || onSetPlaylistCover != null) {
                            Box {
                                IconButton(onClick = { headerMenuOpen = true }) {
                                    Icon(Icons.Default.MoreVert, contentDescription = "Playlist options", tint = tint.muted)
                                }
                                DropdownMenu(expanded = headerMenuOpen, onDismissRequest = { headerMenuOpen = false }) {
                                    if (playlist?.source == PlaylistSource.USER && (onRenamePlaylist != null || onSetPlaylistDescription != null)) {
                                        DropdownMenuItem(
                                            text = { Text("Edit details") },
                                            onClick = {
                                                headerMenuOpen = false
                                                showPlaylistEditDialog = true
                                            },
                                        )
                                    }
                                    if (onSetPlaylistCover != null) {
                                        DropdownMenuItem(
                                            text = { Text("Choose cover image...") },
                                            onClick = {
                                                headerMenuOpen = false
                                                SwingUtilities.invokeLater {
                                                    val chooser = JFileChooser().apply {
                                                        dialogTitle = "Select Playlist Cover Image"
                                                    }
                                                    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                                        val f = chooser.selectedFile
                                                        Thread {
                                                            try {
                                                                val bytes = f.readBytes()
                                                                SwingUtilities.invokeLater { pendingCropBytes = bytes }
                                                            } catch (_: Exception) {
                                                            }
                                                        }.start()
                                                    }
                                                }
                                            },
                                        )
                                    }
                                    if (onClearPlaylistCover != null) {
                                        DropdownMenuItem(
                                            text = { Text("Reset cover") },
                                            onClick = { headerMenuOpen = false; onClearPlaylistCover() },
                                        )
                                    }
                                    if (onExportMoonlight != null) {
                                        DropdownMenuItem(
                                            text = { Text("Save .moonlight to Downloads") },
                                            onClick = {
                                                headerMenuOpen = false
                                                onExportMoonlight()
                                            },
                                        )
                                    }
                                    val canDelete = playlist != null &&
                                        onDeletePlaylist != null &&
                                        (playlist.source == PlaylistSource.USER || (playlist.source == PlaylistSource.FOLDER && baseRows.isEmpty()))
                                    if (canDelete) {
                                        DropdownMenuItem(
                                            text = { Text("Delete playlist", color = Color(0xFFEB5757)) },
                                            onClick = { headerMenuOpen = false; onDeletePlaylist?.invoke() },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = tint.hoverBg)
                }

                if (filteredRows.isEmpty()) {
                    item("empty") {
                        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                            val emptyText = if (baseRows.isEmpty()) {
                                "No songs in this list yet"
                            } else {
                                "No matching tracks for \"$filterText\""
                            }
                            Text(emptyText, color = tint.muted, fontSize = 14.sp)
                        }
                    }
                } else {
                    itemsIndexed(filteredRows, key = { idx, item ->
                        when (item) {
                            is DetailRowItem.Available -> "av-$idx-${item.track.id}"
                            is DetailRowItem.Missing -> "missing-$idx-${item.ref}"
                        }
                    }) { idx, row ->
                        when (row) {
                            is DetailRowItem.Missing -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp).alpha(0.45f),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("${idx + 1}", color = tint.muted, fontSize = 13.sp, modifier = Modifier.width(34.dp))
                                    Text("${row.title} (Not on this PC)", color = tint.muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                    if (onRemoveFromPlaylist != null) {
                                        IconButton(onClick = { onRemoveFromPlaylist(row.ref) }, modifier = Modifier.size(28.dp)) {
                                            Icon(Icons.Default.Delete, contentDescription = "Remove", tint = tint.muted, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                            is DetailRowItem.Available -> {
                                val track = row.track
                                val active = track.id == currentTrackId
                                val liked = isLiked(track)
                                val checked = track.id in selectedIds
                                val cover = rememberTrackCover(track.id)
                                val rowInteraction = remember { MutableInteractionSource() }
                                val rowHovered by rowInteraction.collectIsHoveredAsState()
                                val rowBg by animateColorAsState(
                                    when {
                                        checked -> tint.accent.copy(alpha = 0.16f)
                                        active -> tint.hoverBg
                                        rowHovered -> tint.hoverBg.copy(alpha = 0.55f)
                                        else -> Color.Transparent
                                    },
                                    tween(120),
                                )
                                var rowMenuOpen by remember { mutableStateOf(false) }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(rowBg)
                                        .hoverable(rowInteraction)
                                        .onClick(matcher = PointerMatcher.mouse(PointerButton.Secondary)) {
                                            rowMenuOpen = true
                                        }
                                        .clickable {
                                            if (multiSelectMode) {
                                                selectedIds = if (checked) selectedIds - track.id else selectedIds + track.id
                                            } else {
                                                onPlayIds(playableIds, track.id)
                                            }
                                        }
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (multiSelectMode) {
                                        Checkbox(
                                            checked = checked,
                                            onCheckedChange = {
                                                selectedIds = if (checked) selectedIds - track.id else selectedIds + track.id
                                            },
                                            modifier = Modifier.size(32.dp),
                                        )
                                    } else {
                                        Box(modifier = Modifier.width(34.dp), contentAlignment = Alignment.CenterStart) {
                                            if (rowHovered) {
                                                Icon(Icons.Default.PlayArrow, contentDescription = "Play", tint = tint.text, modifier = Modifier.size(18.dp))
                                            } else {
                                                Text(
                                                    text = "${idx + 1}",
                                                    color = if (active) tint.accent else tint.muted,
                                                    fontSize = 13.sp,
                                                )
                                            }
                                        }
                                    }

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

                                    if (canReorder) {
                                        val refs = playlist!!.songs.map { it.ref }
                                        if (row.originalIndex > 0) {
                                            IconButton(
                                                onClick = {
                                                    val m = refs.toMutableList()
                                                    m.add(row.originalIndex - 1, m.removeAt(row.originalIndex))
                                                    onReorderPlaylist?.invoke(m)
                                                },
                                                modifier = Modifier.size(26.dp),
                                            ) {
                                                Icon(Icons.Default.ArrowUpward, contentDescription = "Move up", tint = tint.muted, modifier = Modifier.size(14.dp))
                                            }
                                        }
                                        if (row.originalIndex < refs.lastIndex) {
                                            IconButton(
                                                onClick = {
                                                    val m = refs.toMutableList()
                                                    m.add(row.originalIndex + 1, m.removeAt(row.originalIndex))
                                                    onReorderPlaylist?.invoke(m)
                                                },
                                                modifier = Modifier.size(26.dp),
                                            ) {
                                                Icon(Icons.Default.ArrowDownward, contentDescription = "Move down", tint = tint.muted, modifier = Modifier.size(14.dp))
                                            }
                                        }
                                    }

                                    IconButton(onClick = { onToggleLike(track) }, modifier = Modifier.size(30.dp)) {
                                        Icon(
                                            if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                            contentDescription = "Like",
                                            tint = if (liked) tint.accent else tint.muted,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = formatTime((track.durationSec * 1000.0).roundToInt().toLong()),
                                        color = tint.muted,
                                        fontSize = 12.sp,
                                    )

                                    Box {
                                        IconButton(onClick = { rowMenuOpen = true }, modifier = Modifier.size(28.dp)) {
                                            Icon(Icons.Default.MoreVert, contentDescription = "Song menu", tint = tint.muted, modifier = Modifier.size(16.dp))
                                        }
                                        DropdownMenu(expanded = rowMenuOpen, onDismissRequest = { rowMenuOpen = false }) {
                                            DropdownMenuItem(
                                                text = { Text("Play next") },
                                                leadingIcon = { Icon(Icons.Default.PlayArrow, null) },
                                                onClick = { rowMenuOpen = false; onAddNext(track) },
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Play on loop") },
                                                leadingIcon = { Icon(Icons.Default.Loop, null) },
                                                onClick = { rowMenuOpen = false; onLoopSong(track, playableIds) },
                                            )
                                            if (onPlaySimilar != null) {
                                                DropdownMenuItem(
                                                    text = { Text("Play similar songs") },
                                                    leadingIcon = { Icon(Icons.Default.Radio, null) },
                                                    onClick = { rowMenuOpen = false; onPlaySimilar(track) },
                                                )
                                            }
                                            DropdownMenuItem(
                                                text = { Text("Add to playlist...") },
                                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null) },
                                                onClick = { rowMenuOpen = false; pickerTracks = listOf(track) },
                                            )
                                            if (onRemoveFromPlaylist != null) {
                                                DropdownMenuItem(
                                                    text = { Text("Remove from this playlist") },
                                                    onClick = { rowMenuOpen = false; onRemoveFromPlaylist(track.ref) },
                                                )
                                            }
                                            DropdownMenuItem(
                                                text = { Text("Edit info...") },
                                                leadingIcon = { Icon(Icons.Default.Edit, null) },
                                                onClick = { rowMenuOpen = false; editingTrack = track },
                                            )
                                            if (track.id.endsWith(".mp3", ignoreCase = true)) {
                                                DropdownMenuItem(
                                                    text = { Text("Trim MP3...") },
                                                    leadingIcon = { Icon(Icons.Default.ContentCut, null) },
                                                    onClick = { rowMenuOpen = false; trimmingTrack = track },
                                                )
                                                if (hasTrimUndo(track)) {
                                                    DropdownMenuItem(
                                                        text = { Text("Undo last trim") },
                                                        onClick = { rowMenuOpen = false; onUndoTrim(track) },
                                                    )
                                                }
                                            }
                                            DropdownMenuItem(
                                                text = { Text("Reveal in Explorer") },
                                                leadingIcon = { Icon(Icons.Default.FolderOpen, null) },
                                                onClick = { rowMenuOpen = false; onRevealInExplorer(track) },
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Move to Recycle Bin", color = Color(0xFFEB5757)) },
                                                leadingIcon = { Icon(Icons.Default.Delete, null, tint = Color(0xFFEB5757)) },
                                                onClick = { rowMenuOpen = false; onMoveToTrash(track) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(listState),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = 3.dp, bottom = 6.dp),
            )
            }
        }
    }

    editingTrack?.let { t ->
        EditTrackDialog(
            track = t,
            onSave = { newTitle, newArtist, newAlbum ->
                onSaveTrackEdit(t, newTitle, newArtist, newAlbum)
                editingTrack = null
            },
            onReset = {
                onResetTrackEdit(t)
                editingTrack = null
            },
            onDismiss = { editingTrack = null },
        )
    }

    trimmingTrack?.let { t ->
        TrimMp3Dialog(
            track = t,
            onTrim = { start, end, onErr -> onTrimMp3(t, start, end, onErr) },
            onDismiss = { trimmingTrack = null },
        )
    }

    pickerTracks?.let { list ->
        PlaylistPickerDialog(
            playlists = allPlaylists.filterNot { com.scell.moonlight.library.SongLibrary.isUnsortedName(it.name) },
            onPick = { plName ->
                onAddToPlaylist(plName, list)
                pickerTracks = null
                selectedIds = emptySet()
                multiSelectMode = false
            },
            onCreateAndAdd = { newName ->
                onCreateAndAddToPlaylist(newName, list)
                pickerTracks = null
                selectedIds = emptySet()
                multiSelectMode = false
            },
            onDismiss = { pickerTracks = null },
        )
    }

    if (showPlaylistEditDialog && playlist != null) {
        EditPlaylistDialog(
            initialName = playlist.name,
            initialDescription = playlist.description,
            onSave = { newName, newDesc ->
                if (newName != playlist.name) onRenamePlaylist?.invoke(newName)
                if (newDesc != playlist.description) onSetPlaylistDescription?.invoke(newDesc)
                showPlaylistEditDialog = false
            },
            onDismiss = { showPlaylistEditDialog = false },
        )
    }

    pendingCropBytes?.let { bytes ->
        CoverCropDialog(
            imageBytes = bytes,
            onCrop = { x, y, sz ->
                onSetPlaylistCover?.invoke(bytes, x, y, sz)
                pendingCropBytes = null
            },
            onDismiss = { pendingCropBytes = null },
        )
    }
}
