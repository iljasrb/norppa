package app.norppa.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.local.NorppaDb
import app.norppa.data.model.Shelf
import app.norppa.data.model.Track
import app.norppa.data.remote.SessionStore
import app.norppa.data.SettingsStore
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
    val message: String? = null,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val music: MusicRepository,
    private val session: SessionStore,
    private val settings: SettingsStore,
    private val db: NorppaDb,
) : ViewModel() {

    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    private var serverShelves: List<Shelf> = emptyList()
    private var localRecents: List<Track> = emptyList()

    /**
     * Room emits its (still empty) recents as soon as the screen subscribes, which used to end the
     * loading state and print "nothing loaded" before the first request had even answered. The
     * screen stays in its loading state until a fetch has actually finished.
     */
    private var fetchedOnce = false

    init {
        refresh()
        viewModelScope.launch {
            db.recentlyPlayed().collect { entities ->
                localRecents = withContext(Dispatchers.Default) {
                    entities.mapNotNull { music.decodeCached(it) }
                }
                rebuild()
            }
        }
        // Turning the switch on Home's recents shelf should not need a reload.
        viewModelScope.launch { settings.deviceRecents.collect { rebuild() } }
    }

    fun refresh() {
        viewModelScope.launch {
            // Always flag loading so the pull-to-refresh indicator spins; the full-screen
            // spinner stays gated on the shelf list being empty, so content never flashes away.
            _state.update { it.copy(loading = true) }
            val selections = runCatching { music.homeSelections() }.getOrDefault(emptyList())
            serverShelves = selections
                .filter { selection -> keep(selection.urn) }
                .mapNotNull { selection ->
                    val items = selection.items?.collection.orEmpty()
                    val playlists = items.filterNot { it.isUser }
                        .filter { it.id != 0L || !it.urn.isNullOrEmpty() }
                        .map { it.asPlaylist() }
                        .distinctBy { it.routeKey }
                    val artists = items.filter { it.isUser }.filter { it.id != 0L }
                        .map { it.asUser() }
                        .distinctBy { it.id }
                    if (playlists.isEmpty() && artists.isEmpty()) {
                        null
                    } else {
                        Shelf(
                            key = selection.urn,
                            title = selection.title,
                            subtitle = selection.social_proof ?: selection.description,
                            playlists = playlists,
                            artists = artists,
                        )
                    }
                }
            fetchedOnce = true
            rebuild()
        }
    }

    /**
     * SoundCloud's home is a single feed; guests get only the four public selections, signed-in users
     * get the personalised ones. Two of the eleven are not wanted here (editorial by genre and
     * "Buzzing"), so the rest are matched by urn.
     */
    private fun keep(urn: String): Boolean {
        if (session.accessToken == null) return true
        return KEPT.any { urn.startsWith(it) }
    }

    /** Rebuild the shelf list from the server feed plus whichever recents source is selected. */
    private fun rebuild() {
        val useDevice = settings.deviceRecents.value
        val shelves = serverShelves
            .filterNot { useDevice && it.key.startsWith(URN_RECENTS) }
            .sortedBy { shelf -> SHELF_ORDER.indexOfFirst { shelf.key.startsWith(it) }.let { if (it < 0) SHELF_ORDER.size else it } }
            .toMutableList()
        if (useDevice && localRecents.isNotEmpty()) {
            shelves.add(
                0,
                Shelf(key = "device-recents", title = "Recently played", tracks = localRecents.take(20)),
            )
        }
        _state.update {
            it.copy(
                loading = !fetchedOnce,
                shelves = shelves,
                message = if (fetchedOnce && shelves.isEmpty()) {
                    "Nothing loaded — check the connection and try again"
                } else {
                    null
                },
            )
        }
    }

}

private const val URN_RECENTS = "soundcloud:selections:recently-played"

/** The sections of SoundCloud's home this app keeps, in the order the server sends them. */
private val KEPT = listOf(
    "soundcloud:selections:personalized-tracks",   // "More of what you like"
    URN_RECENTS,                                   // "Recently Played"
    "soundcloud:selections:made-for-you",          // "Made for you": Daily Drops, Weekly Wave
    "soundcloud:selections:your-moods",            // "Mixed for <you>": Your Mix 1…10
    "soundcloud:selections:personalized-albums",   // "Albums for you"
    "soundcloud:selections:friends-of-friends",    // "New crew, suggested for you"
    "soundcloud:selections:liked-by-",             // "Liked By": <user>'s Picks
    "soundcloud:selections:artist-stations",       // "Discover with Stations"
)

/**
 * Display order of the home shelves: recents first, then the mixes ("Mixed for you", "Made for
 * you"), then everything else in the order the server sends it.
 */
private val SHELF_ORDER = listOf(
    URN_RECENTS,                                   // "Recently Played"
    "soundcloud:selections:your-moods",            // "Mixed for <you>": Your Mix 1…10
    "soundcloud:selections:made-for-you",          // "Made for you": Daily Drops, Weekly Wave
    "soundcloud:selections:personalized-tracks",   // "More of what you like"
    "soundcloud:selections:personalized-albums",   // "Albums for you"
    "soundcloud:selections:friends-of-friends",    // "New crew, suggested for you"
    "soundcloud:selections:liked-by-",             // "Liked By": <user>'s Picks
    "soundcloud:selections:artist-stations",       // "Discover with Stations"
)
