package app.norppa.ui.screens

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.exoplayer.offline.Download
import app.norppa.data.local.NorppaDb
import app.norppa.data.model.Comment
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.model.User
import app.norppa.data.repo.LibraryRepository
import app.norppa.data.repo.MusicRepository
import app.norppa.data.remote.SessionStore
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
import java.nio.charset.StandardCharsets
import javax.inject.Inject

data class PlaylistUiState(
    val loading: Boolean = true,
    val playlist: Playlist? = null,
    val tracks: List<Track> = emptyList(),
    val owned: Boolean = false,
    val busy: Boolean = false,
    val failed: Boolean = false,
    /** The playlist no longer exists on the server; the screen should go back. */
    val deleted: Boolean = false,
)

@HiltViewModel
class PlaylistViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val music: MusicRepository,
    private val library: LibraryRepository,
    private val session: SessionStore,
) : ViewModel() {

    // Urns carry ':' and the nav route may hand them back percent-encoded.
    private val playlistKey: String = savedStateHandle.get<String>("playlistKey").orEmpty()
        .let { key ->
            if ('%' !in key) return@let key
            runCatching { java.net.URLDecoder.decode(key, StandardCharsets.UTF_8) }.getOrDefault(key)
        }
    private val _state = MutableStateFlow(PlaylistUiState())
    val state: StateFlow<PlaylistUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val playlist = music.playlist(playlistKey)
            val tracks = playlist?.tracks.orEmpty()
            _state.value = PlaylistUiState(
                loading = false,
                playlist = playlist,
                tracks = tracks,
                // Only your own playlists accept edits; system mixes and someone else's are read-only.
                owned = playlist != null && playlist.user?.id == session.userId.value,
            )
            music.cacheTracks(tracks)
        }
    }

    fun rename(title: String) = write {
        library.updatePlaylist(playlistId, title = title)
            .also { ok -> if (ok) _state.update { it.copy(playlist = it.playlist?.copy(title = title.trim())) } }
    }

    fun setPrivate(isPrivate: Boolean) = write {
        library.updatePlaylist(playlistId, isPrivate = isPrivate)
            .also { ok ->
                if (ok) {
                    _state.update {
                        it.copy(playlist = it.playlist?.copy(sharing = if (isPrivate) "private" else "public"))
                    }
                }
            }
    }

    fun delete() = write {
        library.deletePlaylist(playlistId)
            .also { ok -> if (ok) _state.update { it.copy(deleted = true) } }
    }

    /** Optimistic: the row disappears at once and comes back if the write is refused. */
    fun removeTrack(track: Track) = write {
        val before = _state.value.tracks
        _state.update { it.copy(tracks = before.filter { t -> t.id != track.id }) }
        library.removeFromPlaylist(playlistId, track.id).also { ok ->
            if (!ok) _state.update { it.copy(tracks = before) }
        }
    }

    fun dismissFailure() = _state.update { it.copy(failed = false) }

    private val playlistId: Long get() = _state.value.playlist?.id ?: 0L

    /** Runs one edit, tracking the busy flag and reporting a refusal through [PlaylistUiState.failed]. */
    private fun write(block: suspend () -> Boolean) {
        if (_state.value.busy || playlistId == 0L) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            val ok = runCatching { block() }.getOrDefault(false)
            _state.update { it.copy(busy = false, failed = it.failed || !ok) }
        }
    }
}

data class ArtistUiState(
    val loading: Boolean = true,
    val user: User? = null,
    val topTracks: List<Track> = emptyList(),
    val latest: List<Track> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val following: Boolean = false,
    /** A follow the server refused, shown once by the screen. */
    val message: String? = null,
)

