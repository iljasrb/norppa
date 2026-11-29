package app.norppa.data.repo

import app.norppa.data.local.NorppaDb
import app.norppa.data.model.LikeItem
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.remote.SoundCloudApi
import app.norppa.data.remote.SessionStore
import app.norppa.data.remote.WebBridge
import app.norppa.di.ApplicationScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.OffsetDateTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The signed-in user's own library: likes, follows, playlists.
 *
 * Likes are the interesting part. api-v2 accepts `PUT /users/{me}/track_likes/{id}`, but SoundCloud's
 * edge protection (DataDome) fingerprints plain HTTP clients and refuses writes from them even with
 * browser-shaped headers. The same request made by a real WebView's `fetch()` is allowed, so writes go
 * through [WebBridge] first and only fall back to Retrofit.
 */
@Singleton
class LibraryRepository @Inject constructor(
    private val api: SoundCloudApi,
    private val db: NorppaDb,
    private val session: SessionStore,
    private val music: MusicRepository,
    private val webBridge: WebBridge,
    @ApplicationScope private val scope: CoroutineScope,
) {

    private val _likedIds = MutableStateFlow<Set<Long>>(emptySet())
    val likedIds: StateFlow<Set<Long>> = _likedIds.asStateFlow()

    /** When the like list was last pulled from the server, so opening Library twice does not re-page it. */
    @Volatile private var lastLikeSync = 0L

    init {
        scope.launch {
            db.likedIds().collect { _likedIds.value = it.toSet() }
        }
    }

    fun isLiked(trackId: Long): Boolean = trackId in _likedIds.value

    /** Pull the server's like list into Room so the UI can show hearts before the network answers. */
    suspend fun syncLikes(force: Boolean = false) = withContext(Dispatchers.IO) {
        val me = session.userId.value ?: return@withContext
        // One pull per half hour. The documented budget for like lists is 500 requests per 24 h and
        // one pull is up to five pages, so syncing on every Library visit would spend it by lunch.
        val startedAt = System.currentTimeMillis()
        if (!force && startedAt - lastLikeSync < 30 * 60_000L) return@withContext
        lastLikeSync = startedAt
        val remote = mutableListOf<LikeItem>()
        var page = runCatching { api.userLikes(me, limit = 200) }.getOrNull() ?: return@withContext
        remote += page.collection
        var guard = 0
        while (page.next_href != null && guard++ < 4) {
            page = runCatching { api.nextLikes(page.next_href!!) }.getOrNull() ?: break
            remote += page.collection
        }
        val ids = remote.mapNotNull { it.track?.id }.toSet()
        music.cacheTracks(remote.mapNotNull { it.track })
        // Like order is the order you liked things, so take the timestamp the server keeps for each
        // like instead of stamping the whole list with "now" (which flattened the order into
        // insertion order and read as oldest-first).
        val known = db.likedStamps().associate { it.id to it.likedAt }
        val now = System.currentTimeMillis()
        remote.forEach { item ->
            val trackId = item.track?.id ?: return@forEach
            val at = likeTime(item.created_at) ?: known[trackId] ?: now
            db.setLiked(trackId, true, at)
        }
        db.likedIdsOnce().filter { it !in ids }.forEach { db.setLiked(it, false, 0L) }
    }

    /** `"2024-05-31T09:12:47Z"` → epoch millis. */
    private fun likeTime(createdAt: String?): Long? = createdAt?.let {
        runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull()
    }

    /**
     * Optimistic: the UI flips immediately, Room is the source of truth, and a failed write rolls back.
     * Returns the state we ended up in.
     */
    suspend fun setLiked(track: Track, liked: Boolean): Boolean = withContext(Dispatchers.IO) {
        val me = session.userId.value ?: return@withContext false
        music.cacheTracks(listOf(track))
        db.setLiked(track.id, liked, System.currentTimeMillis())

        val path = "https://api-v2.soundcloud.com/users/$me/track_likes/${track.id}"
        val method = if (liked) "PUT" else "DELETE"
        val viaBridge = runCatching { webBridge.request(method, path) }.getOrNull()
        val ok = when {
            viaBridge != null && (viaBridge.ok || (!liked && viaBridge.code == 404)) -> true
            else -> runCatching {
                val response = if (liked) api.likeTrack(me, track.id) else api.unlikeTrack(me, track.id)
                response.isSuccessful || (!liked && response.code() == 404)
            }.getOrDefault(false)
        }
        if (!ok) db.setLiked(track.id, !liked, System.currentTimeMillis())
        ok
    }

    suspend fun toggleLike(track: Track): Boolean = setLiked(track, !isLiked(track.id))

    suspend fun follow(targetUserId: Long, follow: Boolean): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val response = if (follow) api.follow("soundcloud:users:$targetUserId")
            else api.unfollow("soundcloud:users:$targetUserId")
            response.isSuccessful || response.code() == 404
        }.getOrDefault(false).also { ok -> if (ok) music.forgetFollowings() }
    }

    suspend fun likedTracks(): List<Track> = withContext(Dispatchers.IO) {
        val remote = mutableListOf<LikeItem>()
        val me = session.userId.value
        if (me != null) {
            var page = runCatching { api.userLikes(me, limit = 100) }.getOrNull()
            page?.let {
                remote += it.collection
                var guard = 0
                var next = it.next_href
                while (next != null && guard++ < 2) {
                    val more = runCatching { api.nextLikes(next) }.getOrNull() ?: break
                    remote += more.collection
                    next = more.next_href
                }
            }
        }
        val tracks = remote.mapNotNull { it.track }
        if (tracks.isNotEmpty()) {
            music.cacheTracks(tracks)
            tracks
        } else {
            music.cachedLikedTracks()
        }
    }

    suspend fun myPlaylists(): List<Playlist> = withContext(Dispatchers.IO) {
        val me = session.userId.value ?: return@withContext emptyList()
        runCatching { api.userPlaylists(me, limit = 50).collection }.getOrDefault(emptyList())
    }

    /** Create a playlist (optionally seeded with tracks) — via the WebView, see the class comment. */
    suspend fun createPlaylist(title: String, trackIds: List<Long>, isPrivate: Boolean = false): Playlist? =
        withContext(Dispatchers.IO) {
            val payload = JSONObject().put(
                "playlist",
                JSONObject()
                    .put("title", title.trim())
                    .put("sharing", if (isPrivate) "private" else "public")
                    .put("tracks", JSONArray(trackIds)),
            ).toString()
            val response = runCatching {
                webBridge.request("POST", "https://api-v2.soundcloud.com/playlists", payload)
            }.getOrNull() ?: return@withContext null
            if (!response.ok) return@withContext null
            runCatching {
                val id = JSONObject(response.body).getLong("id")
                api.playlist(id)
            }.getOrNull()
        }

    /** Replace the track list of a playlist you own. */
    suspend fun setPlaylistTracks(playlistId: Long, trackIds: List<Long>): Boolean =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("playlist", JSONObject().put("tracks", JSONArray(trackIds)))
                .toString()
            runCatching {
                webBridge.request(
                    "PUT",
                    "https://api-v2.soundcloud.com/playlists/$playlistId",
                    payload,
                ).ok
            }.getOrDefault(false)
        }

    suspend fun addToPlaylist(playlistId: Long, trackIds: List<Long>): Boolean =
        withContext(Dispatchers.IO) {
            val current = runCatching { api.playlist(playlistId).tracks.orEmpty().map { it.id } }
                .getOrDefault(emptyList())
            val merged = (current + trackIds).distinct()
            setPlaylistTracks(playlistId, merged)
        }

    suspend fun logout() {
        session.clear()
        _likedIds.value = emptySet()
    }

    suspend fun refreshProfile(): app.norppa.data.model.User? =
        runCatching { music.me() }.getOrNull()
}
