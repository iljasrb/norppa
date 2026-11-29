package app.norppa.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.model.Track
import app.norppa.data.repo.LibraryRepository
import app.norppa.playback.DownloadRepository
import app.norppa.playback.DownloadStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val library: LibraryRepository,
    private val downloads: DownloadRepository,
) : ViewModel() {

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

    fun cancelDownload(trackId: Long) = downloads.remove(trackId)
}
