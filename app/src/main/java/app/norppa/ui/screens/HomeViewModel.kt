package app.norppa.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.BlockedArtists
import app.norppa.data.GoDeeper
import app.norppa.data.model.Track
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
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
    val recommendation: Track? = null,
    val message: String? = null,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val music: MusicRepository,
    private val session: SessionStore,
    private val settings: SettingsStore,
    private val db: NorppaDb,
    private val goDeeper: GoDeeper,
    private val blocked: BlockedArtists,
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

    private val recentTracks = MutableStateFlow<List<Track>>(emptyList())
    private val profile = session.profile.value

    private var refreshJob: Job? = null
    private var failed = false

    init {
        loadHome()
        // Opened without a connection: the shelves come in as soon as there is one.
        viewModelScope.launch {
            network.soundCloud.collect { ready -> if (ready && failed) loadHome() }
        }
        viewModelScope.launch {
            combine(recentTracks, blocked.ids, network.soundCloud) { tracks, ids, _ -> tracks to ids }
                .collectLatest { (tracks, ids) -> updatePick(tracks, ids, rotate = false) }
        }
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

    private suspend fun updatePick(tracks: List<Track>, ids: Set<Long>, rotate: Boolean) {
        val pick = attempt { goDeeper.pick(profile, tracks, ids, rotate) }
        if (session.profile.value == profile) _state.update { it.copy(recommendation = pick) }
    }

    fun refresh() = loadHome(rotate = true)

    private fun loadHome(rotate: Boolean = false) {
        if (refreshJob?.isActive == true) return
        _state.update { it.copy(loading = true, message = null) }
        refreshJob = viewModelScope.launch {
            val rotation = if (rotate) launch {
                updatePick(recentTracks.value, blocked.ids.value, rotate = true)
            } else null
            val selections = attempt { music.homeSelections() }.orEmpty()
            rotation?.join()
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
                    // The server's "Recently played" lists the pages that were opened, people among them.
                    // This shelf keeps the music.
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
        // The server's list only holds plays it saw itself, so this phone's history is merged in: one row per track, at
        // the later of its plays.
        val recents = if (useDevice) localRecents else (serverRecents + localRecents)
            .sortedByDescending { it.playedAt }
            .distinctBy { it.track.id }
        recentTracks.value = recents.take(RECENTS).map { it.track }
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
                    tracks = recentTracks.value,
                ),
            )
        }
        _state.update {
            it.copy(
                loading = loading,
                shelves = shelves,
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
