package app.norppa.ui.screens

import app.norppa.data.remote.attempt
import app.norppa.data.remote.NetworkMonitor
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.exoplayer.offline.Download
import app.norppa.data.local.NorppaDb
import app.norppa.data.model.Comment
import app.norppa.data.model.FeedPage
import app.norppa.data.model.FeedPost
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.model.User
import app.norppa.data.repo.CommentRepository
import app.norppa.data.repo.CommentSort
import app.norppa.data.repo.changing
import app.norppa.data.repo.replying
import app.norppa.data.repo.sortedFor
import app.norppa.data.repo.without
import app.norppa.data.repo.LibraryRepository
import app.norppa.data.repo.MusicRepository
import app.norppa.data.remote.SessionStore
import app.norppa.playback.DownloadRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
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

/** Move a visible row while leaving missing uploads in their original slots. */
internal fun movedTrackIds(original: List<Long>, visible: List<Long>, from: Int, by: Int): List<Long>? {
    if (from !in visible.indices || by == 0 || from + by !in visible.indices) return null
    val ids = visible.toHashSet()
    val slots = original.indices.filter { original[it] in ids }
    if (slots.map { original[it] } != visible) return null
    val reordered = visible.toMutableList().apply { add(from + by, removeAt(from)) }
    return original.toMutableList().apply {
        slots.forEachIndexed { index, slot -> this[slot] = reordered[index] }
    }
}

data class PlaylistUiState(
    val loading: Boolean = true,
    val playlist: Playlist? = null,
    val tracks: List<Track> = emptyList(),
    val owned: Boolean = false,
    val busy: Boolean = false,
    val failed: Boolean = false,
    /** The playlist no longer exists on the server; the screen should go back. */
    val deleted: Boolean = false,
    /** Whether this account reposted the playlist (or album) this page shows. */
    val reposted: Boolean = false,
    val liked: Boolean = false,
)

