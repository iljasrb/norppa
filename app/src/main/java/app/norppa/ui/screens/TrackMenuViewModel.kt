package app.norppa.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.BlockedArtists
import app.norppa.data.SettingsStore
import app.norppa.data.model.Track
import app.norppa.data.remote.SessionStore
import app.norppa.data.remote.attempt
import app.norppa.data.repo.LibraryRepository
import app.norppa.playback.DownloadRepository
import app.norppa.playback.DownloadStatus
import app.norppa.playback.PlaybackConnection
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Track actions shared by the app's long-press menus. */
@HiltViewModel
class TrackMenuViewModel @Inject constructor(
    private val library: LibraryRepository,
    private val session: SessionStore,
    private val playback: PlaybackConnection,
    private val downloads: DownloadRepository,
    private val blocked: BlockedArtists,
    settings: SettingsStore,
) : ViewModel() {


    /** Liked and reposted ids, so the menu can word its actions ("Like" vs "Remove like"). */
    val likedIds: StateFlow<Set<Long>> = library.likedIds
    val repostedIds: StateFlow<Set<Long>> = library.repostedIds

    /** Per-track download state for the menu's download action. */
    val downloadStatuses: StateFlow<Map<Long, DownloadStatus>> = downloads.statuses().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(3_000),
        emptyMap(),
    )

    init {
        // This outlives the pages, and with them a change of account.
        viewModelScope.launch {
            session.profile.collectLatest {
                attempt { library.syncReposts() }
            }
        }
    }

    /** The bar and the player take the colours of the cover. */
    val coverColour: StateFlow<Boolean> = settings.coverColour

    val blockedIds: StateFlow<Set<Long>> = blocked.ids

    /** Keeps the artist of [track] out of what the app picks by itself, or lets them back in. */
    fun toggleBlocked(track: Track) {
        val artist = track.user ?: return
        viewModelScope.launch {
            if (artist.id in blocked.ids.value) {
                blocked.unblock(artist.id)
                playback.showMessage("${artist.username} may play again")
            } else {
                blocked.block(artist)
                playback.showMessage("${artist.username} is left out of stations, autoplay and mixes")
            }
        }
    }

    fun toggleLike(track: Track) {
        viewModelScope.launch { library.toggleLike(track) }
    }

    /**
     * Repost, or take the repost back. The menu sits over a list, where the app-wide snackbar is
     * visible — unlike inside the player sheet, which carries its own note.
     */
    fun toggleRepost(track: Track) {
        viewModelScope.launch {
            val adding = track.id !in library.repostedIds.value
            val ok = runCatching { library.setTrackReposted(track, adding) }.getOrDefault(false)
            playback.showMessage(
                when {
                    ok && adding -> "Reposted to your profile"
                    ok -> "Repost removed"
                    adding -> "Could not repost this track"
                    else -> "Could not remove the repost"
                },
            )
        }
    }

    fun download(track: Track) {
        viewModelScope.launch {
            if (!downloads.download(track)) playback.showMessage("Couldn’t save this track for offline playback")
        }
    }

    fun removeDownload(trackId: Long) = downloads.remove(trackId)
}
