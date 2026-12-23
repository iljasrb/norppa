package app.norppa.ui.screens

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.model.User
import app.norppa.data.model.WebProfile
import app.norppa.data.remote.SessionStore
import app.norppa.data.repo.LibraryRepository
import app.norppa.data.repo.MusicRepository
import app.norppa.ui.components.SoundCloudPages
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Which list a profile page opens. The hub is a set of cards and each card is one of these, so the
 * same screen and the same view model draw all four — the difference is which endpoint fills them.
 */
enum class ProfileSection(val route: String, val title: String) {
    TRACKS("tracks", "Tracks"),
    PLAYLISTS("playlists", "Playlists"),
    REPOSTS("reposts", "Reposts"),
    LIKES("likes", "Likes"),
    ;

    companion object {
        fun of(route: String?): ProfileSection =
            entries.firstOrNull { it.route == route } ?: TRACKS
    }
}

/**
 * One account as a page: who they are, what they say about themselves, where else they are, and how
 * much sits behind each card.
 *
 * Nothing heavy is loaded twice. The hub asks for a first page of each collection — enough to draw
 * four covers on a card and to fill the compact "popular" table — and every list with more than that
 * behind it owns a screen of its own, opened from its card. That is the same division the Library hub
 * makes, and for the same reason: opening a profile is one screenful, not a download.
 */
data class ProfileUiState(
    val loading: Boolean = true,
    /** The account this page is about, so its cards can open their own pages even before it loads. */
    val profileId: Long = 0L,
    val user: User? = null,
    /** The short chart at the top: the account's own most-played uploads. */
    val popular: List<Track> = emptyList(),
    val trackCount: Int = 0,
    val trackCovers: List<String?> = emptyList(),
    val playlistCount: Int = 0,
    val playlistCovers: List<String?> = emptyList(),
    val albumCount: Int = 0,
    val albumCovers: List<String?> = emptyList(),
    val repostCount: Int = 0,
    val repostCovers: List<String?> = emptyList(),
    val likeCount: Int = 0,
    val likeCovers: List<String?> = emptyList(),
    val links: List<WebProfile> = emptyList(),
    val related: List<User> = emptyList(),
    val following: Boolean = false,
    /** Whether this is the signed-in account's own page: it offers no follow button. */
    val isMine: Boolean = false,
    /** A follow the server refused, shown once by the screen. */
    val message: String? = null,
)

@HiltViewModel
class ProfileViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val music: MusicRepository,
    private val library: LibraryRepository,
    private val session: SessionStore,
) : ViewModel() {

    private val profileId: Long = savedStateHandle.get<String>("profileId")?.toLongOrNull() ?: 0L

    private val _state = MutableStateFlow(
        ProfileUiState(profileId = profileId, isMine = profileId == session.userId.value)
    )
    val state: StateFlow<ProfileUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            // Every shelf is independent, so they are all in flight at once: a profile that waits for
            // four round trips in a row takes four times as long as one that waits for the slowest.
            coroutineScope {
                val userDeferred = async { music.user(profileId) }
                val popularDeferred = async { music.userTopTracks(profileId) }
                val tracksDeferred = async { music.userTracks(profileId, limit = 30) }
                val playlistsDeferred = async { music.userPlaylistsOnly(profileId) }
                val albumsDeferred = async { music.userAlbums(profileId) }
                val likesDeferred = async { music.userLikesPage(profileId, limit = 24).collection }
                val followingsDeferred = async { music.followings() }
                // These stand further down and are filled in when they come: reposts alone can take
                // seven pages, and nobody should look at an empty screen for them. The tile makes do with two.
                launch {
                    val reposts = music.userReposts(profileId, limit = 24, pages = 2)
                    // The count the profile states is the number of posts, which includes reposts of
                    // playlists; what the card can promise is what the stream actually held.
                    _state.update { state ->
                        state.copy(
                            repostCount = reposts.size,
                            repostCovers = reposts.map { it.track?.artwork_url ?: it.playlist?.artwork_url },
                        )
                    }
                }
                launch {
                    val related = music.relatedArtists(profileId).filter { it.id != profileId }
                    _state.update { it.copy(related = related) }
                }
                launch {
                    val links = music.webProfiles(profileId)
                    _state.update { it.copy(links = links) }
                }

                val user = userDeferred.await()
                val popular = popularDeferred.await()
                val tracks = tracksDeferred.await()
                val playlists = playlistsDeferred.await()
                val albums = albumsDeferred.await()
                val likes = likesDeferred.await()
                val followings = followingsDeferred.await()

                _state.update { state ->
                    state.copy(
                        loading = false,
                        user = user,
                        popular = popular,
                        trackCount = user?.track_count?.toInt()?.takeIf { it > 0 } ?: tracks.size,
                        trackCovers = tracks.map { it.artwork_url },
                        playlistCount = user?.playlist_count?.toInt()?.takeIf { it > 0 } ?: playlists.size,
                        playlistCovers = playlists.map { it.artwork_url },
                        albumCount = albums.size,
                        albumCovers = albums.map { it.artwork_url },
                        likeCount = user?.likes_count?.toInt()?.takeIf { it > 0 } ?: likes.size,
                        likeCovers = likes.mapNotNull { it.track?.artwork_url },
                        following = followings.any { it.id == profileId },
                    )
                }
            }
        }
    }

    /** One write at a time; a second tap while the first is in flight would fight it. */
    private var writing = false

    /**
     * Optimistic, like a like: the label and the count flip on the tap, because the write may have to
     * wait for the WebView bridge to become usable — seconds, on the first write after a launch — and
     * a button that sits grey for that long reads as broken. A refusal puts both back and says why.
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
                        message = if (target) "Could not follow this artist." else "Could not unfollow this artist.",
                    )
                }
            }
        }
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }
}

/** One row of a profile list: either a track or a playlist, because reposts hold both. */
data class ProfileEntry(val track: Track? = null, val playlist: Playlist? = null)

