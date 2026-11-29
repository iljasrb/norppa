package app.norppa.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.SearchHistoryStore
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.model.User
import app.norppa.data.repo.MusicRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SearchUiState(
    val query: String = "",
    val loading: Boolean = false,
    val tracks: List<Track> = emptyList(),
    val artists: List<User> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val tab: Int = 0,
)

@HiltViewModel
class SearchViewModel @Inject constructor(
    private val music: MusicRepository,
    private val history: SearchHistoryStore,
) : ViewModel() {

    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()
    val recent: StateFlow<List<String>> = history.queries
    private var job: Job? = null

    /** Which of the three tabs have been searched for [loadedQuery]; the others load on demand. */
    private var loadedQuery = ""
    private val loadedTabs = mutableSetOf<Int>()

    fun onQueryChange(query: String) {
        _state.update { it.copy(query = query) }
        job?.cancel()
        if (query.isBlank()) {
            _state.update {
                it.copy(tracks = emptyList(), artists = emptyList(), playlists = emptyList(), loading = false)
            }
            return
        }
        job = viewModelScope.launch {
            delay(320)
            run(query)
        }
    }

    /** Enter on the keyboard, or a row in the history: search now and remember it. */
    fun submit(query: String = _state.value.query) {
        val clean = query.trim()
        if (clean.isBlank()) return
        _state.update { it.copy(query = clean) }
        history.record(clean)
        job?.cancel()
        // The debounced search for this very query may already have answered: do not ask twice.
        if (clean == loadedQuery && _state.value.tab in loadedTabs) return
        job = viewModelScope.launch { run(clean) }
    }

    fun removeRecent(query: String) = history.remove(query)

    fun clearRecent() = history.clear()

    fun onTabChange(tab: Int) {
        _state.update { it.copy(tab = tab) }
        val query = _state.value.query.trim()
        if (query.isBlank()) return
        // Only a tab whose results are missing costs a request.
        if (loadedQuery == query && tab in loadedTabs) return
        job?.cancel()
        job = viewModelScope.launch { run(query) }
    }

    fun loadMoreTracks() {
        val current = _state.value
        if (current.query.isBlank() || current.loading || current.tracks.isEmpty()) return
        viewModelScope.launch {
            val more = music.searchTracks(current.query, offset = current.tracks.size)
            val existing = current.tracks.map { it.id }.toSet()
            _state.update { it.copy(tracks = it.tracks + more.filter { track -> track.id !in existing }) }
        }
    }

    /**
     * Search the visible tab only. Tracks, artists and playlists each cost a request, and two of
     * the three were thrown away on every typing pause because one tab is on screen.
     */
    private suspend fun run(query: String) {
        val tab = _state.value.tab
        if (query != loadedQuery) {
            loadedQuery = query
            loadedTabs.clear()
        }
        loadedTabs += tab
        _state.update { it.copy(loading = true) }
        val result = when (tab) {
            0 -> _state.value.copy(tracks = music.searchTracks(query))
            1 -> _state.value.copy(artists = music.searchUsers(query))
            else -> _state.value.copy(playlists = music.searchPlaylists(query))
        }
        // A slower, older query must not overwrite the results of the current one.
        if (_state.value.query != query.trim()) return
        _state.update { result.copy(loading = false) }
    }
}
