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
import app.norppa.data.repo.CommentRepository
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
import java.time.Instant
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
            _state.value = FeedUiState(loading = false, tracks = tracks)
            runCatching { music.cacheTracks(tracks) }
        }
    }
}

data class CommentsUiState(
    val trackId: Long = 0L,
    val loading: Boolean = true,
    val comments: List<Comment> = emptyList(),
    /** Server-side total for the track; comments are paged, so the list length is only a window. */
    val total: Long = 0L,
    val hasMore: Boolean = false,
    val loadingMore: Boolean = false,
    /** The list could not be read; saying "no comments yet" instead would be a lie. */
    val failed: Boolean = false,
    val draft: String = "",
    /** Username a reply is addressed to, or null for a plain comment. */
    val replyTo: String? = null,
    val posting: Boolean = false,
    /** Signed-in user; the composer is hidden and delete is offered only on their own comments. */
    val myUserId: Long? = null,
    val message: String? = null,
) {
    val canPost: Boolean get() = myUserId != null
}

@HiltViewModel
class CommentsViewModel @Inject constructor(
    private val comments: CommentRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(CommentsUiState())
    val state: StateFlow<CommentsUiState> = _state.asStateFlow()

    /** The track the current list belongs to, and when it was pulled, so reopening is cheap. */
    private var loadedFor = 0L
    private var loadedAt = 0L

    /** Where the next page starts, kept outside the UI state because only loads use it. */
    private var cursor: String? = null

    /**
     * Opens the list for [trackId]. A different track, or the same one after a minute, refetches:
     * other people comment too, and a cached list would silently hide them for the whole session.
     */
    fun load(trackId: Long, total: Long) {
        val fresh = trackId == loadedFor && System.currentTimeMillis() - loadedAt < REFRESH_AFTER_MS
        if (fresh) {
            _state.update { it.copy(trackId = trackId, total = maxOf(it.total, total)) }
            return
        }
        loadedFor = trackId
        loadedAt = System.currentTimeMillis()
        cursor = null
        _state.value = CommentsUiState(
            trackId = trackId,
            loading = true,
            total = total,
            myUserId = comments.myUserId,
        )
        viewModelScope.launch {
            val page = comments.page(trackId)
            cursor = page.cursor
            _state.update { current ->
                // Keep a comment the user posted while this page was in flight; the server list
                // below predates it and would otherwise make their own post vanish.
                val posted = current.comments.filter { it.id < 0L }
                current.copy(
                    loading = false,
                    failed = page.failed,
                    comments = posted + page.comments,
                    total = maxOf(current.total, (posted.size + page.comments.size).toLong()),
                    hasMore = page.hasMore,
                    myUserId = comments.myUserId,
                )
            }
        }
    }

    fun loadMore() {
        val current = _state.value
        val after = cursor
        if (current.loadingMore || after == null || current.trackId == 0L) return
        _state.update { it.copy(loadingMore = true) }
        viewModelScope.launch {
            val page = comments.page(current.trackId, after = after)
            if (page.cursor != null) cursor = page.cursor
            _state.update {
                it.copy(
                    loadingMore = false,
                    // A page that comes back empty twice would keep asking; stop instead.
                    hasMore = page.hasMore && page.comments.isNotEmpty(),
                    comments = it.comments + page.comments,
                )
            }
        }
    }

    fun setDraft(text: String) = _state.update { it.copy(draft = text.take(MAX_BODY)) }

    /**
     * Reply as the web player does it: address [username] in the body, since there is no parent.
     * Anything already typed stays behind the mention rather than being thrown away.
     */
    fun startReply(username: String?) {
        val prefix = comments.replyPrefix(username ?: return)
        _state.update {
            val rest = it.draft.removePrefix(prefix)
            it.copy(draft = prefix + rest, replyTo = username)
        }
    }

    fun cancelReply() = _state.update {
        val prefix = comments.replyPrefix(it.replyTo)
        it.copy(draft = it.draft.removePrefix(prefix), replyTo = null)
    }

    /**
     * Posts the draft at [atMs] (the playhead when the send button was pressed) and shows the
     * comment immediately under a temporary negative id — the server copy replaces it in place, and
     * a refusal removes it again with an explanation, so nothing starts looking posted when it is not.
     */
    fun post(atMs: Long?) {
        val current = _state.value
        val body = current.draft.trim()
        if (body.isEmpty() || current.posting || current.trackId == 0L) return
        val tempId = nextTempId--
        val optimistic = Comment(
            id = tempId,
            body = body,
            // Stamped now so the row reads "now" while it is in flight, like any other comment.
            created_at = Instant.now().toString(),
            timestamp = atMs?.takeIf { it > 0L },
            user = User(id = comments.myUserId ?: 0L, username = "you"),
        )
        _state.update {
            it.copy(
                posting = true,
                draft = "",
                replyTo = null,
                comments = listOf(optimistic) + it.comments,
                total = it.total + 1,
            )
        }
        viewModelScope.launch {
            val created = comments.post(current.trackId, body, atMs)
            loadedAt = System.currentTimeMillis()
            _state.update { state ->
                if (created == null) {
                    state.copy(
                        posting = false,
                        comments = state.comments.filterNot { it.id == tempId },
                        total = (state.total - 1).coerceAtLeast(0),
                        // The draft comes back exactly as it was sent, mention and all, so the
                        // composer still knows it was a reply.
                        draft = current.draft,
                        replyTo = current.replyTo,
                        message = "SoundCloud refused that comment — try again in a moment",
                    )
                } else {
                    // api-v2 states the comment it accepted, date and all; if that one field is
                    // missing, keep the local stamp rather than showing a comment with no time.
                    val posted = if (created.created_at == null) {
                        created.copy(created_at = optimistic.created_at)
                    } else {
                        created
                    }
                    state.copy(
                        posting = false,
                        comments = state.comments.map { if (it.id == tempId) posted else it },
                    )
                }
            }
        }
    }

    /**
     * Flips one comment's like the moment it is tapped and puts it back if the server refuses, the
     * way a track's like behaves. A comment from the server always states its count, so the flip is
     * a straight increment.
     */
    fun toggleLike(comment: Comment) {
        if (comment.id <= 0L) return
        val liked = !comment.liked
        flipLike(comment.id, liked)
        viewModelScope.launch {
            if (!comments.setLiked(_state.value.trackId, comment, liked)) {
                flipLike(comment.id, !liked)
                _state.update { it.copy(message = "Could not save that like") }
            }
        }
    }

    private fun flipLike(commentId: Long, liked: Boolean) = _state.update { state ->
        state.copy(
            comments = state.comments.map { existing ->
                if (existing.id != commentId) return@map existing
                existing.copy(
                    liked = liked,
                    likes = (existing.likes + if (liked) 1 else -1).coerceAtLeast(0),
                )
            },
        )
    }

    fun delete(comment: Comment) {
        if (comment.id <= 0L) return
        val index = _state.value.comments.indexOfFirst { it.id == comment.id }
        if (index < 0) return
        _state.update {
            it.copy(
                comments = it.comments.filterNot { c -> c.id == comment.id },
                total = (it.total - 1).coerceAtLeast(0),
            )
        }
        viewModelScope.launch {
            if (comments.delete(comment.id)) {
                loadedAt = System.currentTimeMillis()
            } else {
                // Restored at its old position instead of from a snapshot: anything posted or
                // loaded while the request was in flight stays.
                _state.update {
                    val restored = it.comments.toMutableList()
                    restored.add(index.coerceAtMost(restored.size), comment)
                    it.copy(
                        comments = restored,
                        total = it.total + 1,
                        message = "Could not delete that comment",
                    )
                }
            }
        }
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    private var nextTempId = -1L

    private companion object {
        /** Comment bodies are refused past this by the web player's own form. */
        const val MAX_BODY = CommentRepository.MAX_BODY
        const val REFRESH_AFTER_MS = 60_000L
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
