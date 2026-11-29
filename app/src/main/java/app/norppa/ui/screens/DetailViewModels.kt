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

data class PlaylistUiState(
    val loading: Boolean = true,
    val playlist: Playlist? = null,
    val tracks: List<Track> = emptyList(),
)

@HiltViewModel
class PlaylistViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val music: MusicRepository,
) : ViewModel() {

    // Urns carry ':' and the nav route may hand them back percent-encoded.
    private val playlistKey: String = savedStateHandle.get<String>("playlistKey").orEmpty()
        .let { if (it.contains('%')) runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) else it }
    private val _state = MutableStateFlow(PlaylistUiState())
    val state: StateFlow<PlaylistUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val playlist = music.playlist(playlistKey)
            val tracks = playlist?.tracks.orEmpty()
            _state.value = PlaylistUiState(loading = false, playlist = playlist, tracks = tracks)
            music.cacheTracks(tracks)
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

    fun toggleFollow() {
        val current = _state.value
        val user = current.user ?: return
        viewModelScope.launch {
            val target = !current.following
            val ok = library.follow(user.id, target)
            if (ok) _state.update { it.copy(following = target) }
        }
    }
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
