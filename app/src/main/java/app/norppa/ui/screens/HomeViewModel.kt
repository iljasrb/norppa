package app.norppa.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.local.NorppaDb
import app.norppa.data.local.TrackEntity
import app.norppa.data.model.Shelf
import app.norppa.data.model.Track
import app.norppa.data.remote.SessionStore
import app.norppa.data.repo.LibraryRepository
import app.norppa.data.repo.MusicRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class HomeUiState(
    val loading: Boolean = true,
    val shelves: List<Shelf> = emptyList(),
    val recents: List<Track> = emptyList(),
    val message: String? = null,
    val signedIn: Boolean = false,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val music: MusicRepository,
    private val library: LibraryRepository,
    private val session: SessionStore,
    private val db: NorppaDb,
) : ViewModel() {

    private val _state = MutableStateFlow(HomeUiState(signedIn = session.accessToken != null))
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    init {
        refresh()
        viewModelScope.launch {
            db.recentlyPlayed().collect { entities ->
                val tracks = withContext(Dispatchers.Default) {
                    entities.mapNotNull { music.decodeCached(it as TrackEntity) }
                }
                _state.update { it.copy(recents = tracks) }
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(loading = it.shelves.isEmpty()) }
            val shelves = mutableListOf<Shelf>()

            // De-dupe inside a shelf only: genre charts legitimately share tracks with "Trending
            // now", and hiding them would empty half the page.
            fun push(key: String, title: String, subtitle: String?, tracks: List<Track>) {
                val fresh = tracks.filter { it.id != 0L }.distinctBy { it.id }
                if (fresh.isNotEmpty()) shelves += Shelf(key, title, subtitle, tracks = fresh)
            }

            val feed = runCatching { music.feed(limit = 30) }.getOrDefault(emptyList())
            push("feed", "For you", "picked by SoundCloud", feed)

            val charts = runCatching { music.charts(limit = 30) }.getOrDefault(emptyList())
            push("charts", "Trending now", null, charts)

            // Without a session there is no "for you", so show a few genre charts instead of one
            // lonely shelf. These are the same endpoint, different `genre` URN.
            for ((key, label, genre) in GENRES) {
                val tracks = runCatching { music.charts(limit = 24, genre = genre) }.getOrDefault(emptyList())
                push(key, label, null, tracks)
            }

            if (session.accessToken != null) {
                val followed = runCatching { music.followingFeed() }.getOrDefault(emptyList())
                push("following", "New from who you follow", null, followed)

                val seed = runCatching { music.randomLikedTrack() }.getOrNull()
                if (seed != null) {
                    val related = runCatching { music.related(seed.id, limit = 20) }.getOrDefault(emptyList())
                    push("because", "Because you liked ${seed.title}", seed.artist, related)
                }
            }

            if (shelves.isEmpty()) {
                _state.update {
                    it.copy(
                        loading = false,
                        shelves = emptyList(),
                        message = "Nothing loaded — check the connection and pull to retry",
                    )
                }
            } else {
                _state.update { it.copy(loading = false, shelves = shelves, message = null) }
            }
            runCatching { music.cacheTracks(shelves.flatMap { it.tracks }) }
        }
    }

    private companion object {
        val GENRES = listOf(
            Triple("electronic", "Electronic", "soundcloud:genres:electronic"),
            Triple("hiphop", "Hip-hop & rap", "soundcloud:genres:hiphoprap"),
            Triple("chill", "Chill", "soundcloud:genres:chill"),
        )
    }

    fun onLike(track: Track) {
        viewModelScope.launch { library.toggleLike(track) }
    }
}
