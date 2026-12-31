package com.scell.moonlight.desktop.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scell.moonlight.desktop.state.DesktopRoute
import com.scell.moonlight.desktop.state.rememberPlaylistCover
import com.scell.moonlight.desktop.state.rememberTrackCover
import com.scell.moonlight.desktop.theme.LocalDesktopTint
import com.scell.moonlight.library.SongLibrary
import com.scell.moonlight.library.SongSearch
import com.scell.moonlight.model.Playlist
import com.scell.moonlight.model.Track

enum class LibraryFilter(val label: String) {
    PLAYLISTS("Playlists"),
    ARTISTS("Artists"),
    ALBUMS("Albums"),
    GENRES("Genres"),
}

/**
 * Your Library browser with Playlists, Artists, Albums, Genres tabs and Duplicate Review entry.
 */
@Composable
fun LibraryScreen(
    tracks: List<Track>,
    playlists: List<Playlist>,
    likedTracks: List<Track> = emptyList(),
    recentTracks: List<Track> = emptyList(),
    scanning: Boolean = false,
    onNavigate: (DesktopRoute) -> Unit,
    onPlayIds: (List<String>, String) -> Unit,
    onOpenDuplicates: () -> Unit,
) {
    val tint = LocalDesktopTint.current
    if (scanning && tracks.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(color = tint.accent, strokeWidth = 3.dp, modifier = Modifier.size(34.dp))
                Text("Loading your library...", color = tint.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text("Scanning songs, constellations, and covers", color = tint.muted, fontSize = 13.sp)
            }
        }
        return
    }
    var tab by remember { mutableStateOf(LibraryFilter.PLAYLISTS) }
    var sortAlpha by remember { mutableStateOf(false) }

    val tracksByRef = remember(tracks) { tracks.associateBy { it.ref } }
    val index = remember(tracks) { SongSearch.index(tracks) }
    val artists = remember(index, sortAlpha) {
        index.allArtists().let { list -> if (sortAlpha) list.sortedBy { it.name.lowercase() } else list }
    }
    val albums = remember(index, sortAlpha) {
        index.albums.let { list -> if (sortAlpha) list.sortedBy { it.name.lowercase() } else list }
    }
    val genres = remember(index, sortAlpha) {
        index.genres.let { list -> if (sortAlpha) list.sortedBy { it.name.lowercase() } else list }
    }
    val unsortedPl = remember(playlists) { playlists.firstOrNull { SongLibrary.isUnsortedName(it.name) } }
    val sortedPlaylists = remember(playlists, sortAlpha) {
        val users = playlists.filterNot { SongLibrary.isUnsortedName(it.name) }
        if (sortAlpha) users.sortedBy { it.name.lowercase() } else users
    }
    val currentTabCount = when (tab) {
        LibraryFilter.PLAYLISTS -> sortedPlaylists.size + 1
        LibraryFilter.ARTISTS -> artists.size
        LibraryFilter.ALBUMS -> albums.size
        LibraryFilter.GENRES -> genres.size
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text("Your Library", color = tint.text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                val plWord = if (sortedPlaylists.size == 1) "constellation" else "constellations"
                val starWord = if (tracks.size == 1) "star" else "stars"
                Text("${sortedPlaylists.size} $plWord · ${tracks.size} $starWord", color = tint.muted, fontSize = 13.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = sortAlpha,
                    enabled = currentTabCount > 1,
                    onClick = { sortAlpha = !sortAlpha },
                    label = { Text(if (sortAlpha) "Sorted A–Z" else "Default order", fontSize = 12.sp) },
                )
                OutlinedButton(
                    onClick = onOpenDuplicates,
                    enabled = tracks.isNotEmpty(),
                ) {
                    Icon(
                        Icons.Default.FindReplace,
                        contentDescription = null,
                        tint = if (tracks.isNotEmpty()) tint.accent else tint.muted.copy(alpha = 0.4f),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Find Duplicates",
                        color = if (tracks.isNotEmpty()) tint.text else tint.muted.copy(alpha = 0.5f),
                    )
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LibraryFilter.entries.forEach { f ->
                FilterChip(
                    selected = tab == f,
                    onClick = { tab = f },
                    label = { Text(f.label, fontSize = 12.sp) },
                )
            }
        }

        if (currentTabCount == 0) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val (emptyIcon, emptyTitle, emptyHint) = when (tab) {
                        LibraryFilter.PLAYLISTS -> Triple(
                            Icons.AutoMirrored.Filled.QueueMusic,
                            "No constellations yet",
                            "Click + next to Constellations in the sidebar to create a playlist.",
                        )
                        LibraryFilter.ARTISTS -> Triple(
                            Icons.Default.Person,
                            "No artists in your library",
                            "Add music to your Moonlight folder, download tracks, or change folder in Settings.",
                        )
                        LibraryFilter.ALBUMS -> Triple(
                            Icons.Default.Album,
                            "No albums in your library",
                            "Add music to your Moonlight folder or download tracks to populate albums.",
                        )
                        LibraryFilter.GENRES -> Triple(
                            Icons.Default.Category,
                            "No genres found",
                            "Tracks with genre tags in your library will appear here.",
                        )
                    }
                    Icon(emptyIcon, contentDescription = null, tint = tint.muted.copy(alpha = 0.6f), modifier = Modifier.size(44.dp))
                    Text(emptyTitle, color = tint.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = if (tracks.isEmpty() && tab != LibraryFilter.PLAYLISTS) {
                            emptyHint
                        } else if (tab == LibraryFilter.PLAYLISTS) {
                            emptyHint
                        } else {
                            emptyHint
                        },
                        color = tint.muted,
                        fontSize = 13.sp,
                    )
                }
            }
        } else {
            val gridState = rememberLazyGridState()
            Box(modifier = Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = 185.dp),
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                when (tab) {
                    LibraryFilter.PLAYLISTS -> {
                        item("builtin-h", span = { GridItemSpan(maxLineSpan) }) {
                            Text("Built-in", color = tint.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        }
                        item("builtin-all") {
                            val allIds = remember(tracks) { tracks.map { it.id } }
                            val cover = rememberPlaylistCover(listOf("@all", "all", "All Songs"), allIds)
                            SpotifyShelfCard(
                                title = "All Songs",
                                subtitle = "${tracks.size} ${if (tracks.size == 1) "song" else "songs"}",
                                cover = cover,
                                placeholderIcon = Icons.Default.MusicNote,
                                canPlay = allIds.isNotEmpty(),
                                onOpen = { onNavigate(DesktopRoute.AllSongs) },
                                onPlay = { allIds.firstOrNull()?.let { onPlayIds(allIds, it) } },
                            )
                        }
                        if (unsortedPl != null) {
                            item("builtin-unsorted") {
                                val uIds = remember(unsortedPl, tracksByRef) { unsortedPl.songs.mapNotNull { tracksByRef[it.ref]?.id } }
                                val cover = rememberPlaylistCover(listOf(unsortedPl.id, unsortedPl.name), uIds)
                                val songWord = if (uIds.size == 1) "song" else "songs"
                                SpotifyShelfCard(
                                    title = "Unsorted",
                                    subtitle = if (uIds.isEmpty()) "All songs sorted" else "${uIds.size} $songWord",
                                    cover = cover,
                                    placeholderIcon = Icons.Default.LibraryMusic,
                                    canPlay = uIds.isNotEmpty(),
                                    onOpen = { onNavigate(DesktopRoute.PlaylistDetail(unsortedPl.id)) },
                                    onPlay = { uIds.firstOrNull()?.let { onPlayIds(uIds, it) } },
                                )
                            }
                        }
                        item("builtin-liked") {
                            val likedIds = remember(likedTracks) { likedTracks.map { it.id } }
                            val cover = rememberPlaylistCover(listOf("@liked", "liked", "Liked Songs"), likedIds)
                            SpotifyShelfCard(
                                title = "Liked Songs",
                                subtitle = "${likedIds.size} liked",
                                cover = cover,
                                placeholderIcon = Icons.Default.Favorite,
                                canPlay = likedIds.isNotEmpty(),
                                onOpen = { onNavigate(DesktopRoute.LikedSongs) },
                                onPlay = { likedIds.firstOrNull()?.let { onPlayIds(likedIds, it) } },
                            )
                        }
                        item("builtin-recent") {
                            val recentIds = remember(recentTracks) { recentTracks.map { it.id } }
                            val cover = rememberPlaylistCover(listOf("@recent", "recent", "Recently Played"), recentIds)
                            SpotifyShelfCard(
                                title = "Recently Played",
                                subtitle = "${recentIds.size} ${if (recentIds.size == 1) "track" else "tracks"}",
                                cover = cover,
                                placeholderIcon = Icons.Default.History,
                                canPlay = recentIds.isNotEmpty(),
                                onOpen = { onNavigate(DesktopRoute.RecentSongs) },
                                onPlay = { recentIds.firstOrNull()?.let { onPlayIds(recentIds, it) } },
                            )
                        }
                        if (sortedPlaylists.isNotEmpty()) {
                            item("constellations-h", span = { GridItemSpan(maxLineSpan) }) {
                                Text("Constellations", color = tint.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
                            }
                            items(sortedPlaylists, key = { it.id }) { pl ->
                                val plIds = remember(pl, tracksByRef) { pl.songs.mapNotNull { tracksByRef[it.ref]?.id } }
                                val cover = rememberPlaylistCover(listOf(pl.id, pl.name), plIds)
                                val songWord = if (pl.songs.size == 1) "song" else "songs"
                                SpotifyShelfCard(
                                    title = pl.name,
                                    subtitle = "${pl.songs.size} $songWord",
                                    cover = cover,
                                    placeholderIcon = Icons.AutoMirrored.Filled.QueueMusic,
                                    canPlay = plIds.isNotEmpty(),
                                    onOpen = { onNavigate(DesktopRoute.PlaylistDetail(pl.id)) },
                                    onPlay = { plIds.firstOrNull()?.let { onPlayIds(plIds, it) } },
                                )
                            }
                        }
                    }
                    LibraryFilter.ARTISTS -> {
                        items(artists, key = { it.name }) { a ->
                            val artistTracks = remember(a.name, tracks) {
                                val key = SongSearch.normalize(a.name)
                                tracks.filter { t ->
                                    (t.artists.ifEmpty { listOf(t.artist) } + t.albumArtist)
                                        .any { SongSearch.normalize(it) == key }
                                }
                            }
                            val ids = remember(artistTracks) { artistTracks.map { it.id } }
                            val cover = rememberTrackCover(ids.firstOrNull())
                            val songWord = if (a.count == 1) "song" else "songs"
                            SpotifyShelfCard(
                                title = a.name,
                                subtitle = "${a.count} $songWord",
                                cover = cover,
                                placeholderIcon = Icons.Default.Person,
                                canPlay = ids.isNotEmpty(),
                                onOpen = { onNavigate(DesktopRoute.ArtistDetail(a.name)) },
                                onPlay = { ids.firstOrNull()?.let { onPlayIds(ids, it) } },
                            )
                        }
                    }
                    LibraryFilter.ALBUMS -> {
                        items(albums, key = { it.name }) { al ->
                            val albumIds = remember(al.name, index) {
                                index.tracksOf("album", al.name).map { it.id }
                            }
                            val cover = rememberTrackCover(al.first.id)
                            val songWord = if (al.count == 1) "song" else "songs"
                            SpotifyShelfCard(
                                title = al.name,
                                subtitle = "${al.artist} · ${al.count} $songWord",
                                cover = cover,
                                placeholderIcon = Icons.Default.Album,
                                canPlay = albumIds.isNotEmpty(),
                                onOpen = { onNavigate(DesktopRoute.AlbumDetail(al.name)) },
                                onPlay = { albumIds.firstOrNull()?.let { onPlayIds(albumIds, it) } },
                            )
                        }
                    }
                    LibraryFilter.GENRES -> {
                        items(genres, key = { it.name }) { g ->
                            val genreIds = remember(g.name, index) {
                                index.tracksOf("genre", g.name).map { it.id }
                            }
                            val cover = rememberTrackCover(genreIds.firstOrNull())
                            val songWord = if (g.count == 1) "song" else "songs"
                            SpotifyShelfCard(
                                title = g.name,
                                subtitle = "${g.count} $songWord",
                                cover = cover,
                                placeholderIcon = Icons.Default.Category,
                                canPlay = genreIds.isNotEmpty(),
                                onOpen = { onNavigate(DesktopRoute.GenreDetail(g.name)) },
                                onPlay = { genreIds.firstOrNull()?.let { onPlayIds(genreIds, it) } },
                            )
                        }
                    }
                }
            }
            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(gridState),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = 3.dp),
            )
            }
        }
    }
}
