package com.scell.moonlight.desktop.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.ViewSidebar
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scell.moonlight.desktop.state.DesktopRoute
import com.scell.moonlight.desktop.state.rememberPlaylistCover
import com.scell.moonlight.desktop.theme.LocalDesktopTint
import com.scell.moonlight.library.SongLibrary
import com.scell.moonlight.model.AppSettings
import com.scell.moonlight.model.Playlist
import com.scell.moonlight.model.Track

@Composable
fun LeftSidebar(
    activeRoute: DesktopRoute,
    collapsed: Boolean,
    expandedWidth: Dp = 248.dp,
    settings: AppSettings,
    playlists: List<Playlist>,
    tracks: List<Track>,
    onToggleCollapse: () -> Unit,
    onNavigate: (DesktopRoute) -> Unit,
    onCreatePlaylist: (String, String) -> Unit,
) {
    val tint = LocalDesktopTint.current
    var showCreateDialog by remember { mutableStateOf(false) }
    val tracksByRef = remember(tracks) { tracks.associateBy { it.ref } }
    val widthAnim = remember { Animatable(if (collapsed) 72.dp else expandedWidth, Dp.VectorConverter) }
    var lastCollapsed by remember { mutableStateOf(collapsed) }
    LaunchedEffect(collapsed, expandedWidth) {
        val target = if (collapsed) 72.dp else expandedWidth
        if (collapsed != lastCollapsed) {
            lastCollapsed = collapsed
            widthAnim.animateTo(target, tween(200))
        } else {
            widthAnim.snapTo(target)
        }
    }

    Column(
        modifier = Modifier
            .width(widthAnim.value)
            .fillMaxHeight()
            .clip(RoundedCornerShape(10.dp))
            .background(tint.panelBg)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.SpaceBetween,
        ) {
            if (!collapsed) {
                Text(
                    text = "Browse",
                    color = tint.muted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            IconButton(onClick = onToggleCollapse, modifier = Modifier.size(28.dp)) {
                Icon(
                    Icons.AutoMirrored.Filled.ViewSidebar,
                    contentDescription = "Toggle Sidebar",
                    tint = tint.muted,
                    modifier = Modifier.size(17.dp),
                )
            }
        }

        SidebarNavButton("Home", Icons.Default.Home, activeRoute is DesktopRoute.Home, collapsed) {
            onNavigate(DesktopRoute.Home)
        }
        SidebarNavButton("Search", Icons.Default.Search, activeRoute is DesktopRoute.Search, collapsed) {
            onNavigate(DesktopRoute.Search)
        }
        SidebarNavButton("Your Library", Icons.Default.LibraryMusic, activeRoute is DesktopRoute.Library, collapsed) {
            onNavigate(DesktopRoute.Library)
        }
        if (settings.podcastShown) {
            SidebarNavButton("Galaxies", Icons.Default.Podcasts, activeRoute is DesktopRoute.Podcasts, collapsed) {
                onNavigate(DesktopRoute.Podcasts)
            }
        }
        if (settings.downloadInDock && settings.downloaderEnabled) {
            SidebarNavButton("Downloads", Icons.Default.Download, activeRoute is DesktopRoute.Downloads, collapsed) {
                onNavigate(DesktopRoute.Downloads)
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = tint.hoverBg)

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.SpaceBetween,
        ) {
            if (!collapsed) {
                Text(
                    text = "CONSTELLATIONS",
                    color = tint.muted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            IconButton(onClick = { showCreateDialog = true }, modifier = Modifier.size(26.dp)) {
                Icon(Icons.Default.Add, contentDescription = "New Constellation", tint = tint.muted, modifier = Modifier.size(18.dp))
            }
        }

        val constellations = remember(playlists) {
            playlists.filterNot { SongLibrary.isUnsortedName(it.name) }
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (constellations.isEmpty() && !collapsed) {
                item("empty-constellations") {
                    Text(
                        text = "No constellations yet",
                        color = tint.muted.copy(alpha = 0.7f),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                }
            }
            items(constellations, key = { it.id }) { pl ->
                val selected = activeRoute is DesktopRoute.PlaylistDetail && activeRoute.playlistId == pl.id
                val plTrackIds = remember(pl, tracksByRef) { pl.songs.mapNotNull { tracksByRef[it.ref]?.id } }
                val cover = rememberPlaylistCover(listOf(pl.id, pl.name), plTrackIds)
                PlaylistRowItem(
                    label = pl.name,
                    subtitle = "${pl.songs.size} ${if (pl.songs.size == 1) "song" else "songs"}",
                    cover = cover,
                    icon = Icons.AutoMirrored.Filled.QueueMusic,
                    iconTint = if (selected) tint.accent else tint.muted,
                    selected = selected,
                    collapsed = collapsed,
                    onClick = { onNavigate(DesktopRoute.PlaylistDetail(pl.id)) },
                )
            }
        }
    }

    if (showCreateDialog) {
        var name by remember { mutableStateOf("") }
        var desc by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            containerColor = tint.cardBg,
            titleContentColor = tint.text,
            textContentColor = tint.muted,
            title = { Text("Create Constellation", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(60) },
                        label = { Text("Playlist name") },
                        singleLine = true,
                        modifier = Modifier.trackTextInputFocus(),
                    )
                    OutlinedTextField(
                        value = desc,
                        onValueChange = { desc = it.take(200) },
                        label = { Text("Description (optional)") },
                        singleLine = true,
                        modifier = Modifier.trackTextInputFocus(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        onCreatePlaylist(name, desc)
                        showCreateDialog = false
                    },
                ) {
                    Text("Create", color = tint.accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) {
                    Text("Cancel", color = tint.muted)
                }
            },
        )
    }
}

@Composable
private fun SidebarNavButton(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    collapsed: Boolean,
    onClick: () -> Unit,
) {
    val tint = LocalDesktopTint.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bgColor by animateColorAsState(
        when {
            selected -> tint.hoverBg
            hovered -> tint.hoverBg.copy(alpha = 0.55f)
            else -> Color.Transparent
        },
        tween(140),
    )
    val fgColor by animateColorAsState(if (selected || hovered) tint.text else tint.muted, tween(140))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
            .hoverable(interaction)
            .clickable(onClick = onClick)
            .padding(horizontal = if (collapsed) 0.dp else 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.Start,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = fgColor,
            modifier = Modifier.size(20.dp),
        )
        if (!collapsed) {
            Spacer(Modifier.width(12.dp))
            Text(
                text = label,
                color = fgColor,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PlaylistRowItem(
    label: String,
    subtitle: String,
    cover: ImageBitmap?,
    icon: ImageVector,
    iconTint: Color,
    selected: Boolean,
    collapsed: Boolean,
    onClick: () -> Unit,
) {
    val tint = LocalDesktopTint.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bgColor by animateColorAsState(
        when {
            selected -> tint.hoverBg
            hovered -> tint.hoverBg.copy(alpha = 0.55f)
            else -> Color.Transparent
        },
        tween(140),
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
            .hoverable(interaction)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.Start,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(tint.cardBg),
            contentAlignment = Alignment.Center,
        ) {
            if (cover != null) {
                Image(
                    bitmap = cover,
                    contentDescription = label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(icon, contentDescription = label, tint = iconTint, modifier = Modifier.size(18.dp))
            }
        }
        if (!collapsed) {
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    color = if (selected) tint.accent else tint.text,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    color = tint.muted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
