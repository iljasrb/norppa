package app.norppa.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.norppa.data.local.NorppaDb
import app.norppa.data.model.Track
import app.norppa.data.remote.SessionStore
import app.norppa.data.repo.LibraryRepository
import app.norppa.data.repo.MusicRepository
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.LocalPlayback
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.LikeButton
import app.norppa.ui.components.LoadingBox
import app.norppa.ui.components.ShareButton
import app.norppa.ui.components.SoundCloudPages
import app.norppa.ui.components.TrackRow
import app.norppa.ui.components.trackCountLabel
import app.norppa.ui.theme.Dimens
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Orders offered by the sort icon on the liked-tracks page. */
enum class LikedSort(val label: String) {
    NEWEST("Newest first"),
    OLDEST("Oldest first"),
    TITLE("Title A–Z"),
    ARTIST("Artist A–Z"),
}

data class LikedTracksUiState(
    val loading: Boolean = true,
    val tracks: List<Track> = emptyList(),
    val sort: LikedSort = LikedSort.NEWEST,
)

@HiltViewModel
class LikedTracksViewModel @Inject constructor(
    private val library: LibraryRepository,
    private val music: MusicRepository,
    private val session: SessionStore,
    db: NorppaDb,
) : ViewModel() {

    private val _state = MutableStateFlow(
        LikedTracksUiState(
            sort = session.likedSort
                ?.let { name -> LikedSort.entries.firstOrNull { it.name == name } }
                ?: LikedSort.NEWEST,
        )
    )
    val state: StateFlow<LikedTracksUiState> = _state.asStateFlow()
    private var newestTracks = emptyList<Track>()

    init {
        viewModelScope.launch {
            db.likedTracks().collect { entities ->
                // Decoding is a JSON parse per row and this list is the longest in the app, so it
                // belongs off the frame thread — the same split HomeViewModel makes for its recents.
                val tracks = withContext(Dispatchers.Default) {
                    entities.mapNotNull { music.decodeCached(it) }
                }
                newestTracks = tracks
                _state.update { it.copy(loading = false, tracks = ordered(newestTracks, it.sort)) }
            }
        }
    }

    fun setSort(sort: LikedSort) {
        session.likedSort = sort.name
        _state.update { it.copy(sort = sort, tracks = ordered(newestTracks, sort)) }
    }

    private fun ordered(tracks: List<Track>, sort: LikedSort): List<Track> = when (sort) {
        // Room already hands these over newest-like-first.
        LikedSort.NEWEST -> tracks
        LikedSort.OLDEST -> tracks.asReversed()
        LikedSort.TITLE -> tracks.sortedBy { it.title.lowercase() }
        LikedSort.ARTIST -> tracks.sortedBy { it.artist.lowercase() }
    }

    fun onLike(track: Track) {
        viewModelScope.launch { library.toggleLike(track) }
    }
}

@Composable
fun LikedTracksScreen(
    onBack: () -> Unit,
    viewModel: LikedTracksViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val playback = LocalPlayback.current
    val playbackState by playback.state.collectAsStateWithLifecycle()
    val bottom = LocalBottomInset.current
    var sortMenu by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val tracks = remember(state.tracks, query) {
        val filter = query.trim()
        if (filter.isEmpty()) state.tracks else state.tracks.filter {
            it.title.contains(filter, ignoreCase = true) || it.artist.contains(filter, ignoreCase = true)
        }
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
                Column(Modifier.weight(1f)) {
                    Text("Liked tracks", style = MaterialTheme.typography.titleLarge)
                    Text(
                        buildString {
                            append(trackCountLabel(tracks.size))
                            append("  ·  ").append(state.sort.label)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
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
                // Your likes are a page of your own library on the site, and only your own: an empty
                // list has nothing to share, so the button is not drawn at all. Titled so the link
                // does not arrive indistinguishable from the playlists one.
                ShareButton(
                    SoundCloudPages.LIBRARY.takeIf { state.tracks.isNotEmpty() },
                    "Your likes",
                )
            }
        }

        item { LibraryFilterField(query, "Search liked tracks", onQueryChange = { query = it }) }

        item {
            FilledTonalButton(
                onClick = { actions.play(tracks, 0, false) },
                enabled = tracks.isNotEmpty(),
                modifier = Modifier.padding(horizontal = Dimens.screenPadding, vertical = 8.dp),
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (query.isBlank()) "Play all" else "Play results")
            }
        }

        when {
            state.loading && state.tracks.isEmpty() -> item { LoadingBox() }
            state.tracks.isEmpty() -> item { EmptyState("No liked tracks") }
            tracks.isEmpty() -> item { EmptyState("No liked tracks match your search") }
            else -> itemsIndexed(tracks, key = { _, track -> track.id }) { index, track ->
                TrackRow(
                    track = track,
                    modifier = Modifier.animateItem(),
                    isCurrent = playbackState.current?.id == track.id,
                    isPlaying = playbackState.isPlaying,
                    onClick = { actions.play(tracks, index, false) },
                    trailing = { LikeButton(liked = true) { viewModel.onLike(track) } },
                )
            }
        }
    }
}

@Composable
internal fun LibraryFilterField(query: String, label: String, onQueryChange: (String) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        label = { Text(label) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = if (query.isEmpty()) null else {
            {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Filled.Close, contentDescription = "Clear search")
                }
            }
        },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.screenPadding, vertical = 4.dp),
    )
}
