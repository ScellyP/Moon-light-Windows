package com.scell.moonlight.desktop.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scell.moonlight.desktop.state.DesktopRoute
import com.scell.moonlight.desktop.state.rememberPlaylistCover
import com.scell.moonlight.desktop.state.rememberRemoteCover
import com.scell.moonlight.desktop.state.rememberTrackCover
import com.scell.moonlight.desktop.theme.LocalDesktopTint
import com.scell.moonlight.desktop.ui.components.MoonPhaseIcon
import com.scell.moonlight.library.MoonPhase
import com.scell.moonlight.library.SongSearch
import com.scell.moonlight.model.Playlist
import com.scell.moonlight.model.Track
import com.scell.moonlight.network.PodcastStore
import com.scell.moonlight.network.YtMusicBrowse
import java.util.Calendar

/**
 * Spotify Desktop Home screen featuring time-of-day greeting, 6-tile quick-access grid,
 * and horizontal hover-play shelves (inspired by Gurupreet's ComposeSpotifyDesktop).
 */
@Composable
fun HomeScreen(
    userName: String,
    moonPhase: MoonPhase.Info,
    tracks: List<Track>,
    playlists: List<Playlist>,
    likedRefs: List<String>,
    recentRefs: List<String>,
    scanning: Boolean = false,
    podcastChannels: List<PodcastStore.Channel> = emptyList(),
    ytmHomeShelves: List<YtMusicBrowse.Shelf> = emptyList(),
    onPlayPodcastEpisode: (PodcastStore.Channel, PodcastStore.Episode) -> Unit = { _, _ -> },
    onPlayYtmTracks: (List<YtMusicBrowse.YtmTrack>, String) -> Unit = { _, _ -> },
    onNavigate: (DesktopRoute) -> Unit,
    onPlayIds: (List<String>, String) -> Unit,
    onRescan: () -> Unit,
) {
    val tint = LocalDesktopTint.current
    val tracksByRef = remember(tracks) { tracks.associateBy { it.ref } }
    val searchIndex = remember(tracks) { SongSearch.index(tracks) }

    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val greeting = remember(userName, hour) {
        val base = when (hour) {
            in 5..11 -> "Good morning"
            in 12..16 -> "Good afternoon"
            in 17..20 -> "Good evening"
            else -> "Good night"
        }
        if (userName.isBlank()) base else "$base, $userName"
    }

    val constellations = remember(playlists) { playlists.filterNot { com.scell.moonlight.library.SongLibrary.isUnsortedName(it.name) } }
    val unsortedPl = remember(playlists) { playlists.firstOrNull { com.scell.moonlight.library.SongLibrary.isUnsortedName(it.name) } }
    val allIds = remember(tracks) { tracks.map { it.id } }
    val likedIds = remember(likedRefs, tracksByRef) { likedRefs.mapNotNull { tracksByRef[it]?.id } }
    val recentIds = remember(recentRefs, tracksByRef) { recentRefs.mapNotNull { tracksByRef[it]?.id } }
    val unsortedIds = remember(unsortedPl, tracksByRef) { unsortedPl?.songs?.mapNotNull { tracksByRef[it.ref]?.id }.orEmpty() }
    val artists = remember(searchIndex) { searchIndex.allArtists() }

    val listState = rememberLazyListState()
    if (scanning && tracks.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                CircularProgressIndicator(
                    color = tint.accent,
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(38.dp),
                )
                Text(
                    text = "Loading your library...",
                    color = tint.text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Scanning songs, constellations, and covers",
                    color = tint.muted,
                    fontSize = 13.sp,
                )
            }
        }
        return
    }
    Box(modifier = Modifier.fillMaxSize()) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        item("header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(greeting, color = tint.text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    val plWord = if (constellations.size == 1) "Constellation" else "Constellations"
                    val starWord = if (tracks.size == 1) "Star" else "Stars"
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        MoonPhaseIcon(fraction = moonPhase.fraction, modifier = Modifier.size(14.dp))
                        Text(
                            text = "${moonPhase.name} · ${constellations.size} $plWord · ${tracks.size} $starWord",
                            color = tint.muted,
                            fontSize = 13.sp,
                        )
                    }
                }
                Surface(
                    color = tint.cardBg,
                    shape = CircleShape,
                    modifier = Modifier.clip(CircleShape).clickable(enabled = !scanning, onClick = onRescan),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (scanning) {
                            CircularProgressIndicator(
                                color = tint.accent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                        Text(
                            text = if (scanning) "Scanning..." else "Scan the sky",
                            color = tint.accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        // 6-tile Quick-Access Grid (2 rows x 3 columns)
        item("quick-grid") {
            data class QuickTile(
                val title: String,
                val icon: ImageVector,
                val coverKeys: List<String>,
                val fallbackTrackIds: List<String>,
                val playIds: List<String>,
                val route: DesktopRoute,
            )

            val tiles = buildList {
                add(QuickTile("Liked Songs", Icons.Default.Favorite, listOf("@liked", "liked", "Liked Songs"), likedIds, likedIds, DesktopRoute.LikedSongs))
                add(QuickTile("All Songs", Icons.Default.MusicNote, listOf("@all", "all", "All Songs"), allIds, allIds, DesktopRoute.AllSongs))
                add(QuickTile("Recently Played", Icons.Default.History, listOf("@recent", "recent", "Recently Played"), recentIds, recentIds, DesktopRoute.RecentSongs))
                constellations.take(3).forEach { pl ->
                    val plIds = pl.songs.mapNotNull { tracksByRef[it.ref]?.id }
                    add(QuickTile(pl.name, Icons.AutoMirrored.Filled.QueueMusic, listOf(pl.id, pl.name), plIds, plIds, DesktopRoute.PlaylistDetail(pl.id)))
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                tiles.chunked(3).forEach { rowTiles ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        rowTiles.forEach { tile ->
                            QuickAccessTile(
                                title = tile.title,
                                icon = tile.icon,
                                coverKeys = tile.coverKeys,
                                fallbackTrackIds = tile.fallbackTrackIds,
                                canPlay = tile.playIds.isNotEmpty(),
                                onOpen = { onNavigate(tile.route) },
                                onPlay = {
                                    tile.playIds.firstOrNull()?.let { first -> onPlayIds(tile.playIds, first) }
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(3 - rowTiles.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        // Constellations shelf (Playlists)
        if (constellations.isNotEmpty()) {
            item("constellations-shelf") {
                ShelfSection(title = "Constellations") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(constellations, key = { it.id }) { pl ->
                            val plIds = remember(pl, tracksByRef) { pl.songs.mapNotNull { tracksByRef[it.ref]?.id } }
                            val cover = rememberPlaylistCover(listOf(pl.id, pl.name), plIds)
                            val songWord = if (pl.songs.size == 1) "song" else "songs"
                            SpotifyShelfCard(
                                title = pl.name,
                                subtitle = pl.description.ifBlank { "${pl.songs.size} $songWord" },
                                cover = cover,
                                placeholderIcon = Icons.AutoMirrored.Filled.QueueMusic,
                                canPlay = plIds.isNotEmpty(),
                                onOpen = { onNavigate(DesktopRoute.PlaylistDetail(pl.id)) },
                                onPlay = { plIds.firstOrNull()?.let { first -> onPlayIds(plIds, first) } },
                            )
                        }
                    }
                }
            }
        }

        // Built-in playlists shelf (All Songs, Unsorted, Liked Songs, Recently Played)
        item("built-in-shelf") {
            ShelfSection(title = "Built-in") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    item("builtin-all") {
                        val cover = rememberPlaylistCover(listOf("@all", "all", "All Songs"), allIds)
                        SpotifyShelfCard(
                            title = "All Songs",
                            subtitle = "${tracks.size} ${if (tracks.size == 1) "song" else "songs"}",
                            cover = cover,
                            placeholderIcon = Icons.Default.MusicNote,
                            canPlay = allIds.isNotEmpty(),
                            onOpen = { onNavigate(DesktopRoute.AllSongs) },
                            onPlay = { allIds.firstOrNull()?.let { first -> onPlayIds(allIds, first) } },
                        )
                    }
                    if (unsortedPl != null) {
                        item("builtin-unsorted") {
                            val cover = rememberPlaylistCover(listOf(unsortedPl.id, unsortedPl.name), unsortedIds)
                            val songWord = if (unsortedIds.size == 1) "song" else "songs"
                            SpotifyShelfCard(
                                title = "Unsorted",
                                subtitle = if (unsortedIds.isEmpty()) "All songs sorted" else "${unsortedIds.size} $songWord",
                                cover = cover,
                                placeholderIcon = Icons.Default.LibraryMusic,
                                canPlay = unsortedIds.isNotEmpty(),
                                onOpen = { onNavigate(DesktopRoute.PlaylistDetail(unsortedPl.id)) },
                                onPlay = { unsortedIds.firstOrNull()?.let { first -> onPlayIds(unsortedIds, first) } },
                            )
                        }
                    }
                    item("builtin-liked") {
                        val cover = rememberPlaylistCover(listOf("@liked", "liked", "Liked Songs"), likedIds)
                        SpotifyShelfCard(
                            title = "Liked Songs",
                            subtitle = "${likedIds.size} liked",
                            cover = cover,
                            placeholderIcon = Icons.Default.Favorite,
                            canPlay = likedIds.isNotEmpty(),
                            onOpen = { onNavigate(DesktopRoute.LikedSongs) },
                            onPlay = { likedIds.firstOrNull()?.let { first -> onPlayIds(likedIds, first) } },
                        )
                    }
                    item("builtin-recent") {
                        val cover = rememberPlaylistCover(listOf("@recent", "recent", "Recently Played"), recentIds)
                        SpotifyShelfCard(
                            title = "Recently Played",
                            subtitle = "${recentIds.size} ${if (recentIds.size == 1) "track" else "tracks"}",
                            cover = cover,
                            placeholderIcon = Icons.Default.History,
                            canPlay = recentIds.isNotEmpty(),
                            onOpen = { onNavigate(DesktopRoute.RecentSongs) },
                            onPlay = { recentIds.firstOrNull()?.let { first -> onPlayIds(recentIds, first) } },
                        )
                    }
                }
            }
        }

        // Top Artists shelf (distinct from the quick-access tiles above)
        if (artists.isNotEmpty()) {
            item("artists-shelf") {
                ShelfSection(title = "Top artists") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(artists.take(15), key = { it.name }) { artist ->
                            val artistTracks = remember(artist.name, tracks) {
                                val key = SongSearch.normalize(artist.name)
                                tracks.filter { t ->
                                    (t.artists.ifEmpty { listOf(t.artist) } + t.albumArtist)
                                        .any { SongSearch.normalize(it) == key }
                                }
                            }
                            val artistIds = remember(artistTracks) { artistTracks.map { it.id } }
                            val cover = rememberPlaylistCover(emptyList(), artistIds)
                            val songWord = if (artist.count == 1) "song" else "songs"
                            SpotifyShelfCard(
                                title = artist.name,
                                subtitle = "${artist.count} $songWord",
                                cover = cover,
                                placeholderIcon = Icons.Default.Person,
                                canPlay = artistIds.isNotEmpty(),
                                onOpen = { onNavigate(DesktopRoute.ArtistDetail(artist.name)) },
                                onPlay = { artistIds.firstOrNull()?.let { onPlayIds(artistIds, it) } },
                            )
                        }
                    }
                }
            }
        } else if (tracks.isEmpty() && playlists.isEmpty() && podcastChannels.isEmpty() && ytmHomeShelves.isEmpty()) {
            item("get-started") {
                ShelfSection(title = "Get started") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        item("gs-ytm") {
                            SpotifyShelfCard(
                                title = "Stream YouTube Music",
                                subtitle = "Search @artist or @song in the top bar",
                                cover = null,
                                placeholderIcon = Icons.Default.Search,
                                canPlay = false,
                                onOpen = { onNavigate(DesktopRoute.Search) },
                                onPlay = {},
                            )
                        }
                        item("gs-dl") {
                            SpotifyShelfCard(
                                title = "Downloads & Imports",
                                subtitle = "Download songs or import Spotify / .moonlight playlists",
                                cover = null,
                                placeholderIcon = Icons.Default.Download,
                                canPlay = false,
                                onOpen = { onNavigate(DesktopRoute.Downloads) },
                                onPlay = {},
                            )
                        }
                        item("gs-pod") {
                            SpotifyShelfCard(
                                title = "Galaxies",
                                subtitle = "Follow YouTube creators and listen offline",
                                cover = null,
                                placeholderIcon = Icons.Default.Podcasts,
                                canPlay = false,
                                onOpen = { onNavigate(DesktopRoute.Podcasts) },
                                onPlay = {},
                            )
                        }
                        item("gs-set") {
                            SpotifyShelfCard(
                                title = "Choose Music Folder",
                                subtitle = "Point Moonlight to an existing local library",
                                cover = null,
                                placeholderIcon = Icons.Default.Settings,
                                canPlay = false,
                                onOpen = { onNavigate(DesktopRoute.Settings) },
                                onPlay = {},
                            )
                        }
                    }
                }
            }
        }

        // Albums from library shelf
        if (searchIndex.albums.isNotEmpty()) {
            item("albums-shelf") {
                ShelfSection(title = "Albums in your library") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(searchIndex.albums.take(15), key = { it.name }) { album ->
                            val albumTracks = remember(album.name, searchIndex) {
                                searchIndex.tracksOf("album", album.name)
                            }
                            val albumIds = remember(albumTracks) { albumTracks.map { it.id } }
                            val cover = rememberTrackCover(album.first.id)
                            SpotifyShelfCard(
                                title = album.name,
                                subtitle = album.artist.ifBlank { "${album.count} songs" },
                                cover = cover,
                                placeholderIcon = Icons.Default.Album,
                                canPlay = albumIds.isNotEmpty(),
                                onOpen = { onNavigate(DesktopRoute.AlbumDetail(album.name)) },
                                onPlay = { albumIds.firstOrNull()?.let { onPlayIds(albumIds, it) } },
                            )
                        }
                    }
                }
            }
        }

        // Followed Podcasts shelf
        if (podcastChannels.isNotEmpty()) {
            item("podcasts-shelf") {
                ShelfSection(title = "Your galaxies") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(podcastChannels, key = { it.id }) { ch ->
                            val latest = ch.episodes.firstOrNull()
                            val icon = rememberRemoteCover(ch.icon)
                            SpotifyShelfCard(
                                title = ch.name,
                                subtitle = latest?.title ?: "${ch.episodes.size} episodes",
                                cover = icon,
                                placeholderIcon = Icons.Default.Podcasts,
                                canPlay = latest != null,
                                onOpen = { onNavigate(DesktopRoute.Podcasts) },
                                onPlay = { if (latest != null) onPlayPodcastEpisode(ch, latest) },
                            )
                        }
                    }
                }
            }
        }

        // YouTube Music Home Shelves (when online/cookies loaded)
        itemsIndexed(ytmHomeShelves, key = { si, s -> "ytm-$si-${s.title}" }) { si, shelf ->
            ShelfSection(title = shelf.title) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    itemsIndexed(shelf.tracks, key = { ti, yt -> "yt-$si-$ti-${yt.videoId}" }) { _, yt ->
                        val cover = rememberRemoteCover(yt.coverUrl)
                        SpotifyShelfCard(
                            title = yt.title,
                            subtitle = yt.artist,
                            cover = cover,
                            placeholderIcon = Icons.Default.MusicNote,
                            canPlay = true,
                            onOpen = { onPlayYtmTracks(shelf.tracks, yt.videoId) },
                            onPlay = { onPlayYtmTracks(shelf.tracks, yt.videoId) },
                        )
                    }
                }
            }
        }
    }
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(listState),
        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = 3.dp, top = 6.dp, bottom = 6.dp),
    )
    }
}

