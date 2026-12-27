package app.norppa.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import app.norppa.ui.components.SearchField
import app.norppa.data.remote.attempt
import kotlinx.coroutines.Job
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.norppa.data.SettingsStore
import app.norppa.data.local.NorppaDb
import app.norppa.data.model.Track
import app.norppa.data.remote.SessionStore
import app.norppa.data.repo.MusicRepository
import app.norppa.data.repo.PlayedTrack
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.LocalPlayback
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.PageHeader
import app.norppa.ui.components.PlayButtons
import app.norppa.ui.components.TrackListSkeleton
import app.norppa.ui.components.TrackRow
import app.norppa.ui.components.ageAt
import app.norppa.ui.components.countLabel
import app.norppa.ui.theme.Dimens
import app.norppa.ui.theme.itemMotion
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One row of the history: the track, and when it was played. */
data class HistoryItem(val track: Track, val playedAt: Long)

data class HistoryUiState(
    val loading: Boolean = true,
    val items: List<HistoryItem> = emptyList(),
    val total: Int = 0,
    val cloud: Boolean = false,
    val syncing: Boolean = false,
    val failed: Boolean = false,
    val next: String? = null,
    val hasMore: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val music: MusicRepository,
    private val db: NorppaDb,
    private val settings: SettingsStore,
    private val session: SessionStore,
) : ViewModel() {

    private val _state = MutableStateFlow(HistoryUiState())
    val state: StateFlow<HistoryUiState> = _state.asStateFlow()

    private val visibleLimit = MutableStateFlow(PAGE)

    val query = MutableStateFlow("")
    private val serverRecents = MutableStateFlow<List<PlayedTrack>>(emptyList())
    private var request: Job? = null

    init {
        viewModelScope.launch {
            db.historyCount().collect { total -> _state.update { it.copy(total = total) } }
        }
        viewModelScope.launch {
            combine(settings.deviceRecents, session.profile) { local, owner -> local to owner }
                .collect { (local, _) ->
                    request?.cancel()
                    serverRecents.value = emptyList()
                    val cloud = !local && session.accessToken != null
                    _state.update { it.copy(cloud = cloud, failed = false, syncing = false, next = null) }
                    if (cloud) refresh()
                }
        }
        viewModelScope.launch {
            combine(visibleLimit, query, serverRecents) { limit, text, server ->
                db.recentHistory(limit + 1, text.trim()).mapLatest { rows ->
                    withContext(Dispatchers.Default) {
                        val local = rows.mapNotNull { row ->
                            music.decodeCached(row.track)?.let { HistoryItem(it, row.playedAt) }
                        }
                        val remote = server.filter { it.track.matchesSearch(text) }
                            .map { HistoryItem(it.track, it.playedAt) }
                        val merged = mergeHistory(remote, local)
                        merged.take(limit) to (merged.size > limit)
                    }
                }
            }.flatMapLatest { it }.collect { (items, hasMore) ->
                _state.update { it.copy(loading = false, items = items, hasMore = hasMore) }
            }
        }
    }

    fun refresh(cursor: String? = null) {
        if (!_state.value.cloud || _state.value.syncing) return
        val owner = session.profile.value
        _state.update { it.copy(syncing = true, failed = false) }
        request = viewModelScope.launch {
            val page = attempt { music.historyPage(cursor) }
            if (owner != session.profile.value || settings.deviceRecents.value) return@launch
            if (page != null) {
                val previous = if (cursor == null) emptyList() else serverRecents.value
                serverRecents.value = previous + page.plays
            }
            _state.update {
                it.copy(syncing = false, failed = page == null, next = if (page == null) it.next else page.next)
            }
        }
    }

    fun search(text: String) {
        visibleLimit.value = PAGE
        query.value = text
    }

    fun loadMore() {
        visibleLimit.update { it + PAGE }
    }

    private companion object {
        const val PAGE = 100
    }
}

internal fun mergeHistory(server: List<HistoryItem>, local: List<HistoryItem>): List<HistoryItem> =
    (server + local).sortedByDescending { it.playedAt }.distinctBy { it.track.id }


@Composable
fun HistoryScreen(
    onBack: () -> Unit,
    viewModel: HistoryViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val playback = LocalPlayback.current
    val playbackState by playback.nowPlaying.collectAsStateWithLifecycle()
    val bottom = LocalBottomInset.current

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(bottom = bottom + 24.dp),
    ) {
        item {
            PageHeader(
                title = "History",
                subtitle = when {
                    state.syncing -> "Loading SoundCloud history…"
                    state.failed -> "Couldn’t load SoundCloud history"
                    state.cloud -> "This device and SoundCloud"
                    else -> "${countLabel(state.total, "play")} on this device"
                },
                onBack = onBack,
            ) {
                if (state.cloud) TextButton(onClick = { viewModel.refresh() }, enabled = !state.syncing) {
                    Text(if (state.failed) "Retry" else "Refresh")
                }
            }
        }
        item { SearchField(query, "Search history", viewModel::search) }
        when {
            (state.loading || state.syncing) && state.items.isEmpty() -> item(key = "skeleton") { TrackListSkeleton(itemMotion()) }
            state.items.isEmpty() -> item { EmptyState(if (query.isBlank()) "No playback history" else "No matches") }
            else -> {
                item {
                    PlayButtons(state.items.map { it.track }, Modifier.padding(horizontal = Dimens.screenPadding, vertical = 12.dp)) { actions.play(it, 0, false) }
                }
                itemsIndexed(state.items, key = { _, item -> item.track.id }) { index, item ->
                    TrackRow(
                        track = item.track,
                        modifier = itemMotion(),
                        isCurrent = playbackState.current?.id == item.track.id,
                        isPlaying = playbackState.isPlaying,
                        onClick = { actions.play(state.items.map { it.track }, index, false) },
                        trailing = {
                            Text(
                                ageAt(item.playedAt),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                    )
                }
                if (state.hasMore) {
                    item {
                        Text(
                            "Show more",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !state.loading, onClick = viewModel::loadMore)
                                .padding(vertical = 14.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                }
            }
        }
        if (state.next != null && !state.hasMore && !state.syncing) {
            item {
                TextButton(onClick = { viewModel.refresh(state.next) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Load older SoundCloud plays")
                }
            }
        }
    }
}