data class ProfileListUiState(
    val section: ProfileSection = ProfileSection.TRACKS,
    val loading: Boolean = true,
    /** The account this list belongs to, for its own page address. */
    val user: User? = null,
    /** This section's page on the site, or null where the site has none (someone else's likes). */
    val pageUrl: String? = null,
    val entries: List<ProfileEntry> = emptyList(),
    val tracks: List<Track> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val loadingMore: Boolean = false,
    val exhausted: Boolean = true,
    val empty: String = "",
)

/**
 * One profile list, paged.
 *
 * Tracks and likes are cursors the server hands out and are followed as they come; playlists, albums
 * and reposts arrive whole (the stream behind reposts has already been paged down by the repository,
 * because a page of uploads with a repost in it is not a page of reposts).
 */
@HiltViewModel
class ProfileListViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val music: MusicRepository,
    private val session: SessionStore,
) : ViewModel() {

    private val profileId: Long = savedStateHandle.get<String>("profileId")?.toLongOrNull() ?: 0L
    private val section = ProfileSection.of(savedStateHandle.get<String>("section"))

    private val _state = MutableStateFlow(ProfileListUiState(section = section))
    val state: StateFlow<ProfileListUiState> = _state.asStateFlow()

    /** Tracks are paged by offset, which is what `users/{id}/tracks` takes. */
    private var trackOffset = 0

    /** Likes are paged by the server's own cursor. */
    private var likesCursor: String? = null

    /** Albums and playlists are paged by offset, each list keeping its own position. */
    private var albumsOffset = 0
    private var playlistsOffset = 0
    private var albumsExhausted = false
    private var playlistsExhausted = false

    init {
        viewModelScope.launch {
            // The account is fetched for the sake of its address alone: every section has its own page
            // on the site ("/tracks", "/sets", "/reposts"), and the top bar offers to open it.
            val asked = async { music.user(profileId) }
            when (section) {
                ProfileSection.TRACKS -> {
                    val page = music.userTracks(profileId, limit = PAGE, offset = 0)
                    trackOffset = page.size
                    val user = asked.await()
                    _state.value = ProfileListUiState(
                        section = section,
                        loading = false,
                        user = user,
                        pageUrl = addressOf(user),
                        tracks = page,
                        exhausted = page.size < PAGE,
                        empty = "No uploads yet",
                    )
                }
                ProfileSection.LIKES -> {
                    val page = music.userLikesPage(profileId, limit = PAGE)
                    likesCursor = page.next_href
                    val tracks = page.collection.mapNotNull { it.track }
                    val user = asked.await()
                    _state.value = ProfileListUiState(
                        section = section,
                        loading = false,
                        user = user,
                        pageUrl = addressOf(user),
                        tracks = tracks,
                        exhausted = likesCursor == null,
                        empty = "Nothing liked yet",
                    )
                }
                ProfileSection.PLAYLISTS -> {
                    // Paged like every other section: one 20-row call used to cap a profile's
                    // albums and playlists silently, with loadMore a deliberate no-op.
                    val albumsAsked = async { music.userAlbums(profileId, limit = PAGE, offset = 0) }
                    val playlists = music.userPlaylistsOnly(profileId, limit = PAGE, offset = 0)
                    val albums = albumsAsked.await()
                    val user = asked.await()
                    albumsOffset = albums.size
                    playlistsOffset = playlists.size
                    albumsExhausted = albums.size < PAGE
                    playlistsExhausted = playlists.size < PAGE
                    _state.value = ProfileListUiState(
                        section = section,
                        loading = false,
                        user = user,
                        pageUrl = addressOf(user),
                        playlists = albums + playlists,
                        exhausted = albumsExhausted && playlistsExhausted,
                        empty = "No playlists or albums yet",
                    )
                }
                ProfileSection.REPOSTS -> {
                    val reposts = music.userReposts(profileId, limit = REPOST_LIMIT)
                    val user = asked.await()
                    _state.value = ProfileListUiState(
                        section = section,
                        loading = false,
                        user = user,
                        pageUrl = addressOf(user),
                        entries = reposts.mapNotNull { item ->
                            item.track?.let { track -> ProfileEntry(track = track) }
                                ?: item.playlist?.let { playlist -> ProfileEntry(playlist = playlist) }
                        },
                        exhausted = true,
                        empty = "Nothing reposted yet",
                    )
                }
            }
        }
    }

    fun loadMore() {
        val current = _state.value
        if (current.loadingMore || current.exhausted) return
        _state.update { it.copy(loadingMore = true) }
        viewModelScope.launch {
            when (section) {
                ProfileSection.TRACKS -> {
                    val page = music.userTracks(profileId, limit = PAGE, offset = trackOffset)
                    trackOffset += page.size
                    _state.update {
                        it.copy(
                            tracks = (it.tracks + page).distinctBy { track -> track.id },
                            loadingMore = false,
                            exhausted = page.size < PAGE,
                        )
                    }
                }
                ProfileSection.LIKES -> {
                    val cursor = likesCursor
                    if (cursor == null) {
                        _state.update { it.copy(loadingMore = false, exhausted = true) }
                        return@launch
                    }
                    val page = music.userLikesNext(cursor)
                    likesCursor = page.next_href
                    _state.update {
                        it.copy(
                            tracks = (it.tracks + page.collection.mapNotNull { item -> item.track })
                                .distinctBy { track -> track.id },
                            loadingMore = false,
                            exhausted = likesCursor == null,
                        )
                    }
                }
                ProfileSection.PLAYLISTS -> {
                    // Each list pages on its own offset; the section is exhausted when both are.
                    val albums = if (albumsExhausted) emptyList()
                    else music.userAlbums(profileId, limit = PAGE, offset = albumsOffset)
                    val playlists = if (playlistsExhausted) emptyList()
                    else music.userPlaylistsOnly(profileId, limit = PAGE, offset = playlistsOffset)
                    albumsOffset += albums.size
                    playlistsOffset += playlists.size
                    albumsExhausted = albumsExhausted || albums.size < PAGE
                    playlistsExhausted = playlistsExhausted || playlists.size < PAGE
                    _state.update {
                        it.copy(
                            playlists = (it.playlists + albums + playlists).distinctBy { playlist -> playlist.id },
                            loadingMore = false,
                            exhausted = albumsExhausted && playlistsExhausted,
                        )
                    }
                }
                // Reposts arrive whole; there is no second page to ask for.
                else -> _state.update { it.copy(loadingMore = false, exhausted = true) }
            }
        }
    }

    /** What the top bar's browser button opens: this section's own page, when the site has one. */
    private fun addressOf(user: User?): String? = when (section) {
        ProfileSection.TRACKS -> SoundCloudPages.tracks(user)
        ProfileSection.PLAYLISTS -> SoundCloudPages.playlists(user)
        ProfileSection.REPOSTS -> SoundCloudPages.reposts(user)
        ProfileSection.LIKES -> SoundCloudPages.likes(user, session.userId.value)
    }

    private companion object {
        const val PAGE = 50
        const val REPOST_LIMIT = 100
    }
}
