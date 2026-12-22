package app.norppa.data.repo

import app.norppa.data.DiagnosticEvent
import app.norppa.data.EventLog
import app.norppa.data.local.HistoryEntity
import app.norppa.data.local.NorppaDb
import app.norppa.data.local.SampleEntity
import app.norppa.data.local.TrackEntity
import app.norppa.data.SettingsStore
import app.norppa.data.model.FeedPage
import app.norppa.data.model.FeedPost
import app.norppa.data.model.LikeItem
import app.norppa.data.model.Playlist
import app.norppa.data.model.Selection
import app.norppa.data.model.StreamItem
import app.norppa.data.model.Track
import app.norppa.data.model.User
import app.norppa.data.model.WebProfile
import app.norppa.data.model.asPosts
import app.norppa.data.remote.PlayHistoryEntry
import app.norppa.data.remote.SoundCloudApi
import app.norppa.data.remote.attempt
import app.norppa.data.remote.SessionStore
import app.norppa.data.scrobble.ScrobbleRules
import app.norppa.data.scrobble.TrackNormalizer
import app.norppa.di.ApplicationScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A URL ExoPlayer can open, plus the Widevine ticket when the track is DRM-protected: SoundCloud
 * ships the licence as a token rather than a URL, so [licenseUri] is stitched together here.
 */
data class PlayableStream(
    val url: String,
    val hls: Boolean,
    val licenseUri: String? = null,
) {
    val isDrm: Boolean get() = licenseUri != null
}

/** What SoundCloud says is left of the stream quota, read from the headers of the last stream call. */
data class StreamQuota(val limit: Int, val remaining: Int, val resetEpochSeconds: Long)

/** Stream traffic since the app started: what was asked for, and what the cache answered. */
data class StreamUsage(val lookups: Int = 0, val cacheHits: Int = 0)

/**
 * Everything read-only: browsing, searching, and turning a track into a playable URL.
 * Writes live in [LibraryRepository] because they need the WebView bridge.
 */
@Singleton
/** One play: the track, and when it was played. Two sources of them are merged for Home's shelf. */
data class PlayedTrack(val track: Track, val playedAt: Long)

