package app.norppa.data.repo

import android.util.Log
import app.norppa.data.DiagnosticEvent
import app.norppa.data.EventLog
import app.norppa.data.local.NorppaDb
import app.norppa.data.model.LikeItem
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.model.playlistUrn
import app.norppa.data.remote.Answers
import app.norppa.data.remote.ChallengeGate
import app.norppa.data.remote.ReactionGraph
import app.norppa.data.remote.attempt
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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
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
    private val eventLog: EventLog,
    private val reactions: ReactionGraph,
    private val challenge: ChallengeGate,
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

    private val _likedPlaylistKeys = MutableStateFlow<Set<String>>(emptySet())

    /** Playlists, albums and mixes this account liked, by [Playlist.likeKey]. */
    val likedPlaylistKeys: StateFlow<Set<String>> = _likedPlaylistKeys.asStateFlow()

    private val _likedPlaylists = MutableStateFlow<List<Playlist>?>(null)

    /** The liked ones themselves, latest first; null until the like list has been read. */
    val likedPlaylists: StateFlow<List<Playlist>?> = _likedPlaylists.asStateFlow()

    @Volatile private var lastPlaylistLikeSync = 0L

    /** When the like list was last pulled from the server, so opening Library twice does not re-page it. */
    @Volatile private var lastLikeSync = 0L

    @Volatile private var lastRepostSync = 0L

    init {
        scope.launch {
            db.likedIds().collect { _likedIds.value = it.toSet() }
        }
    }

    fun isLiked(trackId: Long): Boolean = trackId in _likedIds.value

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
        val playlists = remote.mapNotNull { it.playlist ?: it.system_playlist }.distinctBy { it.likeKey }
        _likedPlaylists.value = playlists
        _likedPlaylistKeys.update { it + playlists.map(Playlist::likeKey) }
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

    /** Which playlists are liked, all of them in two calls, so a heart is right before it is tapped. */
    suspend fun syncPlaylistLikes() = withContext(Dispatchers.IO) {
        if (session.accessToken == null) return@withContext
        val startedAt = System.currentTimeMillis()
        if (startedAt - lastPlaylistLikeSync < 10 * 60_000L) return@withContext
        val ids = attempt { api.myLikedPlaylistIds() } ?: return@withContext
        lastPlaylistLikeSync = startedAt
        val urns = attempt { api.myLikedSystemPlaylistUrns() }?.collection.orEmpty()
        _likedPlaylistKeys.update { it + ids.collection.map(::playlistUrn) + urns }
    }

    /** Like a playlist, an album or a mix, or take it back. Optimistic like [setLiked]. */
    suspend fun setPlaylistLiked(playlist: Playlist, liked: Boolean): Boolean = withContext(Dispatchers.IO) {
        val me = session.userId.value ?: return@withContext false
        val urn = playlist.likeKey
        val path = "https://api-v2.soundcloud.com/users/$me/" +
            if (playlist.isSystem) "system_playlist_likes/$urn" else "playlist_likes/${playlist.id}"
        val method = if (liked) "PUT" else "DELETE"
        fun accepted(code: Int): Boolean = code in 200..299 || (!liked && code == 404)

        val before = _likedPlaylists.value
        _likedPlaylistKeys.update { if (liked) it + urn else it - urn }
        _likedPlaylists.update { list ->
            val others = list?.filterNot { it.likeKey == urn }
            if (liked) others?.let { listOf(playlist.copy(tracks = null)) + it } else others
        }
        val viaPlain = attempt {
            when {
                playlist.isSystem && liked -> api.likeSystemPlaylist(me, urn)
                playlist.isSystem -> api.unlikeSystemPlaylist(me, urn)
                liked -> api.likePlaylist(me, playlist.id)
                else -> api.unlikePlaylist(me, playlist.id)
            }.code()
        } ?: 0
        logRoute("plain", method, path, viaPlain)
        val ok = accepted(viaPlain) || run {
            val viaBridge = attempt { webBridge.request(method, path) }
            val landed = viaBridge != null && accepted(viaBridge.code)
            if (!landed) debugRefusal(method, path, viaBridge)
            landed
        }
        if (!ok) {
            _likedPlaylistKeys.update { if (liked) it - urn else it + urn }
            _likedPlaylists.value = before
        }
        ok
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
        // Remember the stamp the row carried: a rollback must restore it exactly, because likes
        // are ordered by likedAt and re-stamping with now would jump a refused unlike to the top
        // of the Newest-first list.
        val previousLikedAt = db.likedAt(track.id)
        db.setLiked(track.id, liked, System.currentTimeMillis())

        val path = "https://api-v2.soundcloud.com/users/$me/track_likes/${track.id}"
        val method = if (liked) "PUT" else "DELETE"
        // A DELETE that finds nothing is the state we wanted, so 404 counts as done for un-likes.
        fun accepted(code: Int): Boolean = code in 200..299 || (!liked && code == 404)

        // Three rungs, cheapest first:
        //  1. the player's own mutation on graph.soundcloud.com;
        //  2. api-v2's `PUT users/{me}/track_likes/{id}`;
        //  3. the WebView.
        // Any of them can be answered with the edge's check while this network is in challenge state —
        // measured on all three — so rung 3 is where the check is shown and answered, and it repeats the
        // write with the cookie the answer earned.
        suspend fun once(): Boolean = when {
            reactions.setLiked(track.id, liked) -> {
                logRoute("graph", method, path, 200)
                true
            }
            else -> {
                val viaPlain = okHttpWrite(me, track.id, liked)
                logRoute("plain", method, path, viaPlain)
                if (accepted(viaPlain)) {
                    true
                } else {
                    val viaBridge = attempt { webBridge.request(method, path) }
                    if (viaBridge != null && accepted(viaBridge.code)) true
                    else {
                        debugRefusal(method, path, viaBridge)
                        false
                    }
                }
            }
        }
        val ok = writeWithRetries { once() }
        if (!ok) db.setLiked(track.id, !liked, previousLikedAt ?: 0L)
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

    /**
     * Runs one write.
     *
     * There is exactly one attempt per rung and no sleep between them. The edge's refusal is not a
     * timing problem — measured: the same `PUT` is refused seconds after a page load, right after a
     * cookie and storage wipe, and from three different clients on the same network, all with the same
     * `initialCid`. So the useful answer to a refusal is the check the bridge puts on screen, not a
     * retry that spends another refusal. If nothing lands, the caller's optimistic state rolls back and
     * the tap shows as not saved, which is the truth.
     */
    private suspend fun writeWithRetries(attempt: suspend () -> Boolean): Boolean = attempt()

    /**
     * What the plain client answered for a write. The bridge writes its own answer into the export
     * ([DiagnosticEvent.SOUNDCLOUD_WEB_REQUEST]); this is the route that has to carry the write, so a
     * 403 here is the verdict on the session rather than on the request.
     */
    private fun logRoute(route: String, method: String, path: String, code: Int) {
        eventLog.diagnostic(DiagnosticEvent.WRITE_ROUTE, code = code) {
            put("route", route)
            put("method", method)
            put("path", path.substringAfter("soundcloud.com"))
        }
    }

    /** The plain client's answer as a status code, `0` when the call never got one. */
    private suspend fun okHttpWrite(me: Long, trackId: Long, liked: Boolean): Int = attempt {
        val response = if (liked) api.likeTrack(me, trackId) else api.unlikeTrack(me, trackId)
        response.code()
    } ?: 0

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
        // See [setLiked] for the order of the rungs, the measurements behind it, and the check.
        suspend fun once(): Boolean = when {
            reactions.setReposted(track.id, reposted) -> {
                logRoute("graph", method, path, 200)
                true
            }
            else -> {
                val viaPlain = okHttpRepost(track.id, reposted)
                logRoute("plain", method, path, viaPlain)
                if (accepted(viaPlain)) {
                    true
                } else {
                    val viaBridge = attempt { webBridge.request(method, path) }
                    if (viaBridge != null && accepted(viaBridge.code)) true
                    else {
                        debugRefusal(method, path, viaBridge)
                        false
                    }
                }
            }
        }
        val ok = writeWithRetries { once() }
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
            val viaPlain = attempt {
                val response =
                    if (reposted) api.repostPlaylist(playlist.id) else api.unrepostPlaylist(playlist.id)
                response.code()
            } ?: 0
            logRoute("plain", method, path, viaPlain)
            val ok = when {
                accepted(viaPlain) -> true
                else -> {
                    val viaBridge = attempt { webBridge.request(method, path) }
                    if (viaBridge != null && accepted(viaBridge.code)) true
                    else {
                        debugRefusal(method, path, viaBridge)
                        false
                    }
                }
            }
            if (!ok) {
                repostedPlaylists.update { if (reposted) it - playlist.id else it + playlist.id }
            }
            ok
        }

    suspend fun toggleRepost(track: Track): Boolean = setTrackReposted(track, !isReposted(track.id))

    private suspend fun okHttpRepost(trackId: Long, reposted: Boolean): Int = attempt {
        val response = if (reposted) api.repostTrack(trackId) else api.unrepostTrack(trackId)
        response.code()
    } ?: 0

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

        val viaPlain = okHttpFollow(targetUserId, follow)
        logRoute("plain", method, path, viaPlain)
        val ok = when {
            accepted(viaPlain) -> true
            // See [setLiked]: the plain client is the route that works, and the WebView only gets the
            // write once that route has refused it.
            else -> {
                val viaBridge = attempt { webBridge.request(method, path) }
                if (viaBridge != null && accepted(viaBridge.code)) true
                else {
                    debugRefusal(method, path, viaBridge)
                    false
                }
            }
        }
        if (ok) music.forgetFollowings()
        ok
    }

    private suspend fun okHttpFollow(targetUserId: Long, follow: Boolean): Int = attempt {
        val response = if (follow) api.follow(targetUserId) else api.unfollow(targetUserId)
        response.code()
    } ?: 0

    private val mine = Answers(scope)

    /** [force] is the pull. Otherwise Library and the add-to-playlist dialog share one answer. */
    suspend fun myPlaylists(force: Boolean = false): List<Playlist> {
        val me = session.userId.value ?: return emptyList()
        if (force) mine.forget()
        return mine.get("playlists/$me", MY_PLAYLISTS_TTL_MS) { readMyPlaylists(me) }.orEmpty()
    }

    private suspend fun readMyPlaylists(me: Long): List<Playlist>? {
        // Paged like the likes sync: a single 50-row call silently truncated every account with
        // more playlists than that, in the library and in the add-to-playlist dialog alike.
        val all = mutableListOf<Playlist>()
        var offset = 0
        var guard = 0
        while (guard++ < 20) {
            // A first page that fails is no answer; a later one leaves what came before it.
            val page = attempt { api.userPlaylists(me, limit = 50, offset = offset) }
                ?: if (all.isEmpty()) return null else break
            all += page.collection
            if (page.next_href == null || page.collection.size < 50) break
            offset += page.collection.size
        }
        return all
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
     * A playlist call: the plain client first, the bridge second, and the edge's check when both are
     * refused.
     *
     * The order is about cost, not about who is trusted: the plain call needs no page, and it is the one
     * that carries the write whenever the session is clean. When it is refused, the bridge asks again
     * from a real browser context — and if the answer is the edge's check, [WebBridge] puts it on screen,
     * waits for it, and repeats the call with the cookie it earned. Playlist edits are the writes that
     * need this most: they are a `PUT playlists/{id}` with the whole track list, the player's own route,
     * and there is no GraphQL mutation for them to fall back on (checked in the player's own bundle: the
     * playlist model saves through `playlistUpdate`/`playlistCreate`, both api-v2).
     *
     * A create answers with the new playlist, so the body is carried back either way.
     */
    private suspend fun playlistRequest(method: String, path: String = "", payload: JSONObject? = null): BridgeResponse {
        val body = payload?.let { JSONObject().put("playlist", it).toString() }
        val viaPlain = plainPlaylistRequest(method, path, body)
        logRoute("plain", method, "/playlists$path", viaPlain.code)
        if (method != "GET") {
            // Whether or not it landed, what is known about playlists may no longer be so.
            mine.forget()
            music.forgetPlaylists()
        }
        if (viaPlain.ok) return viaPlain
        val url = "https://api-v2.soundcloud.com/playlists$path"
        val viaBridge = try {
            webBridge.request(method, url, jsonBody = body)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w(TAG, "Playlist $method failed", failure)
            BridgeResponse(0, "playlist_request_failed")
        }
        if (viaBridge.ok) return viaBridge
        debugRefusal(method, url, viaBridge)
        // Both rungs refused. WebBridge has already shown the check and asked once more with the cookie
        // it earned, so this answer is the edge's final word for this attempt: report the edit honestly
        // rather than pretending, and let the caller roll its optimistic state back.
        return viaPlain
    }

    /**
     * The same call over OkHttp, with the same body — the web player wraps the playlist in
     * `{"playlist": …}` and both routes send exactly that, so an answer here means what an answer
     * from the bridge would mean.
     */
    private suspend fun plainPlaylistRequest(method: String, path: String, body: String?): BridgeResponse =
        attempt {
            val id = path.trim('/').substringBefore('?').toLongOrNull()
            val payload = body?.toRequestBody(JSON_MEDIA_TYPE)
            val response = when (method) {
                "GET" -> api.playlistForEdit(id ?: return@attempt BridgeResponse(0, "no_playlist_id"))
                "POST" -> api.createPlaylistPlain(payload ?: return@attempt BridgeResponse(0, "no_body"))
                "PUT" -> api.updatePlaylistPlain(
                    id ?: return@attempt BridgeResponse(0, "no_playlist_id"),
                    payload ?: return@attempt BridgeResponse(0, "no_body"),
                )
                "DELETE" -> api.deletePlaylistPlain(id ?: return@attempt BridgeResponse(0, "no_playlist_id"))
                else -> return@attempt BridgeResponse(0, "unsupported_method")
            }
            BridgeResponse(response.code(), attempt { response.body()?.string() }.orEmpty())
        } ?: BridgeResponse(0, "playlist_fallback_failed")

    suspend fun logout() {
        // Order matters: drop the WebView's own session first, then the app's, so nothing can be
        // re-adopted from the browser's cookies on the way out.
        runCatching { webBridge.clearSession() }
        session.clear()
        _likedIds.value = emptySet()
        _likedPlaylistKeys.value = emptySet()
        _likedPlaylists.value = null
        _repostedIds.value = emptySet()
        repostedPlaylists.value = emptySet()
        lastPlaylistLikeSync = 0L
        // The next account's lists have not been read yet, whatever the clock says.
        lastLikeSync = 0L
        lastRepostSync = 0L
        mine.forget()
        music.forgetAll()
    }

    private companion object {
        /** How long a locally stored like survives a server list that does not mention it yet. */
        const val LIKE_SYNC_GRACE_MS = 10 * 60_000L

        const val MY_PLAYLISTS_TTL_MS = 5 * 60_000L

        /** Tag for a refused write, so a captcha challenge can be told from a broken session. */
        const val TAG = "NorppaWrite"

        /** Playlist edits go out as JSON on both routes, so both send the same bytes. */
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
