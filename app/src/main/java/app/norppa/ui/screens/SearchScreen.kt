package app.norppa.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
    val recent by viewModel.recent.collectAsStateWithLifecycle()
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
            placeholder = { Text("Search SoundCloud") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (state.query.isNotEmpty()) {
                    IconButton(onClick = { viewModel.onQueryChange("") }) {
                        Icon(Icons.Filled.Close, contentDescription = "Clear search")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(24.dp),
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
                onSearch = {
                    viewModel.submit()
                    keyboard?.hide()
                },
            ),
            modifier = Modifier.fillMaxWidth(),
        )

        AnimatedVisibility(state.query.isNotBlank(), enter = fadeIn(tween(160)), exit = fadeOut(tween(120))) {
            PrimaryTabRow(
                selectedTabIndex = state.category.ordinal,
                containerColor = Color.Transparent,
                modifier = Modifier.padding(top = 8.dp),
            ) {
                SearchCategory.entries.forEach { category ->
                    Tab(
                        selected = state.category == category,
                        onClick = { viewModel.onTabChange(category) },
                        text = { Text(category.label, style = MaterialTheme.typography.labelLarge) },
                    )
                }
            }
        }

        AnimatedContent(
            targetState = state,
            contentKey = { if (it.query.isBlank()) null else it.category },
            modifier = Modifier.weight(1f).fillMaxWidth(),
            transitionSpec = { fadeIn(tween(180, delayMillis = 40)) togetherWith fadeOut(tween(100)) },
            label = "Search results",
        ) { panel ->
            when {
                panel.query.isBlank() -> RecentSearches(
                    recent = recent,
                    onPick = { query -> viewModel.submit(query) },
                    onRemove = viewModel::removeRecent,
                    onClear = viewModel::clearRecent,
                    bottom = bottom,
                )
                panel.loading -> LoadingBox()
                panel.failed -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    EmptyState("Could not load search results.")
                    TextButton(onClick = viewModel::retry) { Text("Try again") }
                }
                else -> when (panel.category) {
                    SearchCategory.TRACKS -> LazyColumn(contentPadding = PaddingValues(bottom = bottom + 16.dp, top = 8.dp)) {
                        if (panel.tracks.isEmpty()) {
                            item { EmptyState("No tracks found") }
                        }
                        itemsIndexed(panel.tracks, key = { index, track -> "$index:${track.id}" }) { index, track ->
                            TrackRow(
                                track = track,
                                modifier = Modifier.animateItem(),
                                isCurrent = playbackState.current?.id == track.id,
                                isPlaying = playbackState.isPlaying,
                                onClick = { actions.play(panel.tracks, index, true) },
                            )
                        }
                    }
                    SearchCategory.PEOPLE -> LazyColumn(contentPadding = PaddingValues(bottom = bottom + 16.dp, top = 8.dp)) {
                        if (panel.people.isEmpty()) {
                            item { EmptyState("No people found") }
                        }
                        items(panel.people, key = { it.id }) { person ->
                            ArtistRow(person, Modifier.animateItem()) { actions.openArtist(person.id) }
                        }
                    }
                    SearchCategory.ALBUMS -> LazyColumn(contentPadding = PaddingValues(bottom = bottom + 16.dp, top = 8.dp)) {
                        if (panel.albums.isEmpty()) {
                            item { EmptyState("No albums found") }
                        }
                        items(panel.albums, key = { it.id }) { album ->
                            PlaylistRow(album, Modifier.animateItem()) { actions.openPlaylist(album.routeKey) }
                        }
                    }
                    SearchCategory.PLAYLISTS -> LazyColumn(contentPadding = PaddingValues(bottom = bottom + 16.dp, top = 8.dp)) {
                        if (panel.playlists.isEmpty()) {
                            item { EmptyState("No playlists found") }
                        }
                        items(panel.playlists, key = { it.id }) { playlist ->
                            PlaylistRow(playlist, Modifier.animateItem()) { actions.openPlaylist(playlist.routeKey) }
                        }
                    }
                }
            }
        }
    }
}

/** What the search page shows before you type: the last few things you looked for. */
@Composable
private fun RecentSearches(
    recent: List<String>,
    onPick: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
    bottom: Dp,
) {
    if (recent.isEmpty()) {
        EmptyState("Searches you make are kept here")
        return
    }
    LazyColumn(contentPadding = PaddingValues(bottom = bottom + 16.dp)) {
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Recent searches",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onClear) { Text("Clear all") }
            }
        }
        items(recent, key = { it }) { query ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onPick(query) }
                    .padding(start = 8.dp, end = 4.dp)
                    .height(Dimens.listRowHeight),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(14.dp))
                Text(
                    query,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { onRemove(query) }, modifier = Modifier.size(48.dp)) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = "Remove search",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}