@Composable
private fun ShelfSection(
    title: String,
    content: @Composable () -> Unit,
) {
    val tint = LocalDesktopTint.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, color = tint.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        content()
    }
}

@Composable
private fun QuickAccessTile(
    title: String,
    icon: ImageVector,
    coverKeys: List<String>,
    fallbackTrackIds: List<String>,
    canPlay: Boolean,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tint = LocalDesktopTint.current
    val cover = rememberPlaylistCover(coverKeys, fallbackTrackIds)
    val cardInteraction = remember { MutableInteractionSource() }
    val cardHovered by cardInteraction.collectIsHoveredAsState()
    val btnInteraction = remember { MutableInteractionSource() }
    val btnHovered by btnInteraction.collectIsHoveredAsState()
    val playAlpha by animateFloatAsState(if (cardHovered && canPlay) 1f else 0f, tween(220))
    val playScale by animateFloatAsState(if (btnHovered) 1.1f else 1f, tween(150))
    val tileBg by animateColorAsState(if (cardHovered) tint.hoverBg else tint.cardBg, tween(140))

    Row(
        modifier = modifier
            .height(58.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(tileBg)
            .hoverable(cardInteraction)
            .clickable(onClick = onOpen),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(58.dp).background(tint.hoverBg),
            contentAlignment = Alignment.Center,
        ) {
            if (cover != null) {
                Image(bitmap = cover, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(icon, contentDescription = null, tint = tint.accent, modifier = Modifier.size(22.dp))
            }
        }
        Text(
            text = title,
            color = tint.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
        )
        if (canPlay) {
            Box(
                modifier = Modifier
                    .padding(end = 10.dp)
                    .size(34.dp)
                    .alpha(playAlpha)
                    .graphicsLayer(scaleX = playScale, scaleY = playScale)
                    .clip(CircleShape)
                    .background(tint.accent)
                    .hoverable(btnInteraction)
                    .clickable(onClick = onPlay),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = "Play $title", tint = tint.accentInk, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
fun SpotifyShelfCard(
    title: String,
    subtitle: String,
    cover: ImageBitmap?,
    placeholderIcon: ImageVector,
    canPlay: Boolean,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
) {
    val tint = LocalDesktopTint.current
    val cardInteraction = remember { MutableInteractionSource() }
    val cardHovered by cardInteraction.collectIsHoveredAsState()
    val btnInteraction = remember { MutableInteractionSource() }
    val btnHovered by btnInteraction.collectIsHoveredAsState()

    val playAlpha by animateFloatAsState(if (cardHovered && canPlay) 1f else 0f, tween(250))
    val playScale by animateFloatAsState(if (btnHovered) 1.12f else 1f, tween(150))
    val cardBg by animateColorAsState(if (cardHovered) tint.hoverBg else tint.cardBg, tween(150))

    Column(
        modifier = Modifier
            .width(184.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(cardBg)
            .hoverable(cardInteraction)
            .clickable(onClick = onOpen)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(6.dp))
                .background(tint.frameBg.copy(alpha = 0.35f)),
            contentAlignment = Alignment.Center,
        ) {
            if (cover != null) {
                Image(bitmap = cover, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(placeholderIcon, contentDescription = null, tint = tint.muted, modifier = Modifier.size(48.dp))
            }
            if (canPlay) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .size(42.dp)
                        .alpha(playAlpha)
                        .graphicsLayer(scaleX = playScale, scaleY = playScale)
                        .clip(CircleShape)
                        .background(tint.accent)
                        .hoverable(btnInteraction)
                        .clickable(onClick = onPlay),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = "Play $title", tint = tint.accentInk, modifier = Modifier.size(24.dp))
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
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
