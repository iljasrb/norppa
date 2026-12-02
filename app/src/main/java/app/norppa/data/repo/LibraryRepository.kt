package app.norppa.data.repo

import android.util.Log
import app.norppa.data.local.NorppaDb
import app.norppa.data.model.LikeItem
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.remote.SoundCloudApi
import app.norppa.data.remote.SessionStore
import app.norppa.data.remote.BridgeResponse
import app.norppa.data.remote.WebBridge
import app.norppa.data.scrobble.TrackNormalizer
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
    private val normalizer: TrackNormalizer,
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
        while (guard++ < 4) {
            val next = page.next_href ?: break
            page = runCatching { api.nextLikes(next) }.getOrNull() ?: break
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
        // The like list lags the write by seconds to minutes, so a track liked while this pull was
        // in flight would otherwise be un-liked locally by a snapshot that predates it. Only drop
        // likes that are old enough to have shown up in a server-side list by now.
        val staleBefore = startedAt - LIKE_SYNC_GRACE_MS
        db.likedStamps()
            .filter { it.id !in ids && it.likedAt < staleBefore }
            .forEach { db.setLiked(it.id, false, 0L) }
        // The liked set is what smart scrobbling learns from, so a sync invalidates what it learned.
        normalizer.invalidate()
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
        // A DELETE that finds nothing is the state we wanted, so 404 counts as done for un-likes.
        fun accepted(code: Int): Boolean = code in 200..299 || (!liked && code == 404)

        val viaBridge = runCatching { webBridge.request(method, path) }.getOrNull()
        val ok = when {
            viaBridge != null && accepted(viaBridge.code) -> true
            // Either the bridge could not run at all, or it ran and SoundCloud's edge refused it —
            // the usual reason being a captcha challenge, which this WebView cannot answer. A plain
            // client is refused more often than not, but a refusal there is no worse than the one
            // just received, and when the WebView is being challenged it is the only route left. Not
            // falling back here is what made every like fail once the bridge started working.
            else -> {
                debugRefusal(method, path, viaBridge)
                okHttpWrite(me, track.id, liked)
            }
        }
        if (!ok) db.setLiked(track.id, !liked, System.currentTimeMillis())
        normalizer.invalidate()
        ok
    }

    /**
     * The bridge's refusal, written down once per failed write. Without it a captcha challenge is
     * indistinguishable from a broken login: both look like "the button does nothing".
     */
    private fun debugRefusal(method: String, path: String, bridge: BridgeResponse?) {
        val why = bridge?.let { "${it.code} ${it.body.take(160)}" } ?: "no bridge"
        Log.w(TAG, "$method ${path.substringAfter("soundcloud.com")} refused: $why")
    }

    private suspend fun okHttpWrite(me: Long, trackId: Long, liked: Boolean): Boolean =
        runCatching {
            val response = if (liked) api.likeTrack(me, trackId) else api.unlikeTrack(me, trackId)
            response.isSuccessful || (!liked && response.code() == 404)
        }.getOrDefault(false)

    suspend fun toggleLike(track: Track): Boolean = setLiked(track, !isLiked(track.id))

    /**
     * Follow or unfollow, through the bridge for the same reason likes are: the edge refuses writes
     * from a plain HTTP client. The path and the verb are the web player's — `POST` on
     * `me/followings/{id}` creates a follow, `DELETE` on the same path removes it.
     */
    suspend fun follow(targetUserId: Long, follow: Boolean): Boolean = withContext(Dispatchers.IO) {
        val method = if (follow) "POST" else "DELETE"
        val path = "https://api-v2.soundcloud.com/me/followings/$targetUserId"
        // Unfollowing someone you do not follow is the state we wanted, so 404 counts as done.
        fun accepted(code: Int): Boolean = code in 200..299 || (!follow && code == 404)

        val viaBridge = runCatching { webBridge.request(method, path) }.getOrNull()
        val ok = when {
            viaBridge != null && accepted(viaBridge.code) -> true
            // See [setLiked]: a refused bridge answer is the edge, not the request, so the plain
            // client gets its one attempt either way.
            else -> {
                debugRefusal(method, path, viaBridge)
                okHttpFollow(targetUserId, follow)
            }
        }
        if (ok) music.forgetFollowings()
        ok
    }

    private suspend fun okHttpFollow(targetUserId: Long, follow: Boolean): Boolean =
        runCatching {
            val response = if (follow) api.follow(targetUserId) else api.unfollow(targetUserId)
            response.isSuccessful || (!follow && response.code() == 404)
        }.getOrDefault(false)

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

    /** Rename a playlist and/or flip it between public and private. */
    suspend fun updatePlaylist(
        playlistId: Long,
        title: String? = null,
        isPrivate: Boolean? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        val meta = JSONObject()
        title?.trim()?.takeIf { it.isNotEmpty() }?.let { meta.put("title", it) }
        isPrivate?.let { meta.put("sharing", if (it) "private" else "public") }
        if (meta.length() == 0) return@withContext true
        val payload = JSONObject().put("playlist", meta).toString()
        runCatching {
            webBridge.request("PUT", "https://api-v2.soundcloud.com/playlists/$playlistId", payload).ok
        }.getOrDefault(false)
    }

    suspend fun deletePlaylist(playlistId: Long): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val response = webBridge.request(
                "DELETE",
                "https://api-v2.soundcloud.com/playlists/$playlistId",
            )
            response.ok || response.code == 404
        }.getOrDefault(false)
    }

    suspend fun removeFromPlaylist(playlistId: Long, trackId: Long): Boolean =
        withContext(Dispatchers.IO) {
            val current = runCatching { api.playlist(playlistId).tracks.orEmpty().map { it.id } }
                .getOrNull() ?: return@withContext false
            val remaining = current.filter { it != trackId }
            if (remaining.size == current.size) return@withContext true
            setPlaylistTracks(playlistId, remaining)
        }

    suspend fun addToPlaylist(playlistId: Long, trackIds: List<Long>): Boolean =
        withContext(Dispatchers.IO) {
            val current = runCatching { api.playlist(playlistId).tracks.orEmpty().map { it.id } }
                .getOrDefault(emptyList())
            val merged = (current + trackIds).distinct()
            setPlaylistTracks(playlistId, merged)
        }

    suspend fun logout() {
        // Order matters: drop the WebView's own session first, then the app's, so nothing can be
        // re-adopted from the browser's cookies on the way out.
        runCatching { webBridge.clearSession() }
        session.clear()
        _likedIds.value = emptySet()
    }

    private companion object {
        /** How long a locally stored like survives a server list that does not mention it yet. */
        const val LIKE_SYNC_GRACE_MS = 10 * 60_000L

        /** Tag for a refused write, so a captcha challenge can be told from a broken session. */
        const val TAG = "NorppaWrite"
    }
}