class MusicRepository @Inject constructor(
    private val api: SoundCloudApi,
    private val json: Json,
    private val db: NorppaDb,
    private val session: SessionStore,
    private val settings: SettingsStore,
    private val normalizer: TrackNormalizer,
    private val eventLog: EventLog,
    @ApplicationScope private val scope: CoroutineScope,
) {

    // ---- stream resolution ----

    private data class CachedStream(val stream: PlayableStream, val expiresAt: Long)

    /**
     * Signed stream URLs, and the tracks being resolved right now.
     *
     * Neither is an optimisation detail: every `play()` used to fetch a URL per track of the whole
     * list — the liked list is 389 tracks, each with up to four transcodings — and SoundCloud answers
     * that volume with 429s. A signed URL stays good for a while, so a replay, a re-queue or a second
     * caller (queue window and recommender asking at once) now costs nothing.
     */
    private val streams = ConcurrentHashMap<Long, CachedStream>()
    private val resolving = ConcurrentHashMap<Long, Deferred<PlayableStream?>>()

    /**
     * Tracks that are on disk, with the URI Media3 wrote them under. Downloads and playback share
     * one cache, so playing a finished download means asking for that exact URI again: the cache
     * answers every read and nothing is resolved — or refused by the quota — over the network.
     * [DownloadRepository][app.norppa.playback.DownloadRepository] keeps this in step with what is
     * actually downloaded.
     */
    private val offline = ConcurrentHashMap<Long, PlayableStream>()

    fun rememberDownload(trackId: Long, stream: PlayableStream) {
        offline[trackId] = stream
    }

    fun forgetDownload(trackId: Long) {
        offline.remove(trackId)
    }

    fun isDownloaded(trackId: Long): Boolean = offline.containsKey(trackId)

    /**
     * Which transcoding actually works, learned from what resolved. SoundCloud often answers the
     * first candidate with a 404 while the second plays, and trying the dead one again for every
     * track is one wasted request each time.
     */
    private val presetScore = ConcurrentHashMap<String, Int>()

    private val _quota = MutableStateFlow<StreamQuota?>(null)

    /**
     * Latest `X-Ratelimit-*` from the stream endpoint; null until the first response carries them.
     * api-v2 does not currently send them (they belong to the public API's documented routes), so the
     * app measures its own traffic instead of pretending to know the server's count.
     */
    val streamQuota: StateFlow<StreamQuota?> = _quota.asStateFlow()

    private val _usage = MutableStateFlow(StreamUsage())
    val streamUsage: StateFlow<StreamUsage> = _usage.asStateFlow()

    /** Set when SoundCloud answers 429; while it is in the future, no stream call is attempted. */
    @Volatile private var rateLimitedUntil = 0L

    /** How long the current cool-down still has to run. Zero means stream calls are allowed. */
    fun rateLimitedForMs(): Long =
        (rateLimitedUntil - System.currentTimeMillis()).coerceAtLeast(0L)

    /**
     * Stay away until the quota window actually resets, as far as the response tells us. The
     * documented budget for streams is 1,500 per 24 h, so guessing a cool-down is worse than
     * reading it: `Retry-After` when present, else `X-Ratelimit-Reset` (epoch seconds), else a
     * minute. Capped at an hour, because a longer silence than that is indistinguishable from the
     * app being broken.
     */
    private fun noteRateLimited(response: retrofit2.Response<*>) {
        val now = System.currentTimeMillis()
        val retryAfter = response.headers()["Retry-After"]?.toLongOrNull()?.times(1_000L)
        val reset = response.headers()["X-Ratelimit-Reset"]?.toLongOrNull()
            ?.times(1_000L)?.minus(now)
        val wait = (retryAfter ?: reset ?: 60_000L).coerceIn(5_000L, 3_600_000L)
        val until = now + wait
        if (until > rateLimitedUntil) rateLimitedUntil = until
    }

    suspend fun me(token: String? = null): User = api.me(token?.let { "OAuth $it" }).also { user ->
        session.setUserId(user.id)
        session.username = user.username
        session.avatarUrl = user.avatar_url
    }

    /** A playlist by numeric id, or by urn when it is one of the generated ones. */
    suspend fun playlist(key: String): Playlist? = withContext(Dispatchers.IO) {
        runCatching {
            val playlist = when {
                key.startsWith("soundcloud:playlists:") -> api.playlist(key.substringAfterLast(':').toLong())
                key.startsWith("soundcloud:") -> api.systemPlaylist(key)
                else -> api.playlist(key.toLong())
            }
            // api-v2 only hydrates the first five entries of a playlist: the rest arrive as stubs
            // (`{id, kind, policy}`), which is what made albums show five rows followed by blanks.
            // Measured on a 137-track playlist: tracks 0–4 complete, 5–136 bare. Fetch the rest by
            // id — the endpoint takes a comma-separated list, at most fifty of them.
            val stubs = playlist.tracks.orEmpty()
            val missing = stubs.filter { it.title.isBlank() }.map { it.id }.filter { it != 0L }
            if (missing.isEmpty()) return@runCatching playlist
            val fetched = HashMap<Long, Track>(missing.size)
            // A chunk that fails is asked for once more: a playlist that resolves 44 of its 49 rows
            // looks like a release with five tracks missing, which is the bug this loop exists to fix.
            missing.chunked(TRACK_IDS_LIMIT).forEach { chunk ->
                for (attempt in 0 until TRACKS_ATTEMPTS) {
                    val answered = runCatching { api.tracksByIds(chunk.joinToString(",")) }.getOrNull()
                    if (answered != null) {
                        answered.forEach { track -> fetched[track.id] = track }
                        break
                    }
                    if (attempt < TRACKS_ATTEMPTS - 1) delay(HOME_RETRY_DELAY_MS)
                }
            }
            // A track that is gone or private never resolves; leaving a blank row for it would be
            // the same bug in a smaller form.
            val tracks = stubs.mapNotNull { stub ->
                if (stub.title.isNotBlank()) stub else fetched[stub.id]
            }
            // The count stays the release's own. Overwriting it with the number of rows that resolved
            // made a half-resolved playlist look whole, which is how the missing rows stayed invisible.
            playlist.copy(tracks = tracks, track_count = maxOf(playlist.track_count, tracks.size))
        }.getOrNull()
    }

    /**
     * The home feed, which is the screen the app opens on.
     *
     * One failed call used to blank it, and a blank home reads as "nothing loaded" with no way to know
     * whether the account has nothing or the request did not arrive. The feed is asked again once
     * before the failure is believed, because the first call of a cold start is the one that times out.
     */
    suspend fun homeSelections(): List<Selection> = withContext(Dispatchers.IO) {
        repeat(HOME_ATTEMPTS) { attempt ->
            val selections = runCatching { api.mixedSelections().collection }.onFailure {
                android.util.Log.w("NorppaHome", "mixed-selections failed (attempt ${attempt + 1})", it)
            }.getOrDefault(emptyList())
            if (selections.isNotEmpty()) return@withContext selections
            if (attempt < HOME_ATTEMPTS - 1) delay(HOME_RETRY_DELAY_MS)
        }
        emptyList()
    }

    /**
     * What the account has played, newest first, as far as the server knows.
     *
     * This is the only server-side listening history there is: the home feed's "Recently Played"
     * selection is a list of profiles that were opened, so a signed-out read or the feed alone can
     * never answer what was played. A play reaches this list when the app reported it — see
     * [markPlayed] — or when the web player did.
     *
     * Rows are plays, not tracks: one track played twice is two rows, and a shelf wants it once, at the
     * position of the later play. So the rows are folded by track id, keeping the first (newest) sighting.
     */
    suspend fun serverRecentTracks(limit: Int = RECENTS_LIMIT): List<PlayedTrack> =
        withContext(Dispatchers.IO) {
            val rows = runCatching { api.playHistoryTracks(limit).collection }
                .onFailure { android.util.Log.w("NorppaHome", "play-history failed", it) }
                .getOrDefault(emptyList())
            val played = rows.mapNotNull { row -> row.track?.let { PlayedTrack(it, row.played_at) } }
            if (played.isNotEmpty()) cacheTracks(played.map { it.track })
            played
        }

    suspend fun searchTracks(query: String, offset: Int = 0, limit: Int = 20): List<Track> =
        withContext(Dispatchers.IO) {
            api.searchTracks(query, limit, offset).collection
        }

    suspend fun searchUsers(query: String): List<User> = withContext(Dispatchers.IO) {
        api.searchUsers(query).collection
    }

    /**
     * The Albums tab. api-v2 keeps albums in a search of their own, but hands them back as playlist
     * resources: `set_type` says album, single, EP or compilation, and `is_album` is true for all of
     * them — an EP is an album here, which is why the flag is not used to narrow the list further.
     */
    suspend fun searchAlbums(query: String): List<Playlist> = withContext(Dispatchers.IO) {
        api.searchAlbums(query).collection
    }

    suspend fun searchPlaylists(query: String): List<Playlist> = withContext(Dispatchers.IO) {
        api.searchPlaylists(query).collection
    }

    suspend fun related(trackId: Long, limit: Int = 20, offset: Int = 0): List<Track> =
        withContext(Dispatchers.IO) {
            runCatching { api.relatedTracks(trackId, limit, offset).collection }
                .getOrDefault(emptyList())
                .filter { it.id != trackId }
        }

    suspend fun user(id: Long): User? = withContext(Dispatchers.IO) {
        runCatching { api.user(id) }.getOrNull()
    }

    suspend fun userTracks(id: Long, limit: Int = 20, offset: Int = 0): List<Track> =
        withContext(Dispatchers.IO) {
            runCatching { api.userTracks(id, limit, offset).collection }.getOrDefault(emptyList())
        }

    suspend fun userTopTracks(id: Long): List<Track> = withContext(Dispatchers.IO) {
        runCatching { api.userTopTracks(id).collection }.getOrDefault(emptyList())
    }

    suspend fun userPlaylists(id: Long): List<Playlist> = withContext(Dispatchers.IO) {
        runCatching { api.userPlaylists(id).collection }.getOrDefault(emptyList())
    }

    /** The albums an account released: playlists with `is_album`, on their own profile tab. */
    suspend fun userAlbums(id: Long, limit: Int = 20, offset: Int = 0): List<Playlist> = withContext(Dispatchers.IO) {
        runCatching { api.userAlbums(id, limit, offset).collection }.getOrDefault(emptyList())
    }

    /**
     * The playlists an account made, minus the albums. `/playlists` mixes both, so a profile that
     * draws the two tabs side by side would list every album twice.
     */
    suspend fun userPlaylistsOnly(id: Long, limit: Int = 20, offset: Int = 0): List<Playlist> = withContext(Dispatchers.IO) {
        val answer = runCatching { api.userPlaylistsWithoutAlbums(id, limit, offset) }.getOrNull()
            ?: return@withContext runCatching { api.userPlaylists(id, limit, offset).collection }
                .getOrDefault(emptyList())
                .filterNot { it.isAlbum }
        answer.collection
    }

    /** The links an account lists beside its description. Keyed by urn; a bare id is refused. */
    suspend fun webProfiles(user: User): List<WebProfile> = withContext(Dispatchers.IO) {
        runCatching { api.webProfiles(user.userUrn) }.getOrDefault(emptyList())
            .filter { it.url.isNotBlank() }
            .distinctBy { it.url }
    }

    /**
     * What an account reposted, newest first.
     *
     * Read out of the activity stream, because api-v2 has no reposts collection: `users/{id}/reposts`
     * is a 404 and `tracks/{id}/reposts` is one too. The stream mixes uploads with reposts, so a page
     * is filtered down to `track-repost` and `playlist-repost`, and pages are followed until [limit]
     * reposts are collected or the account runs out — a profile that uploads a lot buries its reposts
     * several pages deep, and a page of thirty uploads with two reposts in it is not an answer.
     */
    suspend fun userReposts(id: Long, limit: Int = 60): List<StreamItem> = withContext(Dispatchers.IO) {
        val found = mutableListOf<StreamItem>()
        var page = runCatching { api.userStream(id, 50) }.getOrNull() ?: return@withContext emptyList()
        var guard = 0
        while (true) {
            found += page.collection.filter { it.isRepost && (it.track != null || it.playlist != null) }
            val next = page.next_href
            if (found.size >= limit || next == null || guard++ >= REPOST_PAGES) break
            page = runCatching { api.nextStream(next) }.getOrNull() ?: break
        }
        found.distinctBy { it.track?.id ?: it.playlist?.routeKey ?: it.uuid.orEmpty() }.take(limit)
    }

    /**
     * Someone's likes, track by track, in the order they liked them. Works for any account: the
     * endpoint needs no token, only a `client_id` — which is what makes another profile's Likes tab
     * readable at all. The page is returned as it came so the cursor can be followed.
     */
    suspend fun userLikesPage(
        id: Long,
        limit: Int = 100,
    ): app.norppa.data.model.Collection<LikeItem> = withContext(Dispatchers.IO) {
        runCatching { api.userLikes(id, limit) }.getOrNull() ?: app.norppa.data.model.Collection()
    }

    suspend fun userLikesNext(
        nextHref: String,
    ): app.norppa.data.model.Collection<LikeItem> = withContext(Dispatchers.IO) {
        runCatching { api.nextUserLikes(nextHref) }.getOrNull() ?: app.norppa.data.model.Collection()
    }

    /** The accounts a profile points at as kindred: "fans also like". */
    suspend fun relatedArtists(id: Long): List<User> = withContext(Dispatchers.IO) {
        runCatching { api.relatedArtists(id).collection }.getOrDefault(emptyList())
    }

    /**
     * Who you follow. Answered from a five-minute cache because three screens ask for the same big
     * list — the feed, every artist page (to draw the follow button) and the follow check itself —
     * and each of those was a full page of users.
     */
    suspend fun followings(): List<User> = withContext(Dispatchers.IO) {
        val id = session.userId.value ?: return@withContext emptyList()
        val now = System.currentTimeMillis()
        followingCache?.let { (owner, at, users) ->
            if (owner == id && now - at < FOLLOWINGS_TTL_MS) return@withContext users
        }
        var page = runCatching { api.followings(id, limit = 200) }.getOrNull()
            ?: return@withContext emptyList()
        val users = page.collection.toMutableList()
        var guard = 0
        while (guard++ < FOLLOWINGS_PAGES) {
            val next = page.next_href ?: break
            page = runCatching { api.nextUsers(next) }.getOrNull() ?: break
            users += page.collection
        }
        followingCache = Triple(id, now, users)
        users
    }

    /** `(user id, fetched at, users)`; see [followings]. */
    @Volatile private var followingCache: Triple<Long, Long, List<User>>? = null

    /** Called after a follow or unfollow, which is the only thing that changes the answer. */
    fun forgetFollowings() {
        followingCache = null
    }

    /**
     * The first page of the account's own stream: uploads and reposts of the people it follows. When
     * SoundCloud will not hand that out, a handful of artists are asked one by one instead.
     */
    suspend fun feed(force: Boolean = false): FeedPage = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val owner = session.userId.value ?: return@withContext FeedPage(emptyList())
        feedCache?.let { (of, at, page) ->
            if (!force && of == owner && now - at < FEED_TTL_MS) return@withContext page
        }
        val stream = attempt { api.stream() }
        val page = if (stream != null && stream.collection.isNotEmpty()) {
            FeedPage(stream.collection.asPosts(), stream.next_href)
        } else {
            FeedPage(uploadsOfFollowings().map { FeedPost(track = it, postedAt = it.display_date ?: it.created_at) })
        }
        if (page.posts.isNotEmpty()) feedCache = Triple(owner, now, page)
        page
    }

    suspend fun nextFeed(next: String): FeedPage = withContext(Dispatchers.IO) {
        val page = api.nextStream(next)
        FeedPage(page.collection.asPosts(), page.next_href)
    }

    private suspend fun uploadsOfFollowings(): List<Track> {
        val artists = followings().take(10)
        if (artists.isEmpty()) return emptyList()
        return coroutineScope {
            val gate = Semaphore(5)
            artists.map { artist ->
                async {
                    gate.withPermit { userTracks(artist.id, limit = 3) }
                }
            }.awaitAll()
        }.flatten()
            .distinctBy { it.id }
            .sortedByDescending { it.display_date ?: it.created_at ?: "" }
            .take(60)
    }

    /** `(user id, fetched at, first page)`, so that opening the tab again does not ask again. */
    @Volatile private var feedCache: Triple<Long, Long, FeedPage>? = null

    /**
     * Two-step resolve: pick a transcoding off the track, exchange it for a signed CDN URL.
     * Progressive mp3 is preferred (single file, no manifest), HLS is the fallback — and today many
     * tracks only have HLS at all. Licensed (major-label) tracks are CENC-encrypted; for those the
     * same call also hands back the Widevine licence ticket.
     */
    suspend fun resolveStream(track: Track): PlayableStream? = withContext(Dispatchers.IO) {
        // Checked before the caches too: a 30 s snippet cached from an earlier build must not be
        // served for a track the account is not entitled to.
        if (track.isGoPlusLocked) return@withContext null
        // Before the caches and before the quota gate: a track that is already on disk plays from
        // the cache, online or not, without spending one of the day's stream lookups.
        if (!track.isDrm) offline[track.id]?.let { return@withContext it }
        val now = System.currentTimeMillis()
        // A licence ticket is single-use-ish, so DRM streams are never cached: re-resolve every time.
        if (!track.isDrm) {
            streams[track.id]?.let { cached ->
                if (cached.expiresAt > now) {
                    _usage.update { it.copy(cacheHits = it.cacheHits + 1) }
                    return@withContext cached.stream
                }
                streams.remove(track.id)
            }
        }
        if (rateLimitedForMs() > 0) {
            eventLog.diagnostic(DiagnosticEvent.STREAM_RATE_LIMITED)
            android.util.Log.d("NorppaStream", "blocked ${track.id} for ${rateLimitedForMs()} ms")
            return@withContext null
        }
        // Two callers can want the same track at the same moment (the queue window and the
        // recommender). One fetch, both waiting on it.
        val mine = scope.async(start = CoroutineStart.LAZY) { fetchStream(track) }
        val existing = resolving.putIfAbsent(track.id, mine)
        if (existing != null) {
            mine.cancel()
            return@withContext existing.await()
        }
        mine.invokeOnCompletion { resolving.remove(track.id, mine) }
        mine.await()
    }

    private suspend fun fetchStream(track: Track): PlayableStream? {
        val candidates = track.media?.transcodings.orEmpty()
            // Go+ is decided by the server, not by us: a non-entitled account is only ever offered a
            // "snipped" ~30 s rendition, so those are dropped here rather than played as a taster.
            .filter { candidate -> candidate.snipped != true && !candidate.url.contains("/preview/") }
            .filter { candidate ->
                when (candidate.format.protocol) {
                    "progressive", "hls" -> true
                    // Widevine. The FairPlay (cbc) and the PlayReady-looking mpegurl variants either
                    // need another CDM or 404 on this endpoint, so only CTR + fMP4 is usable.
                    "ctr-encrypted-hls" -> candidate.format.mimeType?.startsWith("audio/mp4") == true
                    else -> false
                }
            }
            .sortedWith(
                compareBy(
                    // Whatever failed before goes last; whatever played goes first.
                    { candidate -> presetScore[candidate.preset.orEmpty()] ?: 0 },
                    { candidate -> presetRank(candidate) },
                ),
            )
        for (candidate in candidates) {
            if (rateLimitedForMs() > 0) return null
            _usage.update { it.copy(lookups = it.lookups + 1) }
            val response = runCatching { api.streamUrl(candidate.url, track.track_authorization) }.getOrNull()
            eventLog.diagnostic(DiagnosticEvent.STREAM_REQUEST, code = response?.code() ?: 0)
            if (response == null) continue
            readQuota(response)
            if (!response.isSuccessful) {
                android.util.Log.w(
                    "NorppaStream",
                    "${track.id} ${candidate.format.protocol} -> ${response.code()}",
                )
            }
            if (response.code() == 429) {
                // Trying the other transcodings now would only deepen the hole.
                noteRateLimited(response)
                return null
            }
            val url = response.body()?.url
            if (!url.isNullOrBlank()) {
                score(candidate.preset.orEmpty(), -1)
                val encrypted = candidate.format.protocol == "ctr-encrypted-hls"
                val ticket = response.body()?.licenseAuthToken
                val stream = PlayableStream(
                    url = url,
                    hls = candidate.format.protocol != "progressive",
                    licenseUri = ticket?.let { "$LICENSE_HOST/playback/widevine?license_token=$it" }
                        .takeIf { encrypted },
                )
                android.util.Log.i(
                    "NorppaStream",
                    "fresh ${track.id} ${url.substringBefore('?')}",
                )
                // Encrypted streams carry a one-shot ticket, so they skip the caches.
                if (!stream.isDrm) rememberStream(track.id, stream)
                return stream
            }
            score(candidate.preset.orEmpty(), +1)
        }
        eventLog.diagnostic(DiagnosticEvent.NO_PLAYABLE_STREAM)
        android.util.Log.w("NorppaStream", "no playable candidate for ${track.id}")
        return null
    }

    /**
     * Progressive is effectively gone from SoundCloud now; AAC HLS is what actually plays. `abr_sq`
     * is known-broken, so 160k AAC is the best of the working set.
     */
    private fun presetRank(candidate: app.norppa.data.model.Transcoding): Int = when {
        candidate.preset == "aac_160k" -> 0
        candidate.format.protocol == "hls" && candidate.format.mimeType?.contains("mp4") == true -> 1
        candidate.format.protocol == "progressive" -> 2
        else -> 3
    }

    private fun score(preset: String, delta: Int) {
        presetScore.merge(preset, delta) { old, change -> (old + change).coerceIn(-5, 5) }
    }

    /** Rate-limit headers ride on both the 200 and the 429; either way they say what is left. */
    private fun readQuota(response: retrofit2.Response<*>) {
        val headers = response.headers()
        val limit = headers["X-Ratelimit-Limit"]?.toIntOrNull()
        val remaining = headers["X-Ratelimit-Remaining"]?.toIntOrNull()
        val reset = headers["X-Ratelimit-Reset"]?.toLongOrNull()
        if (limit != null && remaining != null && reset != null) {
            _quota.value = StreamQuota(limit, remaining, reset)
        }
    }

    /**
     * Re-resolves a track the CDN refused, starting from a fresh copy of the track: the transcodings
     * carry a short-lived `track_authorization`, and api-v2 hands out the same signed URL for the
     * same transcoding otherwise.
     */
    suspend fun refreshStream(track: Track): PlayableStream? = withContext(Dispatchers.IO) {
        forgetStream(track.id)
        val fresh = runCatching { api.track(track.id) }.getOrNull()
        fetchStream(fresh ?: track)?.also { if (!it.isDrm) rememberStream(track.id, it) }
    }

    /**
     * Drops a URL that stopped working. The CDN signs URLs to a device and a moment in time, so one
     * that played an hour ago can answer 403 today; the cure is to ask for a new one.
     */
    fun forgetStream(trackId: Long) {
        streams.remove(trackId)
    }

    /**
     * In memory only, and only long enough to stop the queue prefetch from resolving the same track
     * twice — the window is resolved a few tracks ahead, so the URL is spent within seconds.
     *
     * Measured on a single URL, polled every minute: 200, 200, 200, 200, 200, then 403 at minute six,
     * and a fresh resolve of the same track returned a *different* signed URL that answered 200. The
     * signed `Policy` claims ~2 h and carries no IP condition, so its stated expiry is not the clock
     * that matters; SoundCloud re-signs the path, and the old signature dies. NewPipe reached the same
     * 5-minute figure (TeamNewPipe/NewPipe#12418). Hence: no cache that outlives a play.
     */
    private fun rememberStream(trackId: Long, stream: PlayableStream) {
        val now = System.currentTimeMillis()
        streams[trackId] = CachedStream(stream, now + STREAM_TTL_MS)
        if (streams.size > 400) {
            streams.entries.removeAll { (_, cached) -> cached.expiresAt <= now }
            if (streams.size > 400) streams.clear()
        }
    }

    // ---- local cache ----

    suspend fun cacheTracks(tracks: List<Track>) = withContext(Dispatchers.IO) {
        val rows = tracks.filter { it.id != 0L }.map { track ->
            TrackEntity(
                id = track.id,
                title = track.title,
                artist = track.artist,
                artworkUrl = track.artwork_url,
                duration = track.duration,
                json = json.encodeToString(Track.serializer(), track),
            )
        }
        if (rows.isEmpty()) return@withContext
        db.insertTracks(rows)
        rows.forEach { row ->
            db.updateTrackMeta(row.id, row.title, row.artist, row.artworkUrl, row.duration, row.json)
        }
        // Everything cached here — a mix, a station's next tracks, the feed, a like — is also evidence
        // of how its uploader names things, which is what smart scrobbling learns from. Stored without
        // the JSON: this corpus is thousands of rows, the play cache is hundreds.
        db.putSamples(
            tracks.filter { it.id != 0L }.map { track ->
                val sample = ScrobbleRules.CorpusSample.of(track)
                SampleEntity(
                    id = track.id,
                    title = sample.title,
                    uploader = sample.uploader,
                    artist = sample.artist,
                    album = sample.album,
                    genre = sample.genre,
                    seenAt = System.currentTimeMillis(),
                )
            },
        )
        db.pruneSamples(SAMPLE_KEEP)
        normalizer.observe(tracks.size)
    }

    /** The tracks behind [ids], in that order, as far as they are on the device. */
    suspend fun cachedTracks(ids: List<Long>): List<Track> = withContext(Dispatchers.IO) {
        val found = ids.chunked(500).flatMap { db.tracks(it) }.mapNotNull(::decodeCached).associateBy { it.id }
        ids.mapNotNull(found::get)
    }

    /** Files a play and returns its row, for [setListened] to say later how much of it was heard. */
    suspend fun markPlayed(track: Track): Long = withContext(Dispatchers.IO) {
        cacheTracks(listOf(track))
        val at = System.currentTimeMillis()
        db.markPlayed(track.id, at)
        val row = db.insertPlay(HistoryEntity(trackId = track.id, playedAt = at, listenedMs = 0L))
        db.pruneHistory(HISTORY_KEEP)
        // Server-history mode ("Local history" off): tell SoundCloud about the play, the way the web
        // player does. Guests have no token and the endpoint 401s for them.
        //
        // The service answers 204 whether or not it keeps the play — its own play-history list is
        // built from playbacks it saw, not from what a client reports — so the answer goes in the
        // troubleshooting log. A 204 that changed nothing is otherwise indistinguishable from a
        // failure to send at all, and that is exactly what it looks like from the shelf.
        if (!settings.deviceRecents.value && session.accessToken != null) {
            val startedAt = System.currentTimeMillis()
            runCatching { api.reportPlay(PlayHistoryEntry(track_urn = "soundcloud:tracks:${track.id}")) }
                .onSuccess { answer ->
                    eventLog.diagnostic(
                        DiagnosticEvent.PLAY_REPORTED,
                        code = answer.code(),
                        elapsedMs = System.currentTimeMillis() - startedAt,
                    )
                }
                .onFailure { failure ->
                    android.util.Log.w("NorppaHome", "play report failed", failure)
                    eventLog.diagnostic(DiagnosticEvent.PLAY_REPORTED, code = 0)
                }
        }
        row
    }

    suspend fun setListened(row: Long, listenedMs: Long) = db.setListened(row, listenedMs)

    fun decodeCached(entity: TrackEntity): Track? =
        runCatching { json.decodeFromString(Track.serializer(), entity.json) }.getOrNull()

    private companion object {
        /** Where the web player sends its Widevine challenges; the ticket goes on the query string. */
        const val LICENSE_HOST = "https://license.media-streaming.soundcloud.cloud"

        /** How many seen tracks the learning corpus keeps. A few months of browsing, ~100 bytes each. */
        const val SAMPLE_KEEP = 4000

        /** How many rows of the server's listening history the home shelf asks for. */
        const val RECENTS_LIMIT = 50

        /** How many plays the listening history keeps — about a month of listening, ~10 bytes each. */
        const val HISTORY_KEEP = 20_000

        /** Two hundred to a page. */
        const val FOLLOWINGS_PAGES = 10

        /** Long enough for the prefetch window, short enough that no play reuses a stale signature. */
        const val STREAM_TTL_MS = 60_000L

        /** `GET /tracks?ids=` takes a comma-separated list; more than this is dropped by the server. */
        const val TRACK_IDS_LIMIT = 50

        /** How many times the home feed and a batch of track ids are asked for before giving up. */
        const val HOME_ATTEMPTS = 2
        const val TRACKS_ATTEMPTS = 2

        /** The wait between those attempts: one retry, not a backoff curve. */
        const val HOME_RETRY_DELAY_MS = 400L

        /** How long the full followings list is reused; it only changes when you follow someone. */
        const val FOLLOWINGS_TTL_MS = 5 * 60_000L

        /** How long the merged follow feed is reused before the feed tab asks again. */
        const val FEED_TTL_MS = 5 * 60_000L

        /** How many activity pages a profile's reposts are worth before giving up on finding more. */
        const val REPOST_PAGES = 6
    }
}
