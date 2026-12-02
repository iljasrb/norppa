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
import androidx.compose.foundation.lazy.items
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One row of the history: the track, and when it was played. */
data class HistoryItem(val rowId: Long, val track: Track, val playedAt: Long)

data class HistoryUiState(
    val loading: Boolean = true,
    val items: List<HistoryItem> = emptyList(),
    val total: Int = 0,
    val hasMore: Boolean = false,
)

@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val music: MusicRepository,
    private val db: NorppaDb,
) : ViewModel() {

    private val _state = MutableStateFlow(HistoryUiState())
    val state: StateFlow<HistoryUiState> = _state.asStateFlow()

    init {
        // The count is live, so a play made behind this screen lands in the header when it happens.
        viewModelScope.launch {
            db.historyCount().collect { total -> _state.update { it.copy(total = total) } }
        }
        loadMore()
    }

    /** The next page of history, appended to what is already shown. */
    fun loadMore() {
        viewModelScope.launch {
            val offset = _state.value.items.size
            val rows = db.history(PAGE, offset)
            // A page is a hundred JSON parses; they belong off the frame thread.
            val page = withContext(Dispatchers.Default) {
                rows.mapNotNull { row ->
                    music.decodeCached(row.track)?.let { HistoryItem(row.rowId, it, row.playedAt) }
                }
            }
            _state.update {
                it.copy(
                    loading = false,
                    items = it.items + page,
                    hasMore = page.size == PAGE,
                )
            }
        }
    }

    private companion object {
        const val PAGE = 100
    }
}

/**
 * The listening history: every play this device recorded, newest first. The same track appears once
 * per listen, which is the point — this is what happened, not what a collection holds.
 */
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
            state.items.isEmpty() -> item { EmptyState("Tracks you play show up here") }
            else -> {
                items(state.items, key = { it.rowId }) { item ->
                    val index = state.items.indexOf(item)
                    TrackRow(
                        track = item.track,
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
                                .clickable(onClick = viewModel::loadMore)
                                .padding(vertical = 14.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}
