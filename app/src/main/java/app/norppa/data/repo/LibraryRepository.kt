package app.norppa.data.repo

import android.util.Log
import app.norppa.data.DiagnosticEvent
import app.norppa.data.EventLog
import app.norppa.data.local.LikeEntity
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
import app.norppa.data.remote.sendWrite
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

internal fun checkedPlaylistOrder(current: List<Long>, expected: List<Long>, ordered: List<Long>): List<Long>? =
    ordered.takeIf { current == expected && ordered.sorted() == expected.sorted() }

/**
 * The signed-in user's own library: likes, reposts, follows and playlists. [sendWrite] says which
 * client a write goes out from.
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
     * Playlists and albums this account reposted, from this session's own writes only: api-v2 has no list of ids
     * for them, and asking per playlist would cost a request per card.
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

    /** Every reposted track in one call. In memory only: it is not part of the offline library. */
    suspend fun syncReposts(force: Boolean = false) = withContext(Dispatchers.IO) {
        val me = session.userId ?: return@withContext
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
        if (ids.isNotEmpty() && session.userId == me) _repostedIds.value = ids
    }

    /** Pull the server's like list into Room so the UI can show hearts before the network answers. */
    suspend fun syncLikes(force: Boolean = false) = withContext(Dispatchers.IO) {
        val me = session.userId ?: return@withContext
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
        if (session.userId != me) return@withContext
        val playlists = remote.mapNotNull { it.playlist ?: it.system_playlist }.distinctBy { it.likeKey }
        _likedPlaylists.value = playlists
        _likedPlaylistKeys.update { it + playlists.map(Playlist::likeKey) }
        val ids = remote.mapNotNull { it.track?.id }.toSet()
        music.cacheTracks(remote.mapNotNull { it.track })
        // Like order is the order you liked things, so take the timestamp the server keeps for each
        // like instead of stamping the whole list with "now" (which flattened the order into
        // insertion order and read as oldest-first).
        val known = db.likedStampsOf(me).associate { it.id to it.likedAt }
        val now = System.currentTimeMillis()
        db.putLikes(
            remote.mapNotNull { item ->
                val trackId = item.track?.id ?: return@mapNotNull null
                LikeEntity(me, trackId, likeTime(item.created_at) ?: known[trackId] ?: now)
            },
        )
        // The like list lags the write by seconds to minutes, so a track liked while this pull was
        // in flight would otherwise be un-liked locally by a snapshot that predates it. Only drop
        // likes that are old enough to have shown up in a server-side list by now.
        val staleBefore = startedAt - LIKE_SYNC_GRACE_MS
        db.likedStampsOf(me)
            .filter { it.id !in ids && it.likedAt < staleBefore }
            .chunked(500)
            .forEach { gone -> db.deleteLikes(me, gone.map { it.id }) }
        // The liked set is what smart scrobbling learns from, so a sync invalidates what it learned.
        normalizer.invalidate()
    }

    /** Which playlists are liked, all of them in two calls, so a heart is right before it is tapped. */
    suspend fun syncPlaylistLikes() = withContext(Dispatchers.IO) {
        val me = session.userId ?: return@withContext
        val startedAt = System.currentTimeMillis()
        if (startedAt - lastPlaylistLikeSync < 10 * 60_000L) return@withContext
        val ids = attempt { api.myLikedPlaylistIds() } ?: return@withContext
        lastPlaylistLikeSync = startedAt
        val urns = attempt { api.myLikedSystemPlaylistUrns() }?.collection.orEmpty()
        if (session.userId != me) return@withContext
        _likedPlaylistKeys.update { it + ids.collection.map(::playlistUrn) + urns }
    }

    /** Like a playlist, an album or a mix, or take it back. Optimistic like [setLiked]. */
    suspend fun setPlaylistLiked(playlist: Playlist, liked: Boolean): Boolean = withContext(Dispatchers.IO) {
        val me = session.userId ?: return@withContext false
        val urn = playlist.likeKey
        val path = "https://api-v2.soundcloud.com/users/$me/" +
            if (playlist.isSystem) "system_playlist_likes/$urn" else "playlist_likes/${playlist.id}"
        val method = if (liked) "PUT" else "DELETE"

        val before = _likedPlaylists.value
        _likedPlaylistKeys.update { if (liked) it + urn else it - urn }
        _likedPlaylists.update { list ->
            val others = list?.filterNot { it.likeKey == urn }
            if (liked) others?.let { listOf(playlist.copy(tracks = null)) + it } else others
        }
        val ok = write(me, method, path, plain = {
            when {
                playlist.isSystem && liked -> api.likeSystemPlaylist(me, urn)
                playlist.isSystem -> api.unlikeSystemPlaylist(me, urn)
                liked -> api.likePlaylist(me, playlist.id)
                else -> api.unlikePlaylist(me, playlist.id)
            }.code()
        })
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
        val me = session.userId ?: return@withContext false
        music.cacheTracks(listOf(track))
        // Remember the stamp the row carried: a rollback must restore it exactly, because likes
        // are ordered by likedAt and re-stamping with now would jump a refused unlike to the top
        // of the Newest-first list.
        val previousLikedAt = db.likedAt(me, track.id)
        suspend fun store(likedAt: Long?) =
            if (likedAt != null) db.putLikes(listOf(LikeEntity(me, track.id, likedAt))) else db.deleteLikes(me, listOf(track.id))
        store(if (liked) System.currentTimeMillis() else null)

        val path = "https://api-v2.soundcloud.com/users/$me/track_likes/${track.id}"
        val method = if (liked) "PUT" else "DELETE"
        val ok = write(
            me, method, path,
            plain = { (if (liked) api.likeTrack(me, track.id) else api.unlikeTrack(me, track.id)).code() },
            graph = { reactions.setLiked(track.id, liked) },
        )
        if (!ok) store(previousLikedAt)
        normalizer.invalidate()
        ok
    }

    /**
     * The refusal, written down once per failed write. Without it a captcha challenge is
     * indistinguishable from a broken login: both look like "the button does nothing".
     */
    private fun debugRefusal(method: String, path: String, answer: BridgeResponse?) {
        val why = answer?.let { "${it.code} ${it.body.take(160)}" } ?: "no answer"
        Log.w(TAG, "$method ${path.substringAfter("soundcloud.com")} refused: $why")
    }

    /** Logs what a route answered to a write. The bridge logs its own. */
    private fun logRoute(route: String, method: String, path: String, code: Int) {
        eventLog.diagnostic(DiagnosticEvent.WRITE_ROUTE, code = code) {
            put("route", route)
            put("method", method)
            put("path", path.substringAfter("soundcloud.com"))
        }
    }

    /** Sends one write by [sendWrite]'s order, and says whether it landed. */
    private suspend fun write(
        me: Long,
        method: String,
        path: String,
        plain: suspend () -> Int,
        graph: (suspend () -> Int)? = null,
    ): Boolean {
        val create = method != "DELETE"
        // Removing what is not there is the state we wanted.
        fun landed(answer: BridgeResponse) = answer.ok || (!create && answer.code == 404)
        suspend fun direct(route: String, send: suspend () -> Int): BridgeResponse {
            if (session.userId != me) return BridgeResponse(0, "account_changed")
            val code = attempt { send() } ?: 0
            logRoute(route, method, path, code)
            return BridgeResponse(code, route)
        }
        val answer = sendWrite(
            create = create,
            landed = ::landed,
            unsent = BridgeResponse::unsent,
            bridge = {
                if (session.userId != me) BridgeResponse(0, "account_changed")
                else attempt { webBridge.request(method, path) } ?: BridgeResponse(0, "bridge_failed")
            },
            plain = { direct("plain", plain) },
            graph = graph?.let { send -> { direct("graph", send) } },
        )
        return landed(answer).also { if (!it) debugRefusal(method, path, answer) }
    }

    suspend fun toggleLike(track: Track): Boolean = setLiked(track, !isLiked(track.id))

    /**
     * Reposts a track, or takes the repost back. Optimistic like [setLiked]. The [caption] goes in a call of its
     * own, because it belongs to a repost that has to exist first.
     */
    suspend fun setTrackReposted(
        track: Track,
        reposted: Boolean,
        caption: String? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        val me = session.userId ?: return@withContext false
        val path = "https://api-v2.soundcloud.com/me/track_reposts/${track.id}"
        val method = if (reposted) "PUT" else "DELETE"

        _repostedIds.update { if (reposted) it + track.id else it - track.id }
        val ok = write(
            me, method, path,
            plain = { (if (reposted) api.repostTrack(track.id) else api.unrepostTrack(track.id)).code() },
            graph = { reactions.setReposted(track.id, reposted) },
        )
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
        if (!ok && session.userId == me) _repostedIds.update { if (reposted) it - track.id else it + track.id }
        ok
    }

    /** A playlist, or an album — which is a playlist with `is_album`, and reposts the same way. */
    suspend fun setPlaylistReposted(playlist: Playlist, reposted: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            val me = session.userId ?: return@withContext false
            val path = "https://api-v2.soundcloud.com/me/playlist_reposts/${playlist.id}"
            val method = if (reposted) "PUT" else "DELETE"

            repostedPlaylists.update { if (reposted) it + playlist.id else it - playlist.id }
            val ok = write(me, method, path, plain = {
                (if (reposted) api.repostPlaylist(playlist.id) else api.unrepostPlaylist(playlist.id)).code()
            })
            if (!ok) {
                repostedPlaylists.update { if (reposted) it - playlist.id else it + playlist.id }
            }
            ok
        }

    suspend fun toggleRepost(track: Track): Boolean = setTrackReposted(track, !isReposted(track.id))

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

    suspend fun follow(targetUserId: Long, follow: Boolean): Boolean = withContext(Dispatchers.IO) {
        val me = session.userId ?: return@withContext false
        val method = if (follow) "POST" else "DELETE"
        val path = "https://api-v2.soundcloud.com/me/followings/$targetUserId"
        val ok = write(me, method, path, plain = {
            (if (follow) api.follow(targetUserId) else api.unfollow(targetUserId)).code()
        })
        if (ok) music.forgetFollowings()
        ok
    }

    private val mine = Answers(scope)

    /** [force] is the pull. Otherwise Library and the add-to-playlist dialog share one answer. */
    suspend fun myPlaylists(force: Boolean = false): List<Playlist> {
        val me = session.userId ?: return emptyList()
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

    suspend fun reorderPlaylist(playlistId: Long, expected: List<Long>, ordered: List<Long>): Boolean =
        editPlaylistTracks(playlistId) { current ->
            checkedPlaylistOrder(current, expected, ordered)
        }

    private val playlistEdits = Mutex()

    private suspend fun editPlaylistTracks(playlistId: Long, edit: (List<Long>) -> List<Long>?): Boolean =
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
                val updated = edit(current) ?: return@withLock false
                current == updated || playlistRequest("PUT", path, JSONObject().put("tracks", JSONArray(updated))).ok
            }
        }

    /**
     * A playlist call, by [sendWrite]'s order; a read counts as nothing to create. A create answers with the new
     * playlist, so the body is kept.
     */
    private suspend fun playlistRequest(method: String, path: String = "", payload: JSONObject? = null): BridgeResponse {
        val body = payload?.let { JSONObject().put("playlist", it).toString() }
        val url = "https://api-v2.soundcloud.com/playlists$path"
        val answer = sendWrite(
            create = method == "PUT" || method == "POST",
            landed = BridgeResponse::ok,
            unsent = BridgeResponse::unsent,
            bridge = {
                attempt { webBridge.request(method, url, jsonBody = body) } ?: BridgeResponse(0, "bridge_failed")
            },
            plain = {
                plainPlaylistRequest(method, path, body).also { logRoute("plain", method, "/playlists$path", it.code) }
            },
        )
        if (method != "GET") {
            // Whether or not it landed, what is known about playlists may no longer be so.
            mine.forget()
            music.forgetPlaylists()
        }
        if (!answer.ok) debugRefusal(method, url, answer)
        return answer
    }

    /** The same call over OkHttp. Both routes send `{"playlist": …}`, as the web player does. */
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

    /** Another account sees other things. What Room keeps follows by itself. */
    fun forgetAccount() {
        _likedPlaylistKeys.value = emptySet()
        _likedPlaylists.value = null
        _repostedIds.value = emptySet()
        repostedPlaylists.value = emptySet()
        // Its lists have not been read yet, whatever the clock says.
        lastPlaylistLikeSync = 0L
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
