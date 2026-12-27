package app.norppa.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.SearchHistoryStore
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.model.User
import app.norppa.data.remote.attempt
import app.norppa.data.repo.MusicRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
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
    val failed: Boolean = false,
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

    /** Completed searches for the current query, by category. */
    private val loadedTabs = mutableSetOf<SearchCategory>()

    fun onQueryChange(query: String) {
        val clean = query.trim()
        val previous = _state.value
        if (clean == previous.query.trim()) {
            _state.update { it.copy(query = query) }
            return
        }
        loadedTabs.clear()
        _state.value = SearchUiState(
            query = query,
            category = previous.category,
            loading = clean.isNotEmpty(),
        )
        search(clean, previous.category, debounce = true)
    }

    /** Enter on the keyboard, or a row in the history: search now and remember it. */
    fun submit(query: String = _state.value.query, category: SearchCategory = _state.value.category) {
        val clean = query.trim()
        if (clean.isBlank()) return
        if (clean != _state.value.query.trim()) onQueryChange(clean)
        _state.update { it.copy(query = clean, category = category) }
        history.record(clean)
        search(clean, _state.value.category)
    }

    fun removeRecent(query: String) = history.remove(query)

    fun clearRecent() = history.clear()

    fun retry() = search(_state.value.query.trim(), _state.value.category)

    fun onTabChange(category: SearchCategory) {
        val query = _state.value.query.trim()
        _state.update { it.copy(category = category) }
        search(query, category)
    }

    private fun search(query: String, category: SearchCategory, debounce: Boolean = false) {
        job?.cancel()
        if (query.isBlank() || category in loadedTabs) {
            _state.update { it.copy(loading = false, failed = false) }
            return
        }
        _state.update { it.copy(loading = true, failed = false) }
        job = viewModelScope.launch {
            if (debounce) delay(320)
            val results = attempt {
                when (category) {
                    SearchCategory.TRACKS -> SearchResults.Tracks(music.searchTracks(query))
                    SearchCategory.PEOPLE -> SearchResults.People(music.searchUsers(query))
                    SearchCategory.ALBUMS -> SearchResults.Albums(music.searchAlbums(query))
                    SearchCategory.PLAYLISTS -> SearchResults.Playlists(music.searchPlaylists(query))
                }
            }
            ensureActive()
            if (results == null) {
                _state.update { it.copy(loading = false, failed = true) }
                return@launch
            }
            loadedTabs += category
            _state.update { it.withResults(results).copy(loading = false) }
        }
    }
}
