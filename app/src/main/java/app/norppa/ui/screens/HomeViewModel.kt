package app.norppa.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.LastPlayed
import app.norppa.data.LastPlayedStore
import app.norppa.data.SettingsStore
import app.norppa.data.local.NorppaDb
import app.norppa.data.model.Shelf
import app.norppa.data.remote.NetworkMonitor
import app.norppa.data.remote.SessionStore
import app.norppa.data.remote.attempt
import app.norppa.data.repo.MusicRepository
import app.norppa.data.repo.PlayedTrack
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class HomeUiState(
    val loading: Boolean = true,
    val shelves: List<Shelf> = emptyList(),
    val lastPlayed: LastPlayed? = null,
    val message: String? = null,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val music: MusicRepository,
    private val session: SessionStore,
    private val settings: SettingsStore,
    private val db: NorppaDb,
    private val lastPlayed: LastPlayedStore,
    private val network: NetworkMonitor,
) : ViewModel() {

    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    private var serverShelves: List<Shelf> = emptyList()
    private var localRecents: List<PlayedTrack> = emptyList()

    /**
     * What the account played, as the server has it, for when "Local history" is off.
     *
     * The feed's own "Recently Played" selection cannot serve this: it lists the profiles that were
     * opened rather than the tracks that were played, so a shelf built from it shows faces.
     */
    private var serverRecents: List<PlayedTrack> = emptyList()

    private var refreshJob: Job? = null
    private var failed = false

    init {
        refresh()
        // Opened without a connection: the shelves come in as soon as there is one.
        viewModelScope.launch {
            network.soundCloud.collect { ready -> if (ready && failed) refresh() }
        }
        viewModelScope.launch { lastPlayed.last.collect { rebuild() } }
        viewModelScope.launch {
            db.recentHistory(RECENTS).collect { rows ->
                localRecents = withContext(Dispatchers.Default) {
                    rows.mapNotNull { row ->
                        music.decodeCached(row.track)?.let { PlayedTrack(it, row.playedAt) }
                    }
                }
                rebuild()
            }
        }
        // Turning the switch on Home's recents shelf should not need a reload; switching to the
        // server's history does need a fetch, because it is the one source not kept on the device.
        viewModelScope.launch {
            settings.deviceRecents.collect { useDevice ->
                rebuild()
                if (!useDevice) loadServerRecents()
            }
        }
    }

    fun refresh() {
        if (refreshJob?.isActive == true) return
        _state.update { it.copy(loading = true, message = null) }
        refreshJob = viewModelScope.launch {
            val selections = attempt { music.homeSelections() }.orEmpty()
            failed = selections.isEmpty()
            // A refresh that got nothing keeps the shelves that are already there.
            if (failed) {
                rebuild(loading = false)
                return@launch
            }
            serverShelves = selections
                .filter { selection -> keep(selection.urn) }
                .mapNotNull { selection ->
                    val items = selection.items?.collection.orEmpty()
                    val playlists = items.filterNot { it.isUser }
                        .filter { it.id != 0L || !it.urn.isNullOrEmpty() }
                        .map { it.asPlaylist() }
                        .distinctBy { it.routeKey }
                    // The server's "Recently played" is an activity list, not a play list: it records the
                    // pages that were opened, so it holds the listener's own profile and other people's
                    // next to the tracks. A person is not a play, and a card of one on a music shelf says
                    // nothing about what was played — so this shelf keeps only the music.
                    val recents = selection.urn.startsWith(URN_RECENTS)
                    val artists = if (recents) {
                        emptyList()
                    } else {
                        items.filter { it.isUser }.filter { it.id != 0L }
                            .map { it.asUser() }
                            .distinctBy { it.id }
                    }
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
            if (!settings.deviceRecents.value) loadServerRecents()
            rebuild(loading = false)
        }
    }

    /** The account's own listening history, for the shelf that reads it when local history is off. */
    private fun loadServerRecents() {
        if (session.accessToken == null) return
        viewModelScope.launch {
            val played = music.serverRecentTracks()
            ensureActive()
            if (played != serverRecents) {
                serverRecents = played
                rebuild()
            }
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
    private fun rebuild(loading: Boolean = _state.value.loading) {
        val useDevice = settings.deviceRecents.value
        // The server's own list only holds plays it saw itself: it answers a client's report with 204
        // and keeps nothing, so a play from this app is in this phone's history and nowhere else. The
        // shelf merges the two, one row per track at the later of its plays, so a track played here
        // appears at the top whether or not the server heard about it.
        val recents = if (useDevice) localRecents else (serverRecents + localRecents)
            .sortedByDescending { it.playedAt }
            .distinctBy { it.track.id }
        val shelves = serverShelves
            .filterNot { it.key.startsWith(URN_RECENTS) }
            .sortedBy { shelf -> SHELF_ORDER.indexOfFirst { shelf.key.startsWith(it) }.let { if (it < 0) SHELF_ORDER.size else it } }
            .toMutableList()
        if (recents.isNotEmpty()) {
            shelves.add(
                0,
                Shelf(
                    key = if (useDevice) "device-recents" else "server-recents",
                    title = "Recently played",
                    tracks = recents.take(RECENTS).map { it.track },
                ),
            )
        }
        _state.update {
            it.copy(
                loading = loading,
                shelves = shelves,
                lastPlayed = latest(recents.firstOrNull()),
                message = if (!loading && shelves.isEmpty()) {
                    when {
                        !network.online.value -> "You’re offline."
                        network.heldBack -> "SoundCloud is limiting requests. Home will load by itself."
                        else -> "Couldn’t load Home."
                    }
                } else {
                    null
                },
            )
        }
    }

    /**
     * What was played last here, unless something was played elsewhere since, or before the app
     * started to remember what a track was played from.
     */
    private fun latest(recent: PlayedTrack?): LastPlayed? {
        val here = lastPlayed.last.value
        if (recent == null || here != null && (recent.playedAt <= here.at || recent.track.id == here.track.id)) return here
        return LastPlayed(recent.track, at = recent.playedAt)
    }
}

private const val RECENTS = 20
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
