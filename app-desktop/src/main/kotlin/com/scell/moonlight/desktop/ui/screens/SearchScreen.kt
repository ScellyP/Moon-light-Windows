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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scell.moonlight.desktop.state.DesktopRoute
import com.scell.moonlight.desktop.state.rememberPlaylistCover
import com.scell.moonlight.desktop.state.rememberRemoteCover
import com.scell.moonlight.desktop.state.rememberTrackCover
import com.scell.moonlight.desktop.theme.LocalDesktopTint
import com.scell.moonlight.library.SongSearch
import com.scell.moonlight.model.Playlist
import com.scell.moonlight.model.Track
import com.scell.moonlight.network.YtMusicBrowse
import kotlinx.coroutines.delay

private val BROWSE_PALETTE = listOf(
    Color(0xFF1E3264),
    Color(0xFF8D67AB),
    Color(0xFFE8115B),
    Color(0xFF148A08),
    Color(0xFFBC5900),
    Color(0xFF0D73EC),
    Color(0xFF503750),
    Color(0xFFAF2896),
)

enum class SearchFilter(val label: String) {
    ALL("All"),
    SONGS("Songs"),
    PLAYLISTS("Playlists"),
    ARTISTS("Artists"),
    ALBUMS("Albums"),
    GENRES("Genres"),
}

/**
 * Spotify Desktop Search & Browse screen: ranked local search with match highlighting,
 * recent searches, and tilted-artwork Browse All cards (inspired by ComposeSpotifyDesktop).
 */
