package app.norppa.ui.screens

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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.LocalPlayback
import app.norppa.ui.components.Artwork
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.LikeButton
import app.norppa.ui.components.LoadingBox
import app.norppa.ui.components.PlaylistRow
import app.norppa.ui.components.SectionHeader
import app.norppa.ui.components.TrackRow
import app.norppa.ui.components.formatCount
import app.norppa.ui.theme.Dimens

@Composable
fun LibraryScreen(
    onOpenDownloads: () -> Unit,
    onSignedOut: () -> Unit,
    onSignIn: () -> Unit,
    viewModel: LibraryViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val playback = LocalPlayback.current
    val playbackState by playback.state.collectAsStateWithLifecycle()
    val bottom = LocalBottomInset.current
    var sortMenu by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(bottom = bottom + 24.dp, top = 8.dp),
    ) {
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .then(if (state.signedIn) Modifier else Modifier.clickable(onClick = onSignIn))
                    .padding(horizontal = Dimens.screenPadding, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Artwork(
                    state.avatarUrl,
                    56.dp,
                    radius = 50.dp,
                    icon = Icons.Filled.Person,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        state.username ?: "Not signed in",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        if (state.signedIn) "SoundCloud account" else "Browsing as a guest · tap to sign in",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.signedIn) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.primary,
                    )
                }
                if (state.signedIn) {
                    IconButton(onClick = { viewModel.logout(onSignedOut) }) {
                        Icon(Icons.Filled.Logout, contentDescription = "Sign out")
                    }
                } else {
                    Icon(
                        Icons.Filled.ChevronRight,
                        contentDescription = "Sign in",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            Row(Modifier.padding(horizontal = Dimens.screenPadding, vertical = 8.dp)) {
                FilledTonalButton(
                    onClick = {
                        if (state.liked.isNotEmpty()) actions.play(state.liked, 0, false)
                    },
                    enabled = state.liked.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Play liked")
                }
                Spacer(Modifier.width(8.dp))
                FilledTonalButton(onClick = onOpenDownloads, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Downloads")
                }
            }
        }

        if (state.playlists.isNotEmpty()) {
            item {
                Spacer(Modifier.height(8.dp))
                SectionHeader("Your playlists")
            }
            items(state.playlists, key = { it.id }) { playlist ->
                PlaylistRow(playlist) { actions.openPlaylist(playlist.routeKey) }
            }
        }

        item {
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = Dimens.screenPadding, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    SectionHeader("Liked tracks", subtitle = "${state.liked.size} tracks · ${state.sort.label}")
                }
                Box {
                    IconButton(onClick = { sortMenu = true }) {
                        Icon(
                            Icons.Filled.FilterList,
                            contentDescription = "Sort liked tracks",
                            tint = if (state.sort == LikedSort.NEWEST) MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.primary,
                        )
                    }
                    DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                        LikedSort.entries.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.label) },
                                onClick = {
                                    viewModel.setSort(option)
                                    sortMenu = false
                                },
                                trailingIcon = {
                                    if (option == state.sort) {
                                        Icon(Icons.Filled.Check, contentDescription = null)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }

        if (state.loading && state.liked.isEmpty()) {
            item { LoadingBox() }
        } else if (state.liked.isEmpty()) {
            item { EmptyState("Tracks you like show up here") }
        } else {
            items(state.liked, key = { it.id }) { track ->
                TrackRow(
                    track = track,
                    isCurrent = playbackState.current?.id == track.id,
                    isPlaying = playbackState.isPlaying,
                    onClick = { actions.play(state.liked, state.liked.indexOf(track), false) },
                    trailing = {
                        LikeButton(liked = true) { viewModel.onLike(track) }
                    },
                )
            }
        }
    }
}
