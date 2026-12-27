package app.norppa.ui.screens

import app.norppa.ui.components.SearchField
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.filled.Album
import androidx.compose.ui.semantics.contentDescription
import app.norppa.ui.components.CollapsingHead
import app.norppa.ui.components.isWide
import app.norppa.ui.components.playlistCover
import app.norppa.ui.components.rememberHeadState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.data.model.Track
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.LocalPlayback
import app.norppa.ui.LocalSession
import app.norppa.ui.components.AppMenu
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.Haptic
import app.norppa.ui.components.HeroBackdrop
import app.norppa.ui.components.PlayButtons
import app.norppa.ui.components.ShareButton
import app.norppa.ui.components.TrackListSkeleton
import app.norppa.ui.components.TrackRow
import app.norppa.ui.components.formatListened
import app.norppa.ui.components.rememberHaptics
import app.norppa.ui.components.trackCountLabel
import app.norppa.ui.theme.Dimens
import app.norppa.ui.theme.itemMotion

@Composable
fun PlaylistScreen(
    onBack: () -> Unit,
    viewModel: PlaylistViewModel = hiltViewModel(),
) {
    var query by rememberSaveable { mutableStateOf("") }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val playback = LocalPlayback.current
    val playbackState by playback.nowPlaying.collectAsStateWithLifecycle()
    val signedIn by LocalSession.current.loggedIn.collectAsStateWithLifecycle()
    val bottom = LocalBottomInset.current
    val playlist = state.playlist
    var editMenu by remember { mutableStateOf(false) }
    var repostMenu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }

    val haptics = rememberHaptics()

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

    val list = rememberLazyListState()
    // Many playlists have no cover of their own and go by their first track's.
    val visible = state.tracks.filter { it.matchesSearch(query) }
    val cover = playlist?.artwork_url ?: state.tracks.firstOrNull()?.artwork_url
    fun play(tracks: List<Track>, index: Int = 0) {
        if (playlist != null) actions.playFrom(playlist, tracks, index)
    }
    val wide = isWide()
    val coverSize = if (wide) Dimens.pageCoverWide else Dimens.pageCover
    val head = rememberHeadState(list, coverSize)
    val album = playlist?.isAlbum == true
    // Your own playlist is read from the list you can edit, so a removal shows up
    // immediately instead of leaving the fetched count stale.
    val count = if (state.owned) state.tracks.size
    else playlist?.track_count?.takeIf { it > 0 } ?: state.tracks.size
    val words: @Composable (Alignment.Horizontal) -> Unit = { side ->
        Column(Modifier.fillMaxWidth(), horizontalAlignment = side) {
            Text(
                playlist?.title.orEmpty(),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = if (wide) TextAlign.Start else TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 36.dp)) {
                val by = playlist?.user?.takeIf { it.username.isNotBlank() }
                if (by != null) {
                    Text(
                        by.username,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .clip(CircleShape)
                            .clickable(enabled = by.id > 0, onClickLabel = "Open profile") { actions.openArtist(by.id) }
                            .padding(horizontal = if (wide) 0.dp else 8.dp, vertical = 6.dp),
                    )
                }
                val length = state.tracks.sumOf { it.duration }
                if (playlist != null) {
                    Text(
                        (if (by != null && wide) "  ·  " else "") +
                            if (length >= 60_000) formatListened(length) else trackCountLabel(count),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.semantics { contentDescription = "${trackCountLabel(count)}, ${formatListened(length)}" },
                    )
                }
            }
            PlayButtons(visible, Modifier.padding(top = 12.dp)) { play(it) }
        }
    }
    HeroBackdrop(cover, list)
    LazyColumn(
        state = list,
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(bottom = bottom + 24.dp),
    ) {
        item(key = "head") {
            // The cover itself is drawn by the bar over the list, which it shrinks into.
            if (wide) {
                Box(
                    Modifier
                        .padding(top = Dimens.headerHeight, bottom = 16.dp)
                        .fillMaxWidth()
                        .heightIn(min = coverSize)
                        .padding(start = coverSize + Dimens.screenPadding * 2, end = Dimens.screenPadding),
                    contentAlignment = Alignment.CenterStart,
                ) { words(Alignment.Start) }
            } else {
                Column(
                    Modifier
                        .padding(top = Dimens.headerHeight + coverSize + 16.dp, bottom = 12.dp)
                        .padding(horizontal = Dimens.screenPadding),
                ) { words(Alignment.CenterHorizontally) }
            }
        }
        item(key = "search") { SearchField(query, "Search tracks", { query = it }) }
        when {
            state.loading -> item(key = "skeleton") { TrackListSkeleton(itemMotion()) }
            state.tracks.isEmpty() -> item { EmptyState(if (playlist == null) "This playlist could not be loaded" else "This playlist is empty") }
            visible.isEmpty() -> item { EmptyState("No matches") }
            else -> itemsIndexed(visible, key = { _, track -> track.id }) { index, track ->
                TrackRow(
                    track = track,
                    modifier = itemMotion(),
                    isCurrent = playbackState.current?.id == track.id,
                    isPlaying = playbackState.isPlaying,
                    onClick = { play(visible, index) },
                    plays = false,
                    place = if (album) state.tracks.indexOf(track) + 1 else null,
                    // An album's own act is named once, at the top.
                    byline = !album || track.user?.id != playlist?.user?.id,
                    trailing = if (state.owned) {
                        { RowMenu(onRemove = { viewModel.removeTrack(track) }) }
                    } else {
                        null
                    },
                )
            }
        }
    }
    CollapsingHead(
        state = head,
        page = playlistCover(viewModel.playlistKey),
        cover = cover,
        title = playlist?.title.orEmpty(),
        size = coverSize,
        corner = 24.dp,
        icon = Icons.Filled.Album,
        onBack = onBack,
        onPlay = visible.takeIf { it.isNotEmpty() }?.let { tracks -> { play(tracks) } },
    ) {
            // A playlist or album is a page on the site, so it can be shared.
            // A generated mix has no permalink and the button disappears with it.
            ShareButton(playlist?.permalink_url, playlist?.title)
            if (signedIn && playlist != null && !state.owned) {
                IconButton(onClick = {
                    haptics(if (state.liked) Haptic.UNLIKE else Haptic.LIKE)
                    viewModel.toggleLike()
                }) {
                    Icon(
                        if (state.liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = if (state.liked) "Remove like" else "Like",
                        tint = if (state.liked) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                    )
                }
            }
            // Reposting is not editing: the menu is offered for any playlist or album this page
            // can show, while rename/private/delete stay with the owner's own list. Guests get
            // no repost button — the write needs an account, so it is not drawn at all.
            if (signedIn) {
                Box {
                    IconButton(onClick = { repostMenu = true }) {
                        Icon(Icons.Filled.Repeat, contentDescription = "Repost")
                    }
                    AppMenu(expanded = repostMenu, onDismiss = { repostMenu = false }) {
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
                    AppMenu(expanded = editMenu, onDismiss = { editMenu = false }) {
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
        AppMenu(expanded = open, onDismiss = { open = false }) {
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
