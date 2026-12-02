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

/**
 * The tabs soundcloud.com/search offers, in the order the site shows them, labelled as it labels
 * them. The tab is not the resource: People reads `/search/users`, and albums are a search of their
 * own rather than a filter over playlists.
 */
enum class SearchCategory(val label: String) {
    TRACKS("Tracks"),
    PEOPLE("People"),
    ALBUMS("Albums"),
    PLAYLISTS("Playlists"),
}

data class SearchUiState(
    val query: String = "",
    val loading: Boolean = false,
    val tracks: List<Track> = emptyList(),
    val people: List<User> = emptyList(),
    val albums: List<Playlist> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val category: SearchCategory = SearchCategory.TRACKS,
)

/** One answer to one tab. Each tab reads a different shape, so the payload carries its own home. */
sealed interface SearchResults {
    data class Tracks(val items: List<Track>) : SearchResults
    data class People(val items: List<User>) : SearchResults
    data class Albums(val items: List<Playlist>) : SearchResults
    data class Playlists(val items: List<Playlist>) : SearchResults
}

/** Files an answer under the tab it belongs to; the other tabs keep whatever they were showing. */
fun SearchUiState.withResults(results: SearchResults): SearchUiState = when (results) {
    is SearchResults.Tracks -> copy(tracks = results.items)
    is SearchResults.People -> copy(people = results.items)
    is SearchResults.Albums -> copy(albums = results.items)
    is SearchResults.Playlists -> copy(playlists = results.items)
}

@HiltViewModel
class SearchViewModel @Inject constructor(
    private val music: MusicRepository,
    private val history: SearchHistoryStore,
) : ViewModel() {

    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()
    val recent: StateFlow<List<String>> = history.queries
    private var job: Job? = null

    /** Which of the four tabs have been searched for [loadedQuery]; the others load on demand. */
    private var loadedQuery = ""
    private val loadedTabs = mutableSetOf<SearchCategory>()

    fun onQueryChange(query: String) {
        _state.update { it.copy(query = query) }
        job?.cancel()
        if (query.isBlank()) {
            _state.update {
                it.copy(
                    tracks = emptyList(),
                    people = emptyList(),
                    albums = emptyList(),
                    playlists = emptyList(),
                    loading = false,
                )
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
        if (clean == loadedQuery && _state.value.category in loadedTabs) return
        job = viewModelScope.launch { run(clean) }
    }

    fun removeRecent(query: String) = history.remove(query)

    fun clearRecent() = history.clear()

    fun onTabChange(category: SearchCategory) {
        _state.update { it.copy(category = category) }
        val query = _state.value.query.trim()
        if (query.isBlank()) return
        // Only a tab whose results are missing costs a request.
        if (loadedQuery == query && category in loadedTabs) return
        job?.cancel()
        job = viewModelScope.launch { run(query) }
    }

    /**
     * Search the visible tab only. Tracks, people, albums and playlists each cost a request, and
     * three of the four were thrown away on every typing pause because one tab is on screen.
     */
    private suspend fun run(query: String) {
        val category = _state.value.category
        if (query != loadedQuery) {
            loadedQuery = query
            loadedTabs.clear()
        }
        loadedTabs += category
        _state.update { it.copy(loading = true) }
        val results = when (category) {
            SearchCategory.TRACKS -> SearchResults.Tracks(music.searchTracks(query))
            SearchCategory.PEOPLE -> SearchResults.People(music.searchUsers(query))
            SearchCategory.ALBUMS -> SearchResults.Albums(music.searchAlbums(query))
            SearchCategory.PLAYLISTS -> SearchResults.Playlists(music.searchPlaylists(query))
        }
        // A slower, older query must not overwrite the results of the current one.
        if (_state.value.query != query.trim()) return
        _state.update { it.withResults(results).copy(loading = false) }
    }
}
