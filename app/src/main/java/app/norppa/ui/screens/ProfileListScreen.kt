package app.norppa.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.data.model.Track
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.LocalPlayback
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.LoadingBox
import app.norppa.ui.components.PlaylistRow
import app.norppa.ui.components.ShareButton
import app.norppa.ui.components.TrackRow

/**
 * One collection of a profile, on its own page — the destination behind a card on the hub.
 *
 * Tracks, playlists-and-albums, reposts and likes all draw here, because to a listener they are the
 * same list: rows that play something. The distinction that matters is what a row does when tapped,
 * and that comes from whether the entry is a track or a playlist.
 */
@Composable
fun ProfileListScreen(
    onBack: () -> Unit,
    viewModel: ProfileListViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val playback = LocalPlayback.current
    val playbackState by playback.state.collectAsStateWithLifecycle()
    val bottom = LocalBottomInset.current

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(bottom = bottom + 24.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        item {
            Row(
                Modifier.padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Spacer(Modifier.width(4.dp))
                Text(
                    state.section.title,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                // The same collection on the site, handed to whatever app the listener shares it to.
                ShareButton(state.pageUrl, state.section.title)
            }
        }

        if (state.loading) {
            item { LoadingBox() }
        }

        // Reposts hold both kinds, in the order they were reposted; that order is the point of the
        // list, so a mixed page keeps it instead of grouping tracks above playlists.
        if (state.section == ProfileSection.REPOSTS) {
            // The queue is the reposted tracks in order. Each entry's position in it is precomputed
            // in one pass, so a tap plays the exact row tapped — duplicates included — without an
            // indexOf scan that would find the first twin instead.
            val queue = mutableListOf<Track>()
            val positions = IntArray(state.entries.size) { -1 }
            state.entries.forEachIndexed { i, entry ->
                entry.track?.let {
                    positions[i] = queue.size
                    queue += it
                }
            }
            itemsIndexed(
                state.entries,
                key = { index, entry ->
                    "repost-$index-${entry.track?.id ?: entry.playlist?.routeKey.orEmpty()}"
                },
            ) { index, entry ->
                val track = entry.track
                val playlist = entry.playlist
                when {
                    track != null -> {
                        // A profile's lists are collections: a tap queues what is visible, the same
                        // rule as the uploads and likes tabs, and station mode stays out of profiles.
                        TrackRow(
                            track = track,
                            modifier = Modifier.animateItem(),
                            isCurrent = playbackState.current?.id == track.id,
                            isPlaying = playbackState.isPlaying,
                            onClick = { actions.play(queue, positions[index].coerceAtLeast(0), false) },
                        )
                    }
                    playlist != null -> PlaylistRow(playlist, Modifier.animateItem()) { actions.openPlaylist(playlist.routeKey) }
                }
            }
        } else if (state.section == ProfileSection.PLAYLISTS) {
            items(state.playlists, key = { "pl-${it.id}" }) { playlist ->
                PlaylistRow(playlist, Modifier.animateItem()) { actions.openPlaylist(playlist.routeKey) }
            }
        } else {
            itemsIndexed(state.tracks, key = { _, track -> "t-${track.id}" }) { index, track ->
                TrackRow(
                    track = track,
                    modifier = Modifier.animateItem(),
                    isCurrent = playbackState.current?.id == track.id,
                    isPlaying = playbackState.isPlaying,
                    onClick = { actions.play(state.tracks, index, false) },
                )
            }
        }

        if (!state.loading && state.exhausted && state.loadingMore.not()) {
            val nothing = state.entries.isEmpty() && state.tracks.isEmpty() && state.playlists.isEmpty()
            item {
                if (nothing) EmptyState(state.empty) else Spacer(Modifier.size(8.dp))
            }
        }

        // The next page is asked for when the last row is composed, which is one screen ahead of the
        // thumb — a list that waits for a tap on a button ends with a button nobody presses. Keyed on
        // every list's size, so the section on screen is the one whose growth asks for more.
        if (!state.exhausted) {
            item {
                LaunchedEffect(
                    state.tracks.size,
                    state.playlists.size,
                    state.entries.size,
                    state.exhausted,
                ) { viewModel.loadMore() }
                LoadingBox()
            }
        }
    }
}
