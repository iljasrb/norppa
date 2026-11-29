package app.norppa.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.repo.LibraryRepository
import app.norppa.playback.DownloadRepository
import app.norppa.playback.DownloadStatus
import app.norppa.playback.PlaybackConnection
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val library: LibraryRepository,
    private val downloads: DownloadRepository,
    private val playback: PlaybackConnection,
) : ViewModel() {

    private val _playlists = MutableStateFlow<List<Playlist>?>(null)
    /** Null until the add-to-playlist dialog asks for the list. */
    val playlists: StateFlow<List<Playlist>?> = _playlists.asStateFlow()

    val likedIds: StateFlow<Set<Long>> = library.likedIds

    /** Per-track download state, so the player's download button can show live progress. */
    val downloadStatuses: StateFlow<Map<Long, DownloadStatus>> = downloads.statuses().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(3_000),
        emptyMap(),
    )

    /** Tracks whose stream is still being resolved (spinner between tap and first byte). */
    val pendingDownloads: StateFlow<Set<Long>> = downloads.pending

    fun toggleLike(track: Track) {
        viewModelScope.launch { library.toggleLike(track) }
    }

    fun download(track: Track) {
        viewModelScope.launch { downloads.download(track) }
    }

    fun removeDownload(trackId: Long) = downloads.remove(trackId)

    fun loadPlaylists(refresh: Boolean = false) {
        if (!refresh && _playlists.value != null) return
        viewModelScope.launch {
            _playlists.value = runCatching { library.myPlaylists() }.getOrDefault(emptyList())
        }
    }

    fun addToPlaylist(playlistId: Long, playlistTitle: String, track: Track) {
        viewModelScope.launch {
            val ok = library.addToPlaylist(playlistId, listOf(track.id))
            if (ok) {
                playback.showMessage("Added to “$playlistTitle”")
                loadPlaylists(refresh = true)
            } else {
                playback.showMessage("Could not add to “$playlistTitle”")
            }
        }
    }

    fun createPlaylistWith(title: String, track: Track) {
        viewModelScope.launch {
            val created = library.createPlaylist(title, listOf(track.id))
            if (created != null) {
                playback.showMessage("Created “${created.title}”")
                loadPlaylists(refresh = true)
            } else {
                playback.showMessage("Could not create the playlist")
            }
        }
    }

    fun cancelDownload(trackId: Long) = downloads.remove(trackId)
}
