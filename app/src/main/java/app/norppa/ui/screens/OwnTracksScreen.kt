package app.norppa.ui.screens

import app.norppa.ui.components.SearchField
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.norppa.data.local.NorppaDb
import app.norppa.data.model.Track
import app.norppa.data.repo.MusicRepository
import app.norppa.data.stats.SmartMix
import app.norppa.data.stats.tagKey
import app.norppa.data.stats.tagsOf
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.LocalPlayback
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.PageHeader
import app.norppa.ui.components.PlayButtons
import app.norppa.ui.components.TrackListSkeleton
import app.norppa.ui.components.TrackRow
import app.norppa.ui.components.trackCountLabel
import app.norppa.ui.theme.Dimens
import app.norppa.ui.theme.itemMotion
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The listener's own tracks picked by a rule: one of the smart mixes, or a tag. */
@HiltViewModel
class OwnTracksViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    db: NorppaDb,
    music: MusicRepository,
) : ViewModel() {
    val mix: SmartMix? = SmartMix.of(savedStateHandle["mix"])
    val tag: String? = savedStateHandle["tag"]

    private val _tracks = MutableStateFlow<List<Track>?>(null)

    /** Null until they are read. Read once: playing "Never played" must not pull the list from under it. */
    val tracks: StateFlow<List<Track>?> = _tracks.asStateFlow()

    init {
        viewModelScope.launch {
            _tracks.value = when {
                mix != null -> music.cachedTracks(mix.rows(db).first().map { it.id })
                tag != null -> withContext(Dispatchers.Default) {
                    val key = tagKey(tag)
                    db.ownTracks()
                        .mapNotNull { music.decodeCached(it) }
                        .filter { track -> tagsOf(track).any { tagKey(it) == key } }
                }
                else -> emptyList()
            }
        }
    }
}

@Composable
fun OwnTracksScreen(onBack: () -> Unit, viewModel: OwnTracksViewModel = hiltViewModel()) {
    var query by rememberSaveable { mutableStateOf("") }
    val loaded by viewModel.tracks.collectAsStateWithLifecycle()
    val tracks = loaded.orEmpty().filter { it.matchesSearch(query) }
    val actions = LocalAppActions.current
    val playback = LocalPlayback.current
    val playbackState by playback.nowPlaying.collectAsStateWithLifecycle()
    val bottom = LocalBottomInset.current
    val tag = viewModel.tag
    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(bottom = bottom + 24.dp),
    ) {
        item {
            PageHeader(
                title = viewModel.mix?.title ?: tag?.let { "#$it" },
                subtitle = listOfNotNull(
                    loaded?.let { trackCountLabel(it.size) },
                    viewModel.mix.let { if (it == null) "Liked or played by you" else it.description },
                ).joinToString("  ·  "),
                onBack = onBack,
            ) {
                if (tag != null) {
                    IconButton(onClick = { actions.search(SearchRequest(tag, SearchCategory.TRACKS)) }) {
                        Icon(Icons.Filled.Search, contentDescription = "Search SoundCloud for $tag")
                    }
                }
            }
        }
        item(key = "search") { SearchField(query, "Search tracks", { query = it }) }
        when {
            loaded == null -> item(key = "skeleton") { TrackListSkeleton(itemMotion()) }
            tracks.isEmpty() -> item { EmptyState(if (query.isBlank()) "No tracks" else "No matches") }
            else -> {
                item {
                    PlayButtons(tracks, Modifier.padding(horizontal = Dimens.screenPadding, vertical = 12.dp)) {
                        actions.play(it, 0, false)
                    }
                }
                itemsIndexed(tracks, key = { _, track -> track.id }) { index, track ->
                    TrackRow(
                        track = track,
                        modifier = itemMotion(),
                        isCurrent = playbackState.current?.id == track.id,
                        isPlaying = playbackState.isPlaying,
                        onClick = { actions.play(tracks, index, false) },
                    )
                }
            }
        }
    }
}
