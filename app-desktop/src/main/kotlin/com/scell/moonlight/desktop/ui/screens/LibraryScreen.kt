package com.scell.moonlight.desktop.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.Person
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
    onNavigate: (DesktopRoute) -> Unit,
    onPlayIds: (List<String>, String) -> Unit,
    onOpenDuplicates: () -> Unit,
) {
    val tint = LocalDesktopTint.current
    var tab by remember { mutableStateOf(LibraryFilter.PLAYLISTS) }
    var sortAlpha by remember { mutableStateOf(false) }

    val tracksByRef = remember(tracks) { tracks.associateBy { it.ref } }
    val index = remember(tracks) { SongSearch.index(tracks) }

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
                Text("${playlists.size} constellations · ${tracks.size} stars", color = tint.muted, fontSize = 13.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = sortAlpha,
                    onClick = { sortAlpha = !sortAlpha },
                    label = { Text(if (sortAlpha) "Sorted A–Z" else "Default order", fontSize = 12.sp) },
                )
                OutlinedButton(onClick = onOpenDuplicates) {
                    Icon(Icons.Default.FindReplace, contentDescription = null, tint = tint.accent)
                    Spacer(Modifier.width(6.dp))
                    Text("Find Duplicates", color = tint.text)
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

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 185.dp),
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            when (tab) {
                LibraryFilter.PLAYLISTS -> {
                    val list = if (sortAlpha) playlists.sortedBy { it.name.lowercase() } else playlists
                    items(list, key = { it.id }) { pl ->
                        val plIds = remember(pl, tracksByRef) { pl.songs.mapNotNull { tracksByRef[it.ref]?.id } }
                        val cover = rememberPlaylistCover(pl.id, plIds.firstOrNull())
                        SpotifyShelfCard(
                            title = pl.name,
                            subtitle = "${pl.songs.size} songs",
                            cover = cover,
                            placeholderIcon = Icons.AutoMirrored.Filled.QueueMusic,
                            canPlay = plIds.isNotEmpty(),
                            onOpen = { onNavigate(DesktopRoute.PlaylistDetail(pl.id)) },
                            onPlay = { plIds.firstOrNull()?.let { onPlayIds(plIds, it) } },
                        )
                    }
                }
                LibraryFilter.ARTISTS -> {
                    val artists = index.allArtists().let { list ->
                        if (sortAlpha) list.sortedBy { it.name.lowercase() } else list
                    }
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
                        SpotifyShelfCard(
                            title = a.name,
                            subtitle = "${a.count} songs",
                            cover = cover,
                            placeholderIcon = Icons.Default.Person,
                            canPlay = ids.isNotEmpty(),
                            onOpen = { onNavigate(DesktopRoute.ArtistDetail(a.name)) },
                            onPlay = { ids.firstOrNull()?.let { onPlayIds(ids, it) } },
                        )
                    }
                }
                LibraryFilter.ALBUMS -> {
                    val albums = index.albums.let { list ->
                        if (sortAlpha) list.sortedBy { it.name.lowercase() } else list
                    }
                    items(albums, key = { it.name }) { al ->
                        val albumIds = remember(al.name, index) {
                            index.tracksOf("album", al.name).map { it.id }
                        }
                        val cover = rememberTrackCover(al.first.id)
                        SpotifyShelfCard(
                            title = al.name,
                            subtitle = "${al.artist} · ${al.count} songs",
                            cover = cover,
                            placeholderIcon = Icons.Default.Album,
                            canPlay = albumIds.isNotEmpty(),
                            onOpen = { onNavigate(DesktopRoute.AlbumDetail(al.name)) },
                            onPlay = { albumIds.firstOrNull()?.let { onPlayIds(albumIds, it) } },
                        )
                    }
                }
                LibraryFilter.GENRES -> {
                    val genres = index.genres.let { list ->
                        if (sortAlpha) list.sortedBy { it.name.lowercase() } else list
                    }
                    items(genres, key = { it.name }) { g ->
                        val genreIds = remember(g.name, index) {
                            index.tracksOf("genre", g.name).map { it.id }
                        }
                        val cover = rememberTrackCover(genreIds.firstOrNull())
                        SpotifyShelfCard(
                            title = g.name,
                            subtitle = "${g.count} songs",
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
    }
}
