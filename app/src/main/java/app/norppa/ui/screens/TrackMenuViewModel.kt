package app.norppa.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.repo.LibraryRepository
import app.norppa.playback.PlaybackConnection
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The library half of a track's long-press menu: which playlists the account has, and filing the track
 * into one of them (or into a new one).
 *
 * The menu is opened from every list in the app, so it cannot borrow the player's view model to ask
 * this; it is the same pair of questions, asked from the app's root instead.
 */
@HiltViewModel
class TrackMenuViewModel @Inject constructor(
    private val library: LibraryRepository,
    private val playback: PlaybackConnection,
) : ViewModel() {

    private val _playlists = MutableStateFlow<List<Playlist>?>(null)

    /** Null until asked; then the account's playlists, which may be none. */
    val playlists: StateFlow<List<Playlist>?> = _playlists.asStateFlow()

    fun loadPlaylists(refresh: Boolean = false) {
        if (!refresh && _playlists.value != null) return
        viewModelScope.launch {
            _playlists.value = runCatching { library.myPlaylists() }.getOrDefault(emptyList())
        }
    }

    fun addToPlaylist(playlist: Playlist, track: Track) {
        viewModelScope.launch {
            val ok = library.addToPlaylist(playlist.id, listOf(track.id))
            playback.showMessage(
                if (ok) {
                    "Added “${track.title}” to “${playlist.title}”"
                } else {
                    "Could not add “${track.title}” to “${playlist.title}”"
                },
            )
            if (ok) loadPlaylists(refresh = true)
        }
    }

    fun createPlaylistWith(title: String, track: Track) {
        viewModelScope.launch {
            val created = library.createPlaylist(title, listOf(track.id))
            playback.showMessage(
                if (created != null) {
                    "Created “${created.title}” with “${track.title}”"
                } else {
                    "Could not create the playlist"
                },
            )
            if (created != null) loadPlaylists(refresh = true)
        }
    }
}
