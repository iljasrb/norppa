package app.norppa.ui.screens

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.repo.ExportProgress
import app.norppa.data.repo.ExportResult
import app.norppa.data.repo.LibraryRepository
import app.norppa.data.repo.OriginalDownloadRepository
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
    private val originals: OriginalDownloadRepository,
    private val playback: PlaybackConnection,
) : ViewModel() {

    /** Original-file exports in flight, keyed by track id; a separate thing from the offline cache. */
    val exports: StateFlow<Map<Long, ExportProgress>> = originals.exports

    /** Whether this track has an original file to download at all. */
    fun hasOriginal(track: Track): Boolean = originals.available(track)

    private val _askForFolder = MutableStateFlow<Track?>(null)

    /**
     * An export has nowhere to go until a folder is picked, and the folder is asked for per download
     * rather than remembered: a file leaves the app's world, so where it lands is the user's choice
     * each time. The screen opens the picker and calls [exportTo].
     */
    val askForFolder: StateFlow<Track?> = _askForFolder.asStateFlow()

    fun consumeFolderRequest() {
        _askForFolder.value = null
    }

    fun exportOriginal(track: Track) {
        if (!originals.available(track)) {
            playback.showMessage("This track has no file to download")
            return
        }
        _askForFolder.value = track
    }

    fun exportTo(folder: Uri, folderName: String?) {
        val track = _askForFolder.value ?: return
        _askForFolder.value = null
        viewModelScope.launch {
            when (val result = originals.export(track, folder)) {
                is ExportResult.Saved -> playback.showMessage(
                    "Exported “${result.name}”" + (folderName?.let { " to $it" } ?: ""),
                )
                ExportResult.Refused -> playback.showMessage("SoundCloud has no file to download for this track")
                ExportResult.Busy -> playback.showMessage("That track is already being exported")
                ExportResult.Failed -> playback.showMessage("Could not save the file — check the folder")
            }
        }
    }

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