@Composable
fun SearchScreen(
    query: String,
    tracks: List<Track>,
    playlists: List<Playlist>,
    recentSearches: List<String>,
    ytmSearchResult: YtMusicBrowse.SearchResult? = null,
    ytmSearchBusy: Boolean = false,
    onSearchYtm: (String) -> Unit = {},
    onPlayYtmTracks: (List<YtMusicBrowse.YtmTrack>, String) -> Unit = { _, _ -> },
    onDownloadYtmTrack: (YtMusicBrowse.YtmTrack) -> Unit = {},
    onSelectRecent: (String) -> Unit,
    onCommitSearch: (String) -> Unit,
    onNavigate: (DesktopRoute) -> Unit,
    onPlayIds: (List<String>, String) -> Unit,
) {
    val tint = LocalDesktopTint.current
    var filter by remember { mutableStateOf(SearchFilter.ALL) }
    val index = remember(tracks) { SongSearch.index(tracks) }
    val tracksByRef = remember(tracks) { tracks.associateBy { it.ref } }
    val plRows = remember(playlists, tracksByRef) {
        playlists.map { pl ->
            val firstId = pl.songs.firstNotNullOfOrNull { tracksByRef[it.ref]?.id }
            SongSearch.PlaylistRow(pl.id, pl.name, pl.songs.size, firstId)
        }
    }

    if (query.isBlank()) {
        val genres = index.genres
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (recentSearches.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Recent searches", color = tint.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        recentSearches.forEach { q ->
                            FilterChip(
                                selected = false,
                                onClick = { onSelectRecent(q) },
                                label = { Text(q, fontSize = 12.sp) },
                            )
                        }
                    }
                }
            }

            if (genres.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Your top genres", color = tint.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(genres.take(8), key = { it.name }) { g ->
                            val firstTrack = remember(g.name, index) { index.tracksOf("genre", g.name).firstOrNull() }
                            TiltedBrowseCard(
                                title = g.name,
                                subtitle = "${g.count} songs",
                                color = BROWSE_PALETTE[kotlin.math.abs(g.name.hashCode()) % BROWSE_PALETTE.size],
                                coverTrackId = firstTrack?.id,
                                modifier = Modifier.width(240.dp).height(128.dp),
                                onClick = { onNavigate(DesktopRoute.GenreDetail(g.name)) },
                            )
                        }
                    }
                }
            }

            Text("Browse all", color = tint.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 195.dp),
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(bottom = 12.dp),
            ) {
                itemsIndexed(playlists, key = { _, p -> p.id }) { idx, pl ->
                    val firstId = pl.songs.firstNotNullOfOrNull { tracksByRef[it.ref]?.id }
                    TiltedBrowseCard(
                        title = pl.name,
                        subtitle = "${pl.songs.size} songs",
                        color = BROWSE_PALETTE[idx % BROWSE_PALETTE.size],
                        coverTrackId = firstId,
                        playlistKey = pl.id,
                        modifier = Modifier.fillMaxWidth().height(136.dp),
                        onClick = { onNavigate(DesktopRoute.PlaylistDetail(pl.id)) },
                    )
                }
                itemsIndexed(index.albums.take(12), key = { _, a -> "alb-${a.name}" }) { idx, al ->
                    TiltedBrowseCard(
                        title = al.name,
                        subtitle = al.artist.ifBlank { "${al.count} songs" },
                        color = BROWSE_PALETTE[(idx + 3) % BROWSE_PALETTE.size],
                        coverTrackId = al.first.id,
                        modifier = Modifier.fillMaxWidth().height(136.dp),
                        onClick = { onNavigate(DesktopRoute.AlbumDetail(al.name)) },
                    )
                }
            }
        }
        return
    }

    if (query.trim().startsWith("@")) {
        val cleanQuery = query.trim().removePrefix("@").trim()
        LaunchedEffect(query) {
            if (cleanQuery.length >= 2) {
                delay(350)
                onSearchYtm(query)
            }
        }
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("YouTube Music Online Search", color = tint.text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                if (ytmSearchBusy) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = tint.accent)
                }
            }
            if (cleanQuery.length < 2) {
                Text("Keep typing after @ to search artists and songs on YouTube Music...", color = tint.muted, fontSize = 14.sp)
                return
            }

            ytmSearchResult?.didYouMean?.let { suggestion ->
                TextButton(onClick = { onSelectRecent("@$suggestion") }) {
                    Text("Did you mean \"$suggestion\"?", color = tint.accent, fontSize = 13.sp)
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                val artists = ytmSearchResult?.artists.orEmpty()
                val ytmTracks = ytmSearchResult?.tracks.orEmpty()

                if (artists.isNotEmpty()) {
                    item("ytm-artists") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Artists", color = tint.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(artists, key = { it.id }) { artist ->
                                    val avatar = rememberRemoteCover(artist.avatarUrl)
                                    Surface(
                                        color = tint.cardBg,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .width(150.dp)
                                            .clickable { onNavigate(DesktopRoute.YtmArtist(artist.id, artist.name)) },
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier.size(86.dp).clip(CircleShape).background(tint.hoverBg),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                if (avatar != null) {
                                                    Image(avatar, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                                } else {
                                                    Icon(Icons.Default.Person, null, tint = tint.muted, modifier = Modifier.size(34.dp))
                                                }
                                            }
                                            Text(artist.name, color = tint.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (ytmTracks.isNotEmpty()) {
                    item("ytm-songs-hdr") {
                        Text("Songs", color = tint.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                    items(ytmTracks, key = { it.videoId }) { ytTrack ->
                        val cover = rememberRemoteCover(ytTrack.coverUrl)
                        Surface(
                            color = tint.cardBg,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPlayYtmTracks(ytmTracks, ytTrack.videoId) },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Box(
                                    modifier = Modifier.size(44.dp).clip(RoundedCornerShape(4.dp)).background(tint.hoverBg),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (cover != null) {
                                        Image(cover, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    } else {
                                        Icon(Icons.Default.MusicNote, null, tint = tint.muted, modifier = Modifier.size(20.dp))
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(ytTrack.title, color = tint.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val sub = listOfNotNull(ytTrack.artist.ifBlank { null }, ytTrack.album?.ifBlank { null }, ytTrack.duration?.ifBlank { null }).joinToString(" • ")
                                    Text(sub, color = tint.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton(onClick = { onPlayYtmTracks(ytmTracks, ytTrack.videoId) }) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = "Stream", tint = tint.accent)
                                }
                                IconButton(onClick = { onDownloadYtmTrack(ytTrack) }) {
                                    Icon(Icons.Default.Download, contentDescription = "Download MP3", tint = tint.text)
                                }
                            }
                        }
                    }
                } else if (!ytmSearchBusy) {
                    item("ytm-empty") {
                        Text("No online matches found for \"$cleanQuery\".", color = tint.muted, fontSize = 13.sp)
                    }
                }
            }
        }
        return
    }

    val result = remember(query, index, plRows) { SongSearch.search(query, index, plRows) }
    val allResultIds = remember(result) { result.songs.map { it.track.id } }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SearchFilter.entries.forEach { f ->
                FilterChip(
                    selected = filter == f,
                    onClick = { filter = f },
                    label = { Text(f.label, fontSize = 12.sp) },
                )
            }
        }

        if (result.total == 0) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No results found for \"$query\"", color = tint.muted, fontSize = 14.sp)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val topResult = result.top
                if (filter == SearchFilter.ALL && topResult != null) {
                    item("top-result") {
                        TopResultCard(
                            top = topResult,
                            onPlaySong = { t ->
                                onCommitSearch(query)
                                onPlayIds(allResultIds.ifEmpty { listOf(t.id) }, t.id)
                            },
                            onOpenPlaylist = { row ->
                                onCommitSearch(query)
                                row.name?.let { onNavigate(DesktopRoute.PlaylistDetail(it)) }
                            },
                            onOpenArtist = { hit ->
                                onCommitSearch(query)
                                onNavigate(DesktopRoute.ArtistDetail(hit.name))
                            },
                        )
                    }
                }

                if ((filter == SearchFilter.ALL || filter == SearchFilter.SONGS) && result.songs.isNotEmpty()) {
                    item("hdr-songs") {
                        Text("Songs", color = tint.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }
                    items(result.songs.take(if (filter == SearchFilter.ALL) 12 else 100), key = { it.track.id }) { hit ->
                        val t = hit.track
                        val cover = rememberTrackCover(t.id)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    onCommitSearch(query)
                                    onPlayIds(allResultIds, t.id)
                                }
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier.size(42.dp).clip(RoundedCornerShape(6.dp)).background(tint.cardBg),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (cover != null) {
                                    Image(bitmap = cover, contentDescription = t.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                } else {
                                    Icon(Icons.Default.MusicNote, contentDescription = null, tint = tint.muted)
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                HighlightedText(t.title, result.tokens, tint.text, tint.accent)
                                Text(t.artist.ifBlank { "Unknown artist" }, color = tint.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }

                if ((filter == SearchFilter.ALL || filter == SearchFilter.ARTISTS) && result.artists.isNotEmpty()) {
                    item("hdr-artists") {
                        Text("Artists", color = tint.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }
                    items(result.artists, key = { "art-${it.name}" }) { hit ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    onCommitSearch(query)
                                    onNavigate(DesktopRoute.ArtistDetail(hit.name))
                                }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(Icons.Default.Person, contentDescription = null, tint = tint.accent)
                            Column {
                                Text(hit.name, color = tint.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text("${hit.count} songs", color = tint.muted, fontSize = 12.sp)
                            }
                        }
                    }
                }

                if ((filter == SearchFilter.ALL || filter == SearchFilter.PLAYLISTS) && result.playlists.isNotEmpty()) {
                    item("hdr-pl") {
                        Text("Playlists", color = tint.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }
                    items(result.playlists, key = { "pl-${it.row.name}-${it.row.title}" }) { hit ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    onCommitSearch(query)
                                    hit.row.name?.let { onNavigate(DesktopRoute.PlaylistDetail(it)) }
                                }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null, tint = tint.accent)
                            Column {
                                Text(hit.row.title, color = tint.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text("${hit.row.count} songs", color = tint.muted, fontSize = 12.sp)
                            }
                        }
                    }
                }

                if ((filter == SearchFilter.ALL || filter == SearchFilter.ALBUMS) && result.albums.isNotEmpty()) {
                    item("hdr-alb") {
                        Text("Albums", color = tint.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }
                    items(result.albums, key = { "al-${it.name}" }) { hit ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    onCommitSearch(query)
                                    onNavigate(DesktopRoute.AlbumDetail(hit.name))
                                }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(Icons.Default.Album, contentDescription = null, tint = tint.accent)
                            Column {
                                Text(hit.name, color = tint.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text("${hit.artist} · ${hit.count} songs", color = tint.muted, fontSize = 12.sp)
                            }
                        }
                    }
                }

                if ((filter == SearchFilter.ALL || filter == SearchFilter.GENRES) && result.genres.isNotEmpty()) {
                    item("hdr-gen") {
                        Text("Genres", color = tint.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }
                    items(result.genres, key = { "ge-${it.name}" }) { hit ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    onCommitSearch(query)
                                    onNavigate(DesktopRoute.GenreDetail(hit.name))
                                }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(Icons.Default.Category, contentDescription = null, tint = tint.accent)
                            Column {
                                Text(hit.name, color = tint.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text("${hit.count} songs", color = tint.muted, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TiltedBrowseCard(
    title: String,
    subtitle: String,
    color: Color,
    coverTrackId: String?,
    playlistKey: String? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val cover = rememberPlaylistCover(playlistKey, coverTrackId)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Brush.horizontalGradient(listOf(color, color.copy(alpha = 0.72f))))
            .clickable(onClick = onClick)
            .padding(14.dp),
    ) {
        Column(modifier = Modifier.align(Alignment.TopStart).padding(end = 74.dp)) {
            Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp)
        }
        Box(
            modifier = Modifier
                .size(84.dp)
                .align(Alignment.BottomEnd)
                .graphicsLayer(translationX = 18f, translationY = 14f, rotationZ = 28f, shadowElevation = 12f)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.Black.copy(alpha = 0.35f)),
            contentAlignment = Alignment.Center,
        ) {
            if (cover != null) {
                Image(bitmap = cover, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(Icons.Default.MusicNote, contentDescription = null, tint = Color.White.copy(alpha = 0.7f))
            }
        }
    }
}

@Composable
private fun TopResultCard(
    top: SongSearch.Top,
    onPlaySong: (Track) -> Unit,
    onOpenPlaylist: (SongSearch.PlaylistRow) -> Unit,
    onOpenArtist: (SongSearch.ArtistHit) -> Unit,
) {
    val tint = LocalDesktopTint.current
    val (title, subtitle, coverId) = when (top) {
        is SongSearch.Top.Song -> Triple(top.track.title, "Song · ${top.track.artist}", top.track.id)
        is SongSearch.Top.Playlist -> Triple(top.row.title, "Playlist · ${top.row.count} songs", top.row.coverId)
        is SongSearch.Top.Artist -> Triple(top.hit.name, "Artist · ${top.hit.count} songs", null)
    }
    val cover = rememberTrackCover(coverId)

    Surface(
        color = tint.cardBg,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable {
                when (top) {
                    is SongSearch.Top.Song -> onPlaySong(top.track)
                    is SongSearch.Top.Playlist -> onOpenPlaylist(top.row)
                    is SongSearch.Top.Artist -> onOpenArtist(top.hit)
                }
            },
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                modifier = Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)).background(tint.hoverBg),
                contentAlignment = Alignment.Center,
            ) {
                if (cover != null) {
                    Image(bitmap = cover, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Icon(Icons.Default.MusicNote, contentDescription = null, tint = tint.accent, modifier = Modifier.size(32.dp))
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("TOP RESULT", color = tint.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text(title, color = tint.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = tint.muted, fontSize = 13.sp)
            }
            if (top is SongSearch.Top.Song) {
                Box(
                    modifier = Modifier.size(44.dp).clip(CircleShape).background(tint.accent).clickable { onPlaySong(top.track) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = "Play", tint = tint.accentInk)
                }
            }
        }
    }
}

@Composable
private fun HighlightedText(
    text: String,
    tokens: List<String>,
    normalColor: Color,
    hitColor: Color,
) {
    val runs = remember(text, tokens) { SongSearch.highlight(text, tokens) }
    val annotated = buildAnnotatedString {
        for ((piece, hit) in runs) {
            if (hit) {
                withStyle(SpanStyle(color = hitColor, fontWeight = FontWeight.Bold)) { append(piece) }
            } else {
                append(piece)
            }
        }
    }
    Text(text = annotated, color = normalColor, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}
