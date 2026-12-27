package app.norppa.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.exoplayer.offline.Download
import app.norppa.data.Accounts
import app.norppa.data.local.NorppaDb
import app.norppa.data.remote.SessionStore
import app.norppa.data.remote.Sessions
import app.norppa.data.remote.attempt
import app.norppa.data.repo.LibraryRepository
import app.norppa.data.repo.MusicRepository
import app.norppa.data.stats.Activity
import app.norppa.data.stats.SmartMix
import app.norppa.data.stats.StatsRange
import app.norppa.playback.DownloadRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Library hub: who you are signed in as, and how much sits behind each card.
 *
 * The tracks themselves are deliberately not loaded here. Liked tracks and Playlists each own a
 * screen and a view model, so opening the Library tab is one cheap page instead of a full like-list
 * download — and the two lists can be laid out and sorted independently.
 */
data class LibraryUiState(
    val signedIn: Boolean = false,
    /** The signed-in account's id, so the header can open its profile page. */
    val userId: Long? = null,
    val username: String? = null,
    val avatarUrl: String? = null,
    val likedCount: Int = 0,
    val likedCovers: List<String?> = emptyList(),
    /** Null until the list has been read once. */
    val playlistCount: Int? = null,
    val refreshing: Boolean = false,
    val playlistCovers: List<String?> = emptyList(),
    val historyCount: Int = 0,
    val historyCovers: List<String?> = emptyList(),
    val week: Activity? = null,
    val followingCount: Int? = null,
    val followingCovers: List<String?> = emptyList(),
)

/** A smart mix that has something in it. */
data class ShownMix(val mix: SmartMix, val tracks: Int, val covers: List<String?>)

@HiltViewModel
class LibraryViewModel @Inject constructor(
    device: app.norppa.data.repo.DevicePlaylists,
    private val library: LibraryRepository,
    private val music: MusicRepository,
    private val session: SessionStore,
    private val accounts: Accounts,
    private val downloads: DownloadRepository,
    private val db: NorppaDb,
) : ViewModel() {

    val devicePlaylists = device.playlists
    private val _state = MutableStateFlow(
        LibraryUiState(
            signedIn = session.accessToken != null,
            userId = session.userId,
            username = session.sessions.value.active?.username,
            avatarUrl = session.sessions.value.active?.avatarUrl,
        )
    )
    val state: StateFlow<LibraryUiState> = _state.asStateFlow()

    /** One entry per finished download, with its cover when it has one. */
    val downloadCovers: StateFlow<List<String?>> = downloads.downloads()
        .map { list ->
            list.filter { it.state == Download.STATE_COMPLETED }.mapNotNull { it.request.id.toLongOrNull() }
        }
        .distinctUntilChanged()
        .map { ids ->
            val covers = ids.take(4).map { db.track(it)?.artworkUrl }
            covers + List(ids.size - covers.size) { null }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val mixes: StateFlow<List<ShownMix>> = combine(
        SmartMix.entries.map { mix ->
            mix.rows(db).map { rows -> ShownMix(mix, rows.size, rows.take(4).map { it.artworkUrl }) }
        },
    ) { shown -> shown.filter { it.tracks > 0 } }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        viewModelScope.launch {
            // Eight days always hold the current week, whichever day it starts on.
            db.plays(since = System.currentTimeMillis() - 8 * 24 * 60 * 60_000L).distinctUntilChanged().conflate().collect { plays ->
                val week = withContext(Dispatchers.Default) { listeningStats(plays).activity(StatsRange.WEEK) }
                _state.update { it.copy(week = week) }
            }
        }
        viewModelScope.launch {
            session.sessions.map { it.active }.collect { account ->
                _state.update {
                    it.copy(
                        signedIn = account != null,
                        userId = account?.id,
                        username = account?.username,
                        avatarUrl = account?.avatarUrl,
                    )
                }
            }
        }
        viewModelScope.launch {
            // Once: another account gets a Library of its own.
            sync(force = false)
        }
        // The listening history lives on this device, so its card is filled without a network call.
        viewModelScope.launch {
            db.historyCount().collect { count -> _state.update { it.copy(historyCount = count) } }
        }
        viewModelScope.launch {
            db.historyCovers().collect { covers -> _state.update { it.copy(historyCovers = covers) } }
        }
        viewModelScope.launch {
            db.likedCount().collect { count -> _state.update { it.copy(likedCount = count) } }
        }
        viewModelScope.launch {
            db.likedCovers().collect { covers -> _state.update { it.copy(likedCovers = covers) } }
        }
    }

    fun refresh() {
        if (_state.value.refreshing) return
        _state.update { it.copy(refreshing = true) }
        viewModelScope.launch {
            sync(force = true)
            _state.update { it.copy(refreshing = false) }
        }
    }

    /** The three answers do not depend on each other, and each is shown as it arrives. */
    private suspend fun sync(force: Boolean) = coroutineScope {
        if (session.accessToken == null) {
            _state.update { it.copy(playlistCount = 0, playlistCovers = emptyList()) }
            return@coroutineScope
        }
        launch { attempt { library.syncLikes(force) } }
        launch {
            val followings = attempt { music.followings() }.orEmpty()
            _state.update {
                it.copy(followingCount = followings.size, followingCovers = followings.take(4).map { user -> user.avatar_url })
            }
        }
        launch {
            attempt { music.me() }
        }
        launch {
            val playlists = attempt { library.myPlaylists(force) }
            _state.update {
                // A list that could not be read says nothing about the one already shown.
                if (playlists == null) return@update it.copy(playlistCount = it.playlistCount ?: 0)
                it.copy(
                    playlistCount = playlists.size,
                    // User playlists almost never carry their own cover, so borrow the first
                    // tracks' artwork — the same thing the official app shows for them.
                    playlistCovers = playlists.flatMap { playlist ->
                        listOfNotNull(playlist.artwork_url) +
                            playlist.tracks.orEmpty().mapNotNull { track -> track.artwork_url }
                    }.take(4),
                )
            }
        }
    }

    val sessions: StateFlow<Sessions> = session.sessions

    fun switchTo(profile: Long) = accounts.switchTo(profile)

    /** [onNobody] when that was the last account. */
    fun signOut(profile: Long, erase: Boolean, onNobody: () -> Unit) {
        val left = accounts.signOut(profile, erase)
        viewModelScope.launch {
            left.join()
            if (sessions.value.accounts.isEmpty()) onNobody()
        }
    }
}
