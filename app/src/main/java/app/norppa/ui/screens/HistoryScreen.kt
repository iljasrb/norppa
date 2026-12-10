package app.norppa.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.norppa.data.local.NorppaDb
import app.norppa.data.model.Track
import app.norppa.data.repo.MusicRepository
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.LocalPlayback
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.LoadingBox
import app.norppa.ui.components.TrackRow
import app.norppa.ui.components.ageAt
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    val hasMore: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val music: MusicRepository,
    private val db: NorppaDb,
) : ViewModel() {

    private val _state = MutableStateFlow(HistoryUiState())
    val state: StateFlow<HistoryUiState> = _state.asStateFlow()

    private val visibleLimit = MutableStateFlow(PAGE)

    init {
        viewModelScope.launch {
            db.historyCount().collect { total -> _state.update { it.copy(total = total) } }
        }
        viewModelScope.launch {
            visibleLimit.flatMapLatest { limit ->
                db.recentHistory(limit + 1).mapLatest { rows ->
                    val items = withContext(Dispatchers.Default) {
                        rows.take(limit).mapNotNull { row ->
                            music.decodeCached(row.track)?.let { HistoryItem(it, row.playedAt) }
                        }
                    }
                    items to (rows.size > limit)
                }
            }.collect { (items, hasMore) ->
                _state.update { it.copy(loading = false, items = items, hasMore = hasMore) }
            }
        }
    }

    fun loadMore() {
        if (!_state.value.hasMore || _state.value.loading) return
        _state.update { it.copy(loading = true) }
        visibleLimit.update { it + PAGE }
    }

    private companion object {
        const val PAGE = 100
    }
}

/** One row per track, ordered by when this device last played it. */
@Composable
fun HistoryScreen(
    onBack: () -> Unit,
    viewModel: HistoryViewModel = hiltViewModel(),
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
                    Text("History", style = MaterialTheme.typography.titleLarge)
                    Text(
                        if (state.total == 0) "Listening history · this device"
                        else "${state.total} plays · this device",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        when {
            state.loading && state.items.isEmpty() -> item { LoadingBox() }
            state.items.isEmpty() -> item { EmptyState("No playback history") }
            else -> {
                itemsIndexed(state.items, key = { _, item -> item.track.id }) { index, item ->
                    TrackRow(
                        track = item.track,
                        modifier = Modifier.animateItem(),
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
    }
}
