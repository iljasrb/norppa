package app.norppa.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.LocalPlayback
import app.norppa.ui.LocalSession
import app.norppa.ui.components.Artwork
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.LoadingBox
import app.norppa.ui.components.ShareButton
import app.norppa.ui.components.TrackRow
import app.norppa.ui.components.trackCountLabel
import app.norppa.ui.theme.Dimens

@Composable
fun PlaylistScreen(
    onBack: () -> Unit,
    viewModel: PlaylistViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val playback = LocalPlayback.current
    val playbackState by playback.state.collectAsStateWithLifecycle()
    val signedIn by LocalSession.current.loggedIn.collectAsStateWithLifecycle()
    val bottom = LocalBottomInset.current
    val playlist = state.playlist
    var editMenu by remember { mutableStateOf(false) }
    var repostMenu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }

    LaunchedEffect(state.deleted) { if (state.deleted) onBack() }

    if (renaming) {
        RenamePlaylistDialog(
            current = playlist?.title.orEmpty(),
            onDismiss = { renaming = false },
            onRename = { title ->
                renaming = false
                viewModel.rename(title)
            },
        )
    }
    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("Delete this playlist?") },
            text = { Text("It is removed from your SoundCloud account. The tracks themselves stay.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingDelete = false
                        viewModel.delete()
                    },
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmingDelete = false }) { Text("Cancel") } },
        )
    }
    if (state.failed) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissFailure() },
            title = { Text("SoundCloud refused that change") },
            text = { Text("Try again.") },
            confirmButton = {
                TextButton(onClick = { viewModel.dismissFailure() }) { Text("OK") }
            },
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(bottom = bottom + 24.dp),
    ) {
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Spacer(Modifier.weight(1f))
                // A playlist or album is a page on the site, so it can be shared.
                // A generated mix has no permalink and the button disappears with it.
                ShareButton(playlist?.permalink_url, playlist?.title)
                // Reposting is not editing: the menu is offered for any playlist or album this page
                // can show, while rename/private/delete stay with the owner's own list. Guests get
                // no repost button — the write needs an account, so it is not drawn at all.
                if (signedIn) {
                    Box {
                        IconButton(onClick = { repostMenu = true }) {
                            Icon(Icons.Filled.Repeat, contentDescription = "Repost")
                        }
                        DropdownMenu(expanded = repostMenu, onDismissRequest = { repostMenu = false }) {
                            DropdownMenuItem(
                                text = {
                                    Text(if (state.reposted) "Remove repost" else "Repost to your profile")
                                },
                                onClick = {
                                    repostMenu = false
                                    viewModel.toggleRepost()
                                },
                            )
                        }
                    }
                }
                if (state.owned) {
                    Box {
                        IconButton(onClick = { editMenu = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "Playlist options")
                        }
                        DropdownMenu(expanded = editMenu, onDismissRequest = { editMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Rename") },
                                onClick = {
                                    editMenu = false
                                    renaming = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(if (playlist?.isPrivate == true) "Make public" else "Make private") },
                                onClick = {
                                    editMenu = false
                                    viewModel.setPrivate(playlist?.isPrivate != true)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Delete playlist") },
                                onClick = {
                                    editMenu = false
                                    confirmingDelete = true
                                },
                            )
                        }
                    }
                }
            }
        }
        item {
            Row(Modifier.padding(horizontal = Dimens.screenPadding)) {
                Artwork(playlist?.artwork_url, Dimens.heroArtwork, radius = 12.dp)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        playlist?.title ?: "Playlist",
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        buildString {
                            // Your own playlist is read from the list you can edit, so a removal
                            // shows up immediately instead of leaving the fetched count stale.
                            val count = if (state.owned) state.tracks.size
                            else playlist?.track_count?.takeIf { it > 0 } ?: state.tracks.size
                            append(trackCountLabel(count))
                            playlist?.user?.username?.let { append("  ·  ").append(it) }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    ExtendedFloatingActionButton(
                        onClick = { actions.play(state.tracks, 0, false) },
                        icon = { Icon(Icons.Filled.PlayArrow, contentDescription = null) },
                        text = { Text("Play") },
                    )
                }
            }
        }
        when {
            state.loading -> item { LoadingBox() }
            state.tracks.isEmpty() -> item { EmptyState("This playlist is empty") }
            else -> itemsIndexed(state.tracks, key = { _, track -> track.id }) { index, track ->
                TrackRow(
                    track = track,
                    modifier = Modifier.animateItem(),
                    isCurrent = playbackState.current?.id == track.id,
                    isPlaying = playbackState.isPlaying,
                    onClick = { actions.play(state.tracks, index, false) },
                    trailing = if (state.owned) {
                        { RowMenu(onRemove = { viewModel.removeTrack(track) }) }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

/** The per-row menu of an owned playlist: one action, but it needs a confirmable place to live. */
@Composable
private fun RowMenu(onRemove: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(
                Icons.Filled.MoreVert,
                contentDescription = "Track options",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Remove from playlist") },
                onClick = {
                    open = false
                    onRemove()
                },
            )
        }
    }
}

@Composable
private fun RenamePlaylistDialog(
    current: String,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
) {
    var title by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename playlist") },
        text = {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("Name") },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onRename(title) },
                enabled = title.isNotBlank() && title.trim() != current,
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