@HiltViewModel
class ArtistViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val music: MusicRepository,
    private val library: LibraryRepository,
) : ViewModel() {

    private val userId: Long = savedStateHandle.get<String>("artistId")?.toLongOrNull() ?: 0L
    private val _state = MutableStateFlow(ArtistUiState())
    val state: StateFlow<ArtistUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val user = music.user(userId)
            val top = music.userTopTracks(userId)
            val latest = music.userTracks(userId, limit = 30)
            val playlists = music.userPlaylists(userId)
            val followings = runCatching { music.followings() }.getOrDefault(emptyList())
            _state.value = ArtistUiState(
                loading = false,
                user = user,
                topTracks = top,
                latest = latest,
                playlists = playlists,
                following = followings.any { it.id == userId },
            )
        }
    }

    /** One write at a time; a second tap while the first is in flight would fight it. */
    private var writing = false

    /**
     * Optimistic, like a like: the label and the count flip on the tap, because the write may have
     * to wait for the WebView bridge to become usable — seconds, on the first write after a launch —
     * and a button that sits grey for that long reads as broken. A refusal puts both back and says
     * why.
     */
    fun toggleFollow() {
        val current = _state.value
        val user = current.user ?: return
        if (writing) return
        val target = !current.following
        val before = user.followers_count
        writing = true
        _state.update {
            it.copy(
                following = target,
                // The number above the button is the artist's follower count, so it moves with the
                // follow instead of waiting for a reload.
                user = it.user?.copy(
                    followers_count = (before + if (target) 1 else -1).coerceAtLeast(0L),
                ),
            )
        }
        viewModelScope.launch {
            val ok = runCatching { library.follow(user.id, target) }.getOrDefault(false)
            writing = false
            if (!ok) {
                _state.update {
                    it.copy(
                        following = !target,
                        user = it.user?.copy(followers_count = before),
                        message = "SoundCloud refused that — try again in a moment",
                    )
                }
            }
        }
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }
}

data class FeedUiState(
    val loading: Boolean = true,
    val tracks: List<Track> = emptyList(),
    val empty: Boolean = false,
)

@HiltViewModel
class FeedViewModel @Inject constructor(
    private val music: MusicRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(FeedUiState())
    val state: StateFlow<FeedUiState> = _state.asStateFlow()

    init {
        refresh(force = false)
    }

    /** [force] is the refresh button; opening the tab again reuses a recent answer. */
    fun refresh(force: Boolean = true) {
        viewModelScope.launch {
            _state.update { it.copy(loading = it.tracks.isEmpty()) }
            val tracks = runCatching { music.followingFeed(force) }.getOrDefault(emptyList())
            _state.value = FeedUiState(loading = false, tracks = tracks, empty = tracks.isEmpty())
            runCatching { music.cacheTracks(tracks) }
        }
    }
}

data class CommentsUiState(
    val loading: Boolean = true,
    val comments: List<Comment> = emptyList(),
)

@HiltViewModel
class CommentsViewModel @Inject constructor(
    private val music: MusicRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(CommentsUiState())
    val state: StateFlow<CommentsUiState> = _state.asStateFlow()

    /** The track the current list belongs to; a track with no comments still must not re-ask. */
    private var loadedFor = 0L

    fun load(trackId: Long) {
        if (trackId == loadedFor) return
        loadedFor = trackId
        viewModelScope.launch {
            val comments = music.comments(trackId)
            _state.value = CommentsUiState(loading = false, comments = comments)
        }
    }
}

data class DownloadItem(val download: Download, val track: Track?)

data class DownloadsUiState(
    val items: List<DownloadItem> = emptyList(),
)

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val downloads: DownloadRepository,
    private val music: MusicRepository,
    private val db: NorppaDb,
) : ViewModel() {

    val state: StateFlow<DownloadsUiState> = downloads.downloads()
        .map { list ->
            DownloadsUiState(
                list.map { download ->
                    // Requests created before the metadata blob existed (or by an older build) have
                    // no track JSON in them; fall back to the local track cache by id.
                    val track = downloads.trackOf(download)
                        ?: download.request.id.toLongOrNull()
                            ?.let { db.track(it) }
                            ?.let { music.decodeCached(it) }
                    DownloadItem(download, track)
                }
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DownloadsUiState())

    fun remove(trackId: Long) = downloads.remove(trackId)
}
