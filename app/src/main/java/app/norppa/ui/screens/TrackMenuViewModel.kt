package app.norppa.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.BlockedArtists
import app.norppa.data.SettingsStore
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.remote.SessionStore
import app.norppa.data.remote.attempt
import app.norppa.data.repo.LibraryRepository
import app.norppa.playback.DownloadRepository
import app.norppa.playback.DownloadStatus
import app.norppa.playback.PlaybackConnection
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The library half of a track's long-press menu: which playlists the account has, filing the track
 * into one of them (or into a new one), and the write actions the player also offers — like,
 * repost, download — asked from the app's root instead of the player's view model, because the menu
 * opens from every list in the app.
 */
@HiltViewModel
class TrackMenuViewModel @Inject constructor(
    private val library: LibraryRepository,
    private val session: SessionStore,
    private val playback: PlaybackConnection,
    private val downloads: DownloadRepository,
    private val blocked: BlockedArtists,
    settings: SettingsStore,
) : ViewModel() {

    private val _playlists = MutableStateFlow<List<Playlist>?>(null)

    /** Null until asked; then the account's playlists, which may be none. */
    val playlists: StateFlow<List<Playlist>?> = _playlists.asStateFlow()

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
                _playlists.value = null
                attempt { library.syncReposts() }
            }
        }
    }

    fun loadPlaylists(refresh: Boolean = false) {
        if (!refresh && _playlists.value != null) return
        viewModelScope.launch {
            _playlists.value = runCatching { library.myPlaylists() }.getOrDefault(emptyList())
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
        viewModelScope.launch { downloads.download(track) }
    }

    fun removeDownload(trackId: Long) = downloads.remove(trackId)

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
