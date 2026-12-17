package app.norppa.ui.screens

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.LocalPlayback
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.LoadingBox
import app.norppa.ui.components.TrackRow
import app.norppa.ui.theme.Dimens

@Composable
fun FeedScreen(viewModel: FeedViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val playback = LocalPlayback.current
    val playbackState by playback.state.collectAsStateWithLifecycle()
    val bottom = LocalBottomInset.current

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
                    .padding(horizontal = Dimens.screenPadding, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Feed",
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = viewModel::refresh) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh", modifier = Modifier.size(22.dp))
                }
            }
        }
        item {
            Text(
                "Newest tracks from the artists you follow.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Dimens.screenPadding, vertical = 4.dp),
            )
        }
        when {
            state.loading -> item { LoadingBox() }
            state.tracks.isEmpty() -> item {
                EmptyState("No uploads from artists you follow")
            }
            else -> itemsIndexed(state.tracks, key = { _, track -> track.id }) { index, track ->
                TrackRow(
                    track = track,
                    modifier = Modifier.animateItem(),
                    isCurrent = playbackState.current?.id == track.id,
                    isPlaying = playbackState.isPlaying,
                    onClick = { actions.play(state.tracks, index, true) },
                )
            }
        }
    }
}
