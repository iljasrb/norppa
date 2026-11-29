package app.norppa.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.LocalPlayback
import app.norppa.ui.components.ArtistRow
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.LoadingBox
import app.norppa.ui.components.PlaylistRow
import app.norppa.ui.components.TrackRow
import app.norppa.ui.theme.Dimens

@Composable
fun SearchScreen(viewModel: SearchViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val playback = LocalPlayback.current
    val playbackState by playback.state.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    val bottom = LocalBottomInset.current

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = Dimens.screenPadding),
    ) {
        Text(
            "Search",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(vertical = 12.dp),
        )
        TextField(
            value = state.query,
            onValueChange = viewModel::onQueryChange,
            placeholder = { Text("Tracks, artists, playlists") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (state.query.isNotEmpty()) {
                    IconButton(onClick = { viewModel.onQueryChange("") }) {
                        Icon(Icons.Filled.Close, contentDescription = "Clear")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
            modifier = Modifier.fillMaxWidth(),
        )
        TabRow(
            selectedTabIndex = state.tab,
            containerColor = Color.Transparent,
            modifier = Modifier.padding(top = 8.dp),
        ) {
            listOf("Tracks", "Artists", "Playlists").forEachIndexed { index, label ->
                Tab(
                    selected = state.tab == index,
                    onClick = { viewModel.onTabChange(index) },
                    text = { Text(label, style = MaterialTheme.typography.labelLarge) },
                )
            }
        }

        when {
            state.loading -> LoadingBox()
            state.query.isBlank() -> EmptyState("Type something to search SoundCloud")
            state.tab == 0 -> LazyColumn(contentPadding = PaddingValues(bottom = bottom + 16.dp, top = 8.dp)) {
                if (state.tracks.isEmpty()) {
                    item { EmptyState("No tracks found") }
                }
                items(state.tracks, key = { it.id }) { track ->
                    TrackRow(
                        track = track,
                        isCurrent = playbackState.current?.id == track.id,
                        isPlaying = playbackState.isPlaying,
                        onClick = { actions.play(state.tracks, state.tracks.indexOf(track), true) },
                    )
                }
            }
            state.tab == 1 -> LazyColumn(contentPadding = PaddingValues(bottom = bottom + 16.dp, top = 8.dp)) {
                if (state.artists.isEmpty()) {
                    item { EmptyState("No artists found") }
                }
                items(state.artists, key = { it.id }) { artist ->
                    ArtistRow(artist) { actions.openArtist(artist.id) }
                }
            }
            else -> LazyColumn(contentPadding = PaddingValues(bottom = bottom + 16.dp, top = 8.dp)) {
                if (state.playlists.isEmpty()) {
                    item { EmptyState("No playlists found") }
                }
                items(state.playlists, key = { it.id }) { playlist ->
                    PlaylistRow(playlist) { actions.openPlaylist(playlist.routeKey) }
                }
            }
        }
    }
}
