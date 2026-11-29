package app.norppa.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.model.Track
import app.norppa.data.repo.LibraryRepository
import app.norppa.playback.DownloadRepository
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

    val downloadedIds: StateFlow<Set<Long>> = downloads.downloadedIds().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(3_000),
        emptySet(),
    )

    fun toggleLike(track: Track) {
        viewModelScope.launch { library.toggleLike(track) }
    }

    fun download(track: Track) {
        viewModelScope.launch { downloads.download(track) }
    }

    fun removeDownload(trackId: Long) = downloads.remove(trackId)
}