@HiltViewModel
class PlaylistViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val device: app.norppa.data.repo.DevicePlaylists,
    private val music: MusicRepository,
    private val library: LibraryRepository,
    private val session: SessionStore,
) : ViewModel() {

    // Urns carry ':' and the nav route may hand them back percent-encoded.
    val playlistKey: String = savedStateHandle.get<String>("playlistKey").orEmpty()
        .let { key ->
            if ('%' !in key) return@let key
            runCatching { java.net.URLDecoder.decode(key, StandardCharsets.UTF_8.name()) }.getOrDefault(key)
        }
    val onDevice = playlistKey.startsWith("device:")
    private val _state = MutableStateFlow(PlaylistUiState())
    val state: StateFlow<PlaylistUiState> = _state.asStateFlow()

    init {
        if (onDevice) viewModelScope.launch {
            device.playlists.collect { lists ->
                val local = lists.firstOrNull { it.routeKey == playlistKey }
                _state.update { it.copy(loading = false, playlist = local, tracks = local?.tracks.orEmpty(),
                    owned = local != null, deleted = local == null) }
            }
        } else loadRemote()
    }

    private fun loadRemote() {
        viewModelScope.launch {
            val playlist = music.playlist(playlistKey)
            val tracks = playlist?.tracks.orEmpty()
            _state.value = PlaylistUiState(
                loading = false,
                playlist = playlist,
                tracks = tracks,
                // Only your own playlists accept edits; system mixes and someone else's are read-only.
                owned = playlist != null && session.userId != null && playlist.user?.id == session.userId,
                reposted = playlist != null && library.isPlaylistReposted(playlist.id),
                liked = playlist != null && playlist.likeKey in library.likedPlaylistKeys.value,
            )
            music.cacheTracks(tracks)
        }
        viewModelScope.launch {
            library.likedPlaylistKeys.collect { keys ->
                _state.update { it.copy(liked = it.playlist?.likeKey in keys) }
            }
        }
        viewModelScope.launch { library.syncPlaylistLikes() }
    }

    /** The repository flips the heart at once, and back when SoundCloud refuses. */
    fun toggleLike() {
        if (onDevice) return
        val playlist = _state.value.playlist ?: return
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            val ok = attempt { library.setPlaylistLiked(playlist, liked = !_state.value.liked) } ?: false
            _state.update { it.copy(busy = false, failed = !ok) }
        }
    }

    fun move(expected: List<Track>, from: Int, by: Int) = write {
        val state = _state.value
        val list = state.playlist ?: return@write false
        if (!state.owned || state.tracks !== expected || from !in expected.indices ||
            by == 0 || from + by !in expected.indices) return@write false
        if (onDevice) return@write device.move(playlistKey, expected.map { it.id }, from, by)
        if (list.isSystem || session.userId == null || list.user?.id != session.userId) return@write false
        val visible = expected.map { it.id }
        val original = list.originalTrackIds ?: visible
        val order = movedTrackIds(original, visible, from, by) ?: return@write false
        if (!library.reorderPlaylist(list.id, original, order)) {
            music.forgetPlaylists()
            return@write false
        }
        val tracks = expected.toMutableList().apply { add(from + by, removeAt(from)) }
        _state.update { it.copy(tracks = tracks, playlist = it.playlist?.copy(tracks = tracks, originalTrackIds = order)) }
        true
    }

    fun rename(title: String) = write {
        if (onDevice) return@write device.rename(playlistKey, title)
        library.updatePlaylist(playlistId, title = title)
            .also { ok -> if (ok) _state.update { it.copy(playlist = it.playlist?.copy(title = title.trim())) } }
    }

    fun setPrivate(isPrivate: Boolean) = write {
        if (onDevice) return@write false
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
        if (onDevice) return@write device.delete(playlistKey)
        library.deletePlaylist(playlistId)
            .also { ok -> if (ok) _state.update { it.copy(deleted = true) } }
    }

    fun removeTracks(ids: Set<Long>) = write {
        val state = _state.value
        val list = state.playlist ?: return@write false
        if (!state.owned || list.isSystem || ids.isEmpty()) return@write false
        if (onDevice) return@write device.remove(playlistKey, ids)
        if (session.userId == null || list.user?.id != session.userId) return@write false
        if (!library.removeFromPlaylist(list.id, ids)) return@write false
        music.forgetPlaylists()
        val remaining = state.tracks.filterNot { it.id in ids }
        _state.update { it.copy(tracks = remaining, playlist = list.copy(tracks = remaining,
            originalTrackIds = list.originalTrackIds?.filterNot { id -> id in ids })) }
        true
    }

    /**
     * Repost the playlist, or take the repost back. Optimistic: the menu label flips on the tap and
     * flips back with a failure message if SoundCloud refuses it.
     */
    fun toggleRepost() {
        if (onDevice) return
        val playlist = _state.value.playlist ?: return
        if (_state.value.busy) return
        val target = !_state.value.reposted
        _state.update { it.copy(busy = true, reposted = target) }
        viewModelScope.launch {
            val ok = runCatching { library.setPlaylistReposted(playlist, target) }.getOrDefault(false)
            // A refused repost reverts the label *and* says so: reverting quietly is what makes a
            // button look like it does nothing at all.
            _state.update { it.copy(busy = false, reposted = if (ok) target else !target, failed = !ok) }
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

data class FeedUiState(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    /** The last answer never came, which is not the same as an empty feed. */
    val failed: Boolean = false,
    val posts: List<FeedPost> = emptyList(),
    /** Where the next page starts; null at the end. */
    val next: String? = null,
)

@HiltViewModel
class FeedViewModel @Inject constructor(
    private val music: MusicRepository,
    network: NetworkMonitor,
) : ViewModel() {

    private val _state = MutableStateFlow(FeedUiState())
    val state: StateFlow<FeedUiState> = _state.asStateFlow()

    private var job: Job? = null

    init {
        load(force = false)
        // Opened without a connection: fill in as soon as there is one.
        viewModelScope.launch {
            network.soundCloud.collect { ready ->
                if (ready && _state.value.let { !it.loading && it.posts.isEmpty() && it.failed }) load(force = true)
            }
        }
    }

    fun refresh() = load(force = true)

    /** [force] is the pull; opening the tab again reuses a recent answer. */
    private fun load(force: Boolean) {
        job?.cancel()
        job = viewModelScope.launch {
            _state.update { it.copy(loading = it.posts.isEmpty(), refreshing = it.posts.isNotEmpty(), failed = false) }
            val page = attempt { music.feed(force) }
            // A refresh that failed keeps what is already there.
            _state.update {
                if (page == null) it.copy(loading = false, refreshing = false, failed = true)
                else FeedUiState(loading = false, posts = page.posts.distinctBy(FeedPost::key), next = page.next)
            }
            page?.let { remember(it) }
        }
    }

    fun loadMore() {
        val from = _state.value.next ?: return
        if (job?.isActive == true) return
        job = viewModelScope.launch {
            // Pages of nothing but music that is already on screen are passed over, but not for ever.
            var next: String? = from
            var guard = 0
            val known = _state.value.posts
            var all = known
            while (next != null && all.size == known.size && guard++ < 4) {
                val page = attempt { music.nextFeed(next!!) }
                all = (all + page?.posts.orEmpty()).distinctBy(FeedPost::key)
                next = page?.next
                page?.let { remember(it) }
            }
            _state.update { it.copy(posts = all, next = next.takeIf { all.size > known.size }) }
        }
    }

    private suspend fun remember(page: FeedPage) {
        attempt { music.cacheTracks(page.posts.mapNotNull { it.track }) }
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
    /** The comment being answered, or null for a comment on the track. */
    val replyTo: Comment? = null,
    val sort: CommentSort = CommentSort.NEWEST,
    /** The comment the list was opened for. */
    val focus: Long? = null,
    val posting: Boolean = false,
    /** Signed-in user; the composer is hidden and delete is offered only on their own comments. */
    val myUserId: Long? = null,
    val message: String? = null,
) {
    val canPost: Boolean get() = myUserId != null
    val shown: List<Comment> by lazy(LazyThreadSafetyMode.NONE) { comments.sortedFor(sort) }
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
    private var loadGeneration = 0

    /** Where the next page starts, kept outside the UI state because only loads use it. */
    private var cursor: String? = null

    /**
     * Opens the list for [trackId]. A different track, or the same one after a minute, refetches:
     * other people comment too, and a cached list would silently hide them for the whole session.
     *
     * With a [focus] it opens in the order of the track, at that comment.
     */
    fun load(trackId: Long, total: Long, focus: Comment? = null) {
        val sort = if (focus != null) CommentSort.MOMENT else CommentSort.NEWEST
        val fresh = trackId == loadedFor && !_state.value.failed && _state.value.myUserId == comments.myUserId &&
            System.currentTimeMillis() - loadedAt < REFRESH_AFTER_MS
        if (fresh) {
            _state.update {
                it.copy(
                    trackId = trackId, total = maxOf(it.total, total), sort = sort, focus = focus?.id,
                    comments = (it.comments + listOfNotNull(focus)).distinctBy(Comment::id),
                )
            }
            readAhead()
            return
        }
        val generation = ++loadGeneration
        loadedFor = trackId
        loadedAt = System.currentTimeMillis()
        cursor = null
        _state.value = CommentsUiState(
            trackId = trackId,
            loading = true,
            total = total,
            myUserId = comments.myUserId,
            sort = sort,
            focus = focus?.id,
        )
        viewModelScope.launch {
            val page = comments.page(trackId)
            if (generation != loadGeneration) return@launch
            cursor = page.cursor
            _state.update { current ->
                // Keep comments submitted while the first page was in flight, including accepted posts.
                val posted = current.comments
                current.copy(
                    loading = false,
                    failed = page.failed,
                    comments = (posted + page.comments + listOfNotNull(focus)).distinctBy { it.id },
                    total = maxOf(current.total, (posted.size + page.comments.size).toLong()),
                    hasMore = page.hasMore,
                    myUserId = comments.myUserId,
                )
            }
            readAhead()
        }
    }

    fun sortBy(sort: CommentSort) {
        _state.update { it.copy(sort = sort, focus = null) }
        readAhead()
    }

    fun forgetFocus() = _state.update { it.copy(focus = null) }

    /**
     * The server only knows newest first. Any other order says little about one page of it, so more
     * are read, though not all of them for a track with thousands.
     */
    private fun readAhead() {
        val now = _state.value
        if (now.sort != CommentSort.NEWEST && now.hasMore && now.comments.size < READ_AHEAD) loadMore()
    }

    fun loadMore() {
        val current = _state.value
        val after = cursor
        val generation = loadGeneration
        if (current.loadingMore || after == null || current.trackId == 0L) return
        _state.update { it.copy(loadingMore = true) }
        viewModelScope.launch {
            val page = comments.page(current.trackId, after = after)
            if (generation != loadGeneration) return@launch
            if (page.cursor != null) cursor = page.cursor
            _state.update {
                it.copy(
                    loadingMore = false,
                    hasMore = page.hasMore && page.cursor != after && page.comments.isNotEmpty(),
                    comments = (it.comments + page.comments).distinctBy { comment -> comment.id },
                )
            }
            if (!page.failed) readAhead()
        }
    }

    fun setDraft(text: String) = _state.update { it.copy(draft = text.take(MAX_BODY)) }

    /** Anything already typed stays behind the mention rather than being thrown away. */
    fun startReply(comment: Comment) {
        val prefix = comments.replyPrefix(comment.user ?: return)
        _state.update {
            val rest = it.draft.removePrefix(comments.replyPrefix(it.replyTo?.user))
            it.copy(draft = prefix + rest, replyTo = comment)
        }
    }

    fun cancelReply() = _state.update {
        it.copy(draft = it.draft.removePrefix(comments.replyPrefix(it.replyTo?.user)), replyTo = null)
    }

    /**
     * Posts the draft at the playhead, or a reply at the moment of what it answers, and shows the
     * comment immediately under a temporary negative id — the server copy replaces it in place, and
     * a refusal removes it again with an explanation, so nothing starts looking posted when it is not.
     */
    fun post(playheadMs: Long?) {
        val current = _state.value
        // An answer whose mention was deleted is an ordinary comment.
        val parent = current.replyTo?.let { answered ->
            if (!current.draft.startsWith(comments.replyPrefix(answered.user))) null
            else current.comments.firstOrNull { it.id == answered.id || it.replies.any { reply -> reply.id == answered.id } }
        }
        val atMs = if (parent != null) parent.timestamp else playheadMs
        val body = current.draft.trim()
        if (body.isEmpty() || current.posting || current.trackId == 0L) return
        val generation = loadGeneration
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
                comments = if (parent != null) it.comments.replying(parent.id, optimistic) else listOf(optimistic) + it.comments,
                total = it.total + 1,
            )
        }
        viewModelScope.launch {
            val created = comments.post(current.trackId, body, atMs)
            if (generation != loadGeneration) return@launch
            loadedAt = System.currentTimeMillis()
            _state.update { state ->
                if (created == null) {
                    state.copy(
                        posting = false,
                        comments = state.comments.without(tempId),
                        total = (state.total - 1).coerceAtLeast(0),
                        draft = state.draft.ifEmpty { current.draft },
                        replyTo = if (state.draft.isEmpty()) current.replyTo else state.replyTo,
                        message = "Could not post the comment.",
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
                        comments = state.comments.changing(tempId) { posted }.distinctBy { it.id },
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
        val trackId = _state.value.trackId
        val generation = loadGeneration
        val liked = !comment.liked
        flipLike(comment.id, liked)
        viewModelScope.launch {
            val saved = comments.setLiked(trackId, comment, liked)
            if (!saved && generation == loadGeneration) {
                flipLike(comment.id, !liked)
                _state.update { it.copy(message = "Could not save that like") }
            }
        }
    }

    private fun flipLike(commentId: Long, liked: Boolean) = _state.update { state ->
        state.copy(
            comments = state.comments.changing(commentId) {
                it.copy(liked = liked, likes = (it.likes + if (liked) 1 else -1).coerceAtLeast(0))
            },
        )
    }

    fun delete(comment: Comment) {
        if (comment.id <= 0L) return
        val generation = loadGeneration
        val before = _state.value.comments
        val index = before.indexOfFirst { it.id == comment.id }
        val parent = before.firstOrNull { it.replies.any { reply -> reply.id == comment.id } }
        if (index < 0 && parent == null) return
        _state.update { it.copy(comments = it.comments.without(comment.id), total = (it.total - 1).coerceAtLeast(0)) }
        viewModelScope.launch {
            val deleted = comments.delete(comment.id)
            if (generation != loadGeneration) return@launch
            if (deleted) {
                loadedAt = System.currentTimeMillis()
            } else {
                // Put back where it was instead of from a snapshot: anything posted or loaded while the
                // request was in flight stays.
                _state.update {
                    val restored = if (parent != null) it.comments.replying(parent.id, comment)
                    else it.comments.toMutableList().apply { add(index.coerceAtMost(size), comment) }
                    it.copy(comments = restored, total = it.total + 1, message = "Could not delete that comment")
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
        const val READ_AHEAD = 300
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
