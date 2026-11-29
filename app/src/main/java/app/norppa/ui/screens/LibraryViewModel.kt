package app.norppa.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.local.NorppaDb
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.remote.SessionStore
import app.norppa.data.repo.LibraryRepository
import app.norppa.data.repo.MusicRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class LibraryUiState(
    val loading: Boolean = true,
    val liked: List<Track> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val username: String? = null,
    val avatarUrl: String? = null,
    val userId: Long? = null,
    val signedIn: Boolean = false,
)

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val library: LibraryRepository,
    private val music: MusicRepository,
    private val session: SessionStore,
    private val db: NorppaDb,
) : ViewModel() {

    private val _state = MutableStateFlow(
        LibraryUiState(
            username = session.username,
            avatarUrl = session.avatarUrl,
            userId = session.userId.value,
            signedIn = session.accessToken != null,
        )
    )
    val state: StateFlow<LibraryUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            session.loggedIn.collect { signedIn ->
                _state.update { it.copy(signedIn = signedIn) }
                if (signedIn) refresh()
            }
        }
        viewModelScope.launch {
            db.likedTracks().collect { entities ->
                val tracks = entities.mapNotNull { music.decodeCached(it) }
                _state.update { it.copy(liked = tracks) }
            }
        }
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(loading = _state.value.liked.isEmpty() && _state.value.playlists.isEmpty()) }
            if (session.accessToken != null) {
                runCatching { library.syncLikes() }
                val playlists = runCatching { library.myPlaylists() }.getOrDefault(emptyList())
                val profile = runCatching { music.me() }.getOrNull()
                _state.update {
                    it.copy(
                        loading = false,
                        playlists = playlists,
                        username = profile?.username ?: session.username,
                        avatarUrl = profile?.avatar_url ?: session.avatarUrl,
                        userId = profile?.id ?: session.userId.value,
                    )
                }
            } else {
                _state.update { it.copy(loading = false) }
            }
        }
    }

    fun onLike(track: Track) {
        viewModelScope.launch { library.toggleLike(track) }
    }

    fun logout(onDone: () -> Unit) {
        viewModelScope.launch {
            library.logout()
            _state.value = LibraryUiState(loading = false, signedIn = false)
            onDone()
        }
    }
}
