package app.norppa.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.exoplayer.offline.Download
import app.norppa.data.local.NorppaDb
import app.norppa.data.remote.SessionStore
import app.norppa.data.repo.LibraryRepository
import app.norppa.data.repo.MusicRepository
import app.norppa.playback.DownloadRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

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
    val playlistCount: Int = 0,
    val playlistCovers: List<String?> = emptyList(),
    val historyCount: Int = 0,
    val historyCovers: List<String?> = emptyList(),
)

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val library: LibraryRepository,
    private val music: MusicRepository,
    private val session: SessionStore,
    private val downloads: DownloadRepository,
    db: NorppaDb,
) : ViewModel() {

    private val _state = MutableStateFlow(
        LibraryUiState(
            signedIn = session.accessToken != null,
            userId = session.userId.value,
            username = session.username,
            avatarUrl = session.avatarUrl,
        )
    )
    val state: StateFlow<LibraryUiState> = _state.asStateFlow()

    /** Completed offline tracks, for the Downloads card. Polls only while the hub is visible. */
    val downloadsReady: StateFlow<Int> = downloads.downloads()
        .map { list -> list.count { it.state == Download.STATE_COMPLETED } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    init {
        viewModelScope.launch {
            session.loggedIn.collect { signedIn ->
                _state.update {
                    it.copy(
                        signedIn = signedIn,
                        username = session.username,
                        avatarUrl = session.avatarUrl,
                    )
                }
                refresh()
            }
        }
        // The listening history lives on this device, so its card is filled without a network call.
        viewModelScope.launch {
            db.historyCount().collect { count -> _state.update { it.copy(historyCount = count) } }
        }
        viewModelScope.launch {
            db.historyCovers().collect { covers -> _state.update { it.copy(historyCovers = covers) } }
        }
        // Room already keeps likes newest-first; the hub only needs the count and a few covers.
        viewModelScope.launch {
            db.likedTracks().collect { entities ->
                _state.update {
                    it.copy(
                        likedCount = entities.size,
                        likedCovers = entities.take(4).map { entity -> entity.artworkUrl },
                    )
                }
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            if (session.accessToken == null) {
                _state.update { it.copy(playlistCount = 0, playlistCovers = emptyList()) }
                return@launch
            }
            runCatching { library.syncLikes() }
            val playlists = runCatching { library.myPlaylists() }.getOrDefault(emptyList())
            val profile = runCatching { music.me() }.getOrNull()
            _state.update {
                it.copy(
                    playlistCount = playlists.size,
                    // User playlists almost never carry their own cover, so borrow the first
                    // tracks' artwork — the same thing the official app shows for them.
                    playlistCovers = playlists.flatMap { playlist ->
                        listOfNotNull(playlist.artwork_url) +
                            playlist.tracks.orEmpty().mapNotNull { track -> track.artwork_url }
                    }.take(4),
                    username = profile?.username ?: session.username,
                    avatarUrl = profile?.avatar_url ?: session.avatarUrl,
                )
            }
        }
    }

    fun logout(onDone: () -> Unit) {
        viewModelScope.launch {
            library.logout()
            _state.value = LibraryUiState(signedIn = false)
            onDone()
        }
    }
}
