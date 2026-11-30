package app.norppa.ui.screens

import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.LocalPlayback
import app.norppa.ui.components.Artwork
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.LoadingBox
import app.norppa.ui.components.PlaylistRow
import app.norppa.ui.components.SectionHeader
import app.norppa.ui.components.TrackRow
import app.norppa.ui.components.formatCount
import app.norppa.ui.theme.Dimens

@Composable
fun ArtistScreen(
    onBack: () -> Unit,
    viewModel: ArtistViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val playback = LocalPlayback.current
    val playbackState by playback.state.collectAsStateWithLifecycle()
    val bottom = LocalBottomInset.current

    // A refused follow used to change nothing and say nothing; the button looked broken.
    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        playback.showMessage(message)
        viewModel.consumeMessage()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(bottom = bottom + 24.dp),
    ) {
        item {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
            }
        }
        item {
            Row(
                Modifier.padding(horizontal = Dimens.screenPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Artwork(state.user?.avatar_url, 88.dp, radius = 50.dp, icon = Icons.Filled.Person)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        state.user?.displayName ?: "Artist",
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        formatCount(state.user?.followers_count) + " followers",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.size(8.dp))
                    FilledTonalButton(onClick = viewModel::toggleFollow) {
                        Icon(
                            if (state.following) Icons.Filled.Check else Icons.Filled.Person,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (state.following) "Following" else "Follow")
                    }
                }
            }
        }

        if (state.loading) {
            item { LoadingBox() }
        }

        if (state.topTracks.isNotEmpty()) {
            item {
                Spacer(Modifier.size(8.dp))
                SectionHeader("Popular")
            }
            items(state.topTracks, key = { "top-${it.id}" }) { track ->
                TrackRow(
                    track = track,
                    isCurrent = playbackState.current?.id == track.id,
                    isPlaying = playbackState.isPlaying,
                    onClick = { actions.play(state.topTracks, state.topTracks.indexOf(track), false) },
                )
            }
        }

        if (state.playlists.isNotEmpty()) {
            item {
                Spacer(Modifier.size(8.dp))
                SectionHeader("Playlists")
            }
            items(state.playlists, key = { "pl-${it.id}" }) { playlist ->
                PlaylistRow(playlist) { actions.openPlaylist(playlist.routeKey) }
            }
        }

        if (state.latest.isNotEmpty()) {
            item {
                Spacer(Modifier.size(8.dp))
                SectionHeader("Latest")
            }
            items(state.latest, key = { "latest-${it.id}" }) { track ->
                TrackRow(
                    track = track,
                    isCurrent = playbackState.current?.id == track.id,
                    isPlaying = playbackState.isPlaying,
                    onClick = { actions.play(state.latest, state.latest.indexOf(track), false) },
                )
            }
        }

        if (!state.loading && state.latest.isEmpty() && state.topTracks.isEmpty()) {
            item { EmptyState("Nothing to show for this artist") }
        }
    }
}
