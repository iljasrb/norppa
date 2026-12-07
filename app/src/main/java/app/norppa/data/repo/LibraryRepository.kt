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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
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
    private val json: Json,
    private val db: NorppaDb,
    private val session: SessionStore,
    private val music: MusicRepository,
    private val webBridge: WebBridge,
    private val normalizer: TrackNormalizer,
    @ApplicationScope private val scope: CoroutineScope,
) {

    private val _likedIds = MutableStateFlow<Set<Long>>(emptySet())
    val likedIds: StateFlow<Set<Long>> = _likedIds.asStateFlow()

    private val _repostedIds = MutableStateFlow<Set<Long>>(emptySet())
    val repostedIds: StateFlow<Set<Long>> = _repostedIds.asStateFlow()

    /**
     * Playlists and albums this account reposted, from this session's own writes only: api-v2 has a
     * bulk id list for tracks and nothing of the kind for playlists, and asking per playlist would
     * cost a request per card on every profile.
     */
    private val repostedPlaylists = MutableStateFlow<Set<Long>>(emptySet())

    /** When the like list was last pulled from the server, so opening Library twice does not re-page it. */
    @Volatile private var lastLikeSync = 0L

    @Volatile private var lastRepostSync = 0L

    init {
        scope.launch {
            db.likedIds().collect { _likedIds.value = it.toSet() }
        }
    }

    fun isLiked(trackId: Long): Boolean = trackId in _likedIds.value

    /** Whether there is an account to write as. A write without one is refused before it is sent. */
    fun isSignedIn(): Boolean = session.userId.value != null

    fun isReposted(trackId: Long): Boolean = trackId in _repostedIds.value

    fun isPlaylistReposted(playlistId: Long): Boolean = playlistId in repostedPlaylists.value

    /**
     * The whole repost set in one authed call (`me/track_reposts/ids`), so the repost button knows
     * whether it is filled before the first tap. Held in memory only: unlike a like it is not part of
     * the offline library, and a restart costs one request to re-learn.
     */
    suspend fun syncReposts(force: Boolean = false) = withContext(Dispatchers.IO) {
        val me = session.userId.value ?: return@withContext
        val startedAt = System.currentTimeMillis()
        if (!force && startedAt - lastRepostSync < 10 * 60_000L) return@withContext
        var page = runCatching { api.myRepostedTrackIds() }.getOrNull() ?: return@withContext
        lastRepostSync = startedAt
        val ids = page.collection.toMutableSet()
        var guard = 0
        while (guard++ < 4) {
            val next = page.next_href ?: break
            page = runCatching { api.nextIds(next) }.getOrNull() ?: break
            ids += page.collection
        }
        if (ids.isNotEmpty()) _repostedIds.value = ids
    }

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
     * Repost a track onto this account's own profile, or take the repost back.
     *
     * The path is the web player's — `PUT me/track_reposts/{id}` creates, `DELETE` on the same path
     * removes — and the optional [caption] is a separate `PUT …/caption` afterwards, because the
     * caption is a property of the repost that only exists once it does. The write goes through the
     * bridge first for the same reason likes do: the edge refuses writes from a plain client, and a
     * refused bridge answer is the edge talking, not the request.
     *
     * Optimistic like [setLiked]: the button flips, and a refused write puts it back.
     */
    suspend fun setTrackReposted(
        track: Track,
        reposted: Boolean,
        caption: String? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        session.userId.value ?: return@withContext false
        val path = "https://api-v2.soundcloud.com/me/track_reposts/${track.id}"
        val method = if (reposted) "PUT" else "DELETE"
        fun accepted(code: Int): Boolean = code in 200..299 || (!reposted && code == 404)

        _repostedIds.update { if (reposted) it + track.id else it - track.id }
        val viaBridge = runCatching { webBridge.request(method, path) }.getOrNull()
        val ok = when {
            viaBridge != null && accepted(viaBridge.code) -> true
            else -> {
                debugRefusal(method, path, viaBridge)
                okHttpRepost(track.id, reposted)
            }
        }
        if (ok && reposted) {
            caption?.trim()?.takeIf { it.isNotEmpty() }?.let { line ->
                val captionPath = "$path/caption"
                val body = """{"caption":${quote(line)}}"""
                val answer = runCatching { webBridge.request("PUT", captionPath, body) }.getOrNull()
                if (answer == null || answer.code !in 200..299) {
                    // A caption that did not stick is not a failed repost: the repost is the thing
                    // the listener asked for, and the text is decoration on it.
                    debugRefusal("PUT", captionPath, answer)
                }
            }
            music.cacheTracks(listOf(track))
        }
        if (!ok) _repostedIds.update { if (reposted) it - track.id else it + track.id }
        ok
    }

    /** A playlist, or an album — which is a playlist with `is_album`, and reposts the same way. */
    suspend fun setPlaylistReposted(playlist: Playlist, reposted: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            session.userId.value ?: return@withContext false
            val path = "https://api-v2.soundcloud.com/me/playlist_reposts/${playlist.id}"
            val method = if (reposted) "PUT" else "DELETE"
            fun accepted(code: Int): Boolean = code in 200..299 || (!reposted && code == 404)

            repostedPlaylists.update { if (reposted) it + playlist.id else it - playlist.id }
            val viaBridge = runCatching { webBridge.request(method, path) }.getOrNull()
            val ok = when {
                viaBridge != null && accepted(viaBridge.code) -> true
                else -> {
                    debugRefusal(method, path, viaBridge)
                    runCatching {
                        val response =
                            if (reposted) api.repostPlaylist(playlist.id) else api.unrepostPlaylist(playlist.id)
                        response.isSuccessful || (!reposted && response.code() == 404)
                    }.getOrDefault(false)
                }
            }
            if (!ok) {
                repostedPlaylists.update { if (reposted) it - playlist.id else it + playlist.id }
            }
            ok
        }

    suspend fun toggleRepost(track: Track): Boolean = setTrackReposted(track, !isReposted(track.id))

    private suspend fun okHttpRepost(trackId: Long, reposted: Boolean): Boolean =
        runCatching {
            val response = if (reposted) api.repostTrack(trackId) else api.unrepostTrack(trackId)
            response.isSuccessful || (!reposted && response.code() == 404)
        }.getOrDefault(false)

    /** The smallest JSON string escape; the caption is free text and may hold quotes and newlines. */
    private fun quote(text: String): String = buildString(text.length + 2) {
        append('"')
        text.forEach { character ->
            when (character) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (character < ' ') append("\\u%04x".format(character.code)) else append(character)
            }
        }
        append('"')
    }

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

    /** Create a playlist with the web player's numeric track IDs and use the returned playlist. */
    suspend fun createPlaylist(title: String, trackIds: List<Long>, isPrivate: Boolean = false): Playlist? =
        withContext(Dispatchers.IO) {
            val playlist = JSONObject()
                .put("title", title.trim())
                .put("sharing", if (isPrivate) "private" else "public")
                .put("tracks", JSONArray(trackIds))
            val response = playlistRequest("POST", payload = playlist)
            if (!response.ok) return@withContext null
            runCatching { json.decodeFromString<Playlist>(response.body) }
                .getOrNull()?.takeIf { it.id > 0 }
        }

    /** Rename a playlist and/or flip it between public and private. */
    suspend fun updatePlaylist(
        playlistId: Long,
        title: String? = null,
        isPrivate: Boolean? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        playlistEdits.withLock {
            val meta = JSONObject()
            title?.trim()?.takeIf { it.isNotEmpty() }?.let { meta.put("title", it) }
            isPrivate?.let { meta.put("sharing", if (it) "private" else "public") }
            meta.length() == 0 || playlistRequest("PUT", "/$playlistId", meta).ok
        }
    }

    suspend fun deletePlaylist(playlistId: Long): Boolean = withContext(Dispatchers.IO) {
        playlistEdits.withLock {
            val response = playlistRequest("DELETE", "/$playlistId")
            response.ok || response.code == 404
        }
    }

    suspend fun removeFromPlaylist(playlistId: Long, trackId: Long): Boolean =
        editPlaylistTracks(playlistId) { current -> current.filterNot { it == trackId } }

    suspend fun addToPlaylist(playlistId: Long, trackIds: List<Long>): Boolean =
        editPlaylistTracks(playlistId) { current -> current + trackIds.filterNot(current::contains).distinct() }

    private val playlistEdits = Mutex()

    private suspend fun editPlaylistTracks(playlistId: Long, edit: (List<Long>) -> List<Long>): Boolean =
        withContext(Dispatchers.IO) {
            playlistEdits.withLock {
                val path = "/$playlistId"
                val response = playlistRequest("GET", "$path?representation=full")
                if (!response.ok) return@withLock false
                val current = runCatching {
                    val playlist = JSONObject(response.body)
                    val tracks = playlist.optJSONArray("tracks")
                    when {
                        tracks != null -> List(tracks.length()) { tracks.getJSONObject(it).getLong("id") }
                        playlist.optInt("track_count", -1) == 0 -> emptyList()
                        else -> return@withLock false
                    }.takeIf { it.size >= playlist.optInt("track_count", -1) && it.all { id -> id > 0L } }
                }.getOrNull() ?: return@withLock false
                val updated = edit(current)
                current == updated || playlistRequest("PUT", path, JSONObject().put("tracks", JSONArray(updated))).ok
            }
        }

    /**
     * Every playlist call is a bridge call, and the bridge sends the session's cookies with it. A
     * `PUT` without them is answered 403 while the `GET` before it is answered 200: the edge weighs
     * the web session per request, and it weighs a write more than a read.
     */
    private suspend fun playlistRequest(method: String, path: String = "", payload: JSONObject? = null): BridgeResponse =
        try {
            webBridge.request(
                method,
                "https://api-v2.soundcloud.com/playlists$path",
                jsonBody = payload?.let { JSONObject().put("playlist", it).toString() },
            )
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w(TAG, "Playlist $method failed", failure)
            BridgeResponse(0, "playlist_request_failed")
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
