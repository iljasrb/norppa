package app.norppa.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import app.norppa.ui.components.ChoiceChips
import app.norppa.ui.components.PlaylistGrid
import app.norppa.ui.components.SearchField
import app.norppa.ui.components.TabHeader
import app.norppa.ui.components.TrackListSkeleton
import app.norppa.ui.components.TrackRow
import app.norppa.ui.theme.Dimens
import app.norppa.ui.theme.Motion
import app.norppa.ui.theme.itemMotion

data class SearchRequest(val query: String, val category: SearchCategory)

@Composable
fun SearchScreen(
    /** Something to look for right away, from elsewhere in the app. */
    request: SearchRequest? = null,
    onRequestTaken: () -> Unit = {},
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val recent by viewModel.recent.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val playback = LocalPlayback.current
    val playbackState by playback.nowPlaying.collectAsStateWithLifecycle()
    val bottom = LocalBottomInset.current

    LaunchedEffect(request) {
        if (request == null) return@LaunchedEffect
        viewModel.submit(request.query, request.category)
        onRequestTaken()
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TabHeader("Search")
        SearchField(
            query = state.query,
            placeholder = "Search SoundCloud",
            onQueryChange = viewModel::onQueryChange,
            onSearch = { viewModel.submit() },
        )

        AnimatedVisibility(state.query.isNotBlank(), enter = Motion.appear + expandVertically(Motion.spatial()), exit = Motion.vanish + shrinkVertically(Motion.fastSpatial())) {
            ChoiceChips(
                options = SearchCategory.entries,
                selected = state.category,
                label = { it.label },
                onSelect = viewModel::onTabChange,
                modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
            )
        }

        AnimatedContent(
            targetState = state,
            contentKey = { if (it.query.isBlank()) null else it.category },
            modifier = Modifier.weight(1f).fillMaxWidth(),
            transitionSpec = { Motion.fade() },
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
                panel.loading -> TrackListSkeleton(round = panel.category == SearchCategory.PEOPLE)
                panel.failed -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    EmptyState("Could not load search results.")
                    TextButton(onClick = viewModel::retry) { Text("Try again") }
                }
                else -> when (panel.category) {
                    SearchCategory.TRACKS -> LazyColumn(contentPadding = PaddingValues(bottom = bottom + 16.dp, top = 8.dp)) {
                        if (panel.tracks.isEmpty()) {
                            item { EmptyState("No tracks found") }
                        }
                        itemsIndexed(panel.tracks, key = { _, track -> track.id }) { index, track ->
                            TrackRow(
                                track = track,
                                modifier = itemMotion(),
                                isCurrent = playbackState.current?.id == track.id,
                                isPlaying = playbackState.isPlaying,
                                cover = Dimens.largeThumbnail,
                                onClick = { actions.play(panel.tracks, index, true) },
                            )
                        }
                    }
                    SearchCategory.PEOPLE -> LazyColumn(contentPadding = PaddingValues(bottom = bottom + 16.dp, top = 8.dp)) {
                        if (panel.people.isEmpty()) {
                            item { EmptyState("No people found") }
                        }
                        items(panel.people, key = { it.id }) { person ->
                            ArtistRow(person, itemMotion(), cover = Dimens.largeThumbnail) { actions.openArtist(person.id) }
                        }
                    }
                    SearchCategory.ALBUMS ->
                        PlaylistGrid(panel.albums, "No albums found", bottom, actions.openPlaylist)
                    SearchCategory.PLAYLISTS ->
                        PlaylistGrid(panel.playlists, "No playlists found", bottom, actions.openPlaylist)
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
                    .padding(start = Dimens.screenPadding, end = 4.dp, top = 12.dp),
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
                    .clickable { onPick(query) }
                    .padding(start = Dimens.screenPadding, end = 4.dp)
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
