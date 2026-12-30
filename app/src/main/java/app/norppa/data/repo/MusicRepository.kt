package app.norppa.data.repo

import app.norppa.data.DiagnosticEvent
import app.norppa.data.EventLog
import app.norppa.data.PlayStart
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
import app.norppa.data.model.Transcoding
import app.norppa.data.model.User
import app.norppa.data.model.WebProfile
import app.norppa.data.model.asPosts
import app.norppa.data.remote.Answers
import app.norppa.data.remote.WebBridge
import app.norppa.data.remote.PlayHistoryEntry
import app.norppa.data.remote.SoundCloudApi
import app.norppa.data.remote.attempt
import app.norppa.data.remote.SessionStore
import app.norppa.data.remote.retryAfterMs
import app.norppa.data.scrobble.ScrobbleRules
import app.norppa.data.scrobble.TrackNormalizer
import app.norppa.di.ApplicationScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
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
    val preset: String? = null,
) {
    val isDrm: Boolean get() = licenseUri != null
}

/** A temporary failure is not evidence that the queue entry is unplayable. */
internal sealed interface StreamLookup {
    data class Ready(val stream: PlayableStream) : StreamLookup
    data object Unavailable : StreamLookup
    data object RetryLater : StreamLookup
}

/** Null means the caller may start a network lookup. */
internal fun streamBeforeNetwork(
    track: Track, download: PlayableStream?, cached: PlayableStream?, limited: Boolean,
): StreamLookup? {
    if (track.isGoPlusLocked) return StreamLookup.Unavailable
    if (!track.isDrm) (download ?: cached)?.let { return StreamLookup.Ready(it) }
    return if (limited) StreamLookup.RetryLater else null
}

/** One play: the track, and when it was played. Two sources of them are merged for Home's shelf. */
data class PlayedTrack(val track: Track, val playedAt: Long)
data class HistoryPage(val plays: List<PlayedTrack>, val next: String?)

internal fun historyMillis(timestamp: Long): Long =
    if (timestamp in 1L..9_999_999_999L) timestamp * 1000 else timestamp

/**
 * Browsing, searching, resolving streams and recording plays. Library edits live in [LibraryRepository].
 *
 * One for the whole app: the player, the downloads and the pages share what it knows about streams,
 * the stream limit and what is on disk.
 */
@Singleton
class MusicRepository @Inject constructor(
    private val api: SoundCloudApi,
    private val device: DevicePlaylists,
    private val webBridge: WebBridge,
    private val json: Json,
    private val db: NorppaDb,
    private val session: SessionStore,
    private val settings: SettingsStore,
    private val normalizer: TrackNormalizer,
    private val eventLog: EventLog,
    @ApplicationScope private val scope: CoroutineScope,
) {

    private val answers = Answers(scope)

    /** Another account sees other things. */
    fun forgetAll() {
        answers.forget()
        feedCache = null
    }

    /** After an edit. */
    fun forgetPlaylists() {
        answers.forget("playlist/")
        answers.forget("user-playlists/")
    }

    // ---- stream resolution ----

    private data class CachedStream(val stream: PlayableStream, val expiresAt: Long)

    /**
     * Signed stream URLs, and the tracks being resolved right now, so that a replay or a second caller costs no
     * request: SoundCloud answers too many of them with 429.
     */
    private val streams = ConcurrentHashMap<Long, CachedStream>()
    private val resolving = ConcurrentHashMap<Long, Deferred<StreamLookup>>()

    /**
     * Tracks that are on disk, with the URI Media3 wrote them under. Asking for that exact URI plays them from the
     * cache, with nothing resolved over the network.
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

    /** Set when SoundCloud answers 429; while it is in the future, no stream call is attempted. */
    @Volatile private var rateLimitedUntil = 0L

    /** How long the current cool-down still has to run. Zero means stream calls are allowed. */
    fun rateLimitedForMs(): Long =
        (rateLimitedUntil - System.currentTimeMillis()).coerceAtLeast(0L)

    /**
     * Stays away until the quota window resets: `Retry-After`, else `X-Ratelimit-Reset` (epoch seconds), else a
     * minute. At most an hour, because a longer silence looks like a broken app.
     */
    private fun noteRateLimited(response: retrofit2.Response<*>) {
        val now = System.currentTimeMillis()
        val retryAfter = response.headers()["Retry-After"]?.let(::retryAfterMs)
        val reset = response.headers()["X-Ratelimit-Reset"]?.toLongOrNull()
            ?.times(1_000L)?.minus(now)
        val wait = (retryAfter ?: reset ?: 60_000L).coerceIn(5_000L, 3_600_000L)
        val until = now + wait
        if (until > rateLimitedUntil) rateLimitedUntil = until
    }

    suspend fun me(token: String? = null): User = api.me(token?.let { "OAuth $it" }).also { user ->
        session.update { it.edited(user.id) { account -> account.copy(username = user.username, avatarUrl = user.avatar_url) } }
    }

    /** A playlist by numeric id, or by urn when it is one of the generated ones. */
    suspend fun playlist(key: String): Playlist? = if (key.startsWith("device:")) {
        device.snapshot().firstOrNull { "device:${it.key}" == key }?.playlist()
    } else answers.get("playlist/$key", PAGE_TTL_MS) {
        val playlist = when {
            key.startsWith("soundcloud:playlists:") -> api.playlist(key.substringAfterLast(':').toLong())
            key.startsWith("soundcloud:") -> api.systemPlaylist(key)
            else -> api.playlist(key.toLong())
        }
        // api-v2 only fills in the first five entries of a playlist; the rest arrive as stubs (`{id, kind, policy}`).
        // They are fetched by id, at most fifty at a time.
        val stubs = playlist.tracks.orEmpty()
        val missing = stubs.filter { it.title.isBlank() }.map { it.id }.filter { it != 0L }.distinct()
        if (missing.isEmpty()) return@get playlist
        val fetched = coroutineScope {
            val gate = Semaphore(TRACKS_AT_ONCE)
            missing.chunked(TRACK_IDS_LIMIT).map { chunk -> async { gate.withPermit { tracksOf(chunk) } } }.awaitAll()
        }.flatten().associateBy { it.id }
        // A track that is gone or private never resolves; leaving a blank row for it would be
        // the same bug in a smaller form.
        val tracks = stubs.mapNotNull { stub -> if (stub.title.isNotBlank()) stub else fetched[stub.id] }
        // The count stays the release's own. Overwriting it with the number of rows that resolved
        // made a half-resolved playlist look whole, which is how the missing rows stayed invisible.
        playlist.copy(tracks = tracks, track_count = maxOf(playlist.track_count, tracks.size),
            originalTrackIds = stubs.map { it.id })
    }

    /**
     * A chunk that fails is asked for once more: a playlist that resolves 44 of its 49 rows looks like
     * a release with five tracks missing.
     */
    private suspend fun tracksOf(ids: List<Long>): List<Track> {
        repeat(TRACKS_ATTEMPTS) { round ->
            attempt { api.tracksByIds(ids.joinToString(",")) }?.let { return it }
            if (round < TRACKS_ATTEMPTS - 1) delay(HOME_RETRY_DELAY_MS)
        }
        return emptyList()
    }

    /**
     * The home feed. Asked for twice before a failure is believed: the first call of a cold start is
     * the one that times out.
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

    suspend fun serverRecentTracks(limit: Int = RECENTS_LIMIT): List<PlayedTrack> =
        answers.get("recents/${session.profile.value}/$limit", RECENTS_TTL_MS) {
            historyPage(limit = limit).plays
        }.orEmpty()

    /** Explicit History refreshes always ask the server, even if Home has a cached shelf. */
    suspend fun historyPage(cursor: String? = null, limit: Int = RECENTS_LIMIT): HistoryPage {
        val page = if (cursor == null) api.playHistoryTracks(limit) else {
            require(cursor.startsWith("https://api-v2.soundcloud.com/me/play-history/tracks?"))
            api.nextHistory(cursor)
        }
        val played = page.collection.mapNotNull { row ->
            row.track?.let { PlayedTrack(it, historyMillis(row.played_at)) }
        }
        if (played.isNotEmpty()) cacheTracks(played.map { it.track })
        return HistoryPage(played, page.next_href?.takeUnless { it.isBlank() || it == cursor })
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

    /** SoundCloud's own station of a track: about fifty, the same ones in the same order whenever it is asked. */
    suspend fun trackStation(trackId: Long): List<Track> =
        playlist("soundcloud:system-playlists:track-stations:$trackId")?.tracks.orEmpty()

    suspend fun related(trackId: Long, limit: Int = 20, offset: Int = 0): List<Track> =
        answers.get("related/$trackId/$limit/$offset", PAGE_TTL_MS) { api.relatedTracks(trackId, limit, offset).collection }
            .orEmpty()
            .filter { it.id != trackId }

    suspend fun user(id: Long): User? = answers.get("user/$id", PAGE_TTL_MS) { api.user(id) }

    suspend fun userTracks(id: Long, limit: Int = 20, offset: Int = 0): List<Track> =
        answers.get("user-tracks/$id/$limit/$offset", PAGE_TTL_MS) { api.userTracks(id, limit, offset).collection }.orEmpty()

    suspend fun userTopTracks(id: Long): List<Track> =
        answers.get("user-top/$id", PAGE_TTL_MS) { api.userTopTracks(id).collection }.orEmpty()

    /** The albums an account released: playlists with `is_album`, on their own profile tab. */
    suspend fun userAlbums(id: Long, limit: Int = 20, offset: Int = 0): List<Playlist> =
        answers.get("user-playlists/albums/$id/$limit/$offset", PAGE_TTL_MS) { api.userAlbums(id, limit, offset).collection }
            .orEmpty()

    /**
     * The playlists an account made, minus the albums. `/playlists` mixes both, so a profile that
     * draws the two tabs side by side would list every album twice.
     */
    suspend fun userPlaylistsOnly(id: Long, limit: Int = 20, offset: Int = 0): List<Playlist> =
        answers.get("user-playlists/own/$id/$limit/$offset", PAGE_TTL_MS) {
            attempt { api.userPlaylistsWithoutAlbums(id, limit, offset) }?.collection
                ?: api.userPlaylists(id, limit, offset).collection.filterNot { it.isAlbum }
        }.orEmpty()

    /** The links an account lists beside its description. Keyed by urn; a bare id is refused. */
    suspend fun webProfiles(userId: Long): List<WebProfile> =
        answers.get("links/$userId", PAGE_TTL_MS) { api.webProfiles("soundcloud:users:$userId") }.orEmpty()
            .filter { it.url.isNotBlank() }
            .distinctBy { it.url }

    /**
     * What an account reposted, newest first. Read out of the activity stream, because api-v2 has no list of
     * reposts, and followed over several pages, because uploads can bury them.
     */
    suspend fun userReposts(id: Long, limit: Int = 60, pages: Int = REPOST_PAGES): List<StreamItem> = answers.get("reposts/$id/$limit/$pages", PAGE_TTL_MS) {
        val found = mutableListOf<StreamItem>()
        var page = api.userStream(id, 50)
        var guard = 0
        while (true) {
            found += page.collection.filter { it.isRepost && (it.track != null || it.playlist != null) }
            val next = page.next_href
            if (found.size >= limit || next == null || ++guard >= pages) break
            page = attempt { api.nextStream(next) } ?: break
        }
        found.distinctBy { it.track?.id ?: it.playlist?.routeKey ?: it.uuid.orEmpty() }.take(limit)
    }.orEmpty()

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
    suspend fun relatedArtists(id: Long): List<User> =
        answers.get("related-artists/$id", PAGE_TTL_MS) { api.relatedArtists(id).collection }.orEmpty()

    /**
     * Who you follow. Answered from a five-minute cache because three screens ask for the same big
     * list — the feed, every artist page (to draw the follow button) and the follow check itself —
     * and each of those was a full page of users.
     */
    suspend fun followings(): List<User> {
        val id = session.userId ?: return emptyList()
        return answers.get("followings/$id", PAGE_TTL_MS) {
            var page = api.followings(id, limit = 200)
            val users = page.collection.toMutableList()
            var guard = 0
            while (guard++ < FOLLOWINGS_PAGES) {
                val next = page.next_href ?: break
                page = attempt { api.nextUsers(next) } ?: break
                users += page.collection
            }
            users.toList()
        }.orEmpty()
    }

    /** Called after a follow or unfollow, which is the only thing that changes the answer. */
    fun forgetFollowings() = answers.forget("followings/")

    /**
     * The first page of the account's own stream: uploads and reposts of the people it follows. When
     * SoundCloud will not hand that out, a handful of artists are asked one by one instead.
     */
    suspend fun feed(force: Boolean = false): FeedPage = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val owner = session.userId ?: return@withContext FeedPage(emptyList())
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
    suspend fun resolveStream(track: Track): PlayableStream? = (lookupStream(track) as? StreamLookup.Ready)?.stream

    internal fun canAttempt(track: Track) = !track.isGoPlusLocked ||
        (track.policy.equals("SNIP", true) && session.accessToken != null)

    // A guest or cached listing may only contain a preview. Ask again using the active account.
    internal suspend fun lookupStream(track: Track): StreamLookup = withContext(Dispatchers.IO) {
        if (track.isGoPlusLocked && canAttempt(track)) return@withContext freshLookup(track.id)
        val cached = streams[track.id]?.let { entry ->
            if (entry.expiresAt > System.currentTimeMillis()) entry.stream
            else {
                streams.remove(track.id, entry)
                null
            }
        }
        val local = streamBeforeNetwork(track, offline[track.id], cached, rateLimitedForMs() > 0)
        if (local == StreamLookup.RetryLater) eventLog.diagnostic(DiagnosticEvent.STREAM_RATE_LIMITED)
        if (local != null) return@withContext local
        // Two callers can want the same track at the same moment (the queue window and the
        // recommender). One fetch, both waiting on it.
        val mine = scope.async(start = CoroutineStart.LAZY) {
            // Device backups never carry media credentials. Resolve in the current session.
            val source = if (track.kind == "device-track") attempt { api.track(track.id) } else track
            when {
                source == null -> StreamLookup.RetryLater
                source.isGoPlusLocked -> StreamLookup.Unavailable
                else -> fetchStream(source)
            }
        }
        val existing = resolving.putIfAbsent(track.id, mine)
        if (existing != null) {
            mine.cancel()
            return@withContext existing.await()
        }
        mine.invokeOnCompletion { resolving.remove(track.id, mine) }
        mine.await()
    }

    internal suspend fun freshLookup(id: Long): StreamLookup {
        if (rateLimitedForMs() > 0) return StreamLookup.RetryLater
        val current = attempt { api.track(id) } ?: return StreamLookup.RetryLater
        return fetchStream(current)
    }

    // A cached local AAC playlist must not hide an MP3 a file-only renderer can play.
    internal suspend fun lookupDlnaStream(track: Track): StreamLookup = withContext(Dispatchers.IO) {
        if (!canAttempt(track) || rateLimitedForMs() > 0) return@withContext lookupStream(track)
        val source = if (track.kind == "device-track" || track.isGoPlusLocked) {
            attempt { api.track(track.id) } ?: return@withContext StreamLookup.RetryLater
        } else track
        val formats = source.media?.transcodings.orEmpty()
        if (formats.none { it.isFullMp3() } && !source.isDrm) return@withContext lookupStream(source)
        val cached = streams[source.id]?.takeIf { it.expiresAt > System.currentTimeMillis() }?.stream
        val fallback = streamBeforeNetwork(source, offline[source.id], cached, limited = false)
        if (fallback is StreamLookup.Ready && !fallback.stream.hls) return@withContext fallback
        val result = fetchStream(source, preferDlna = true)
        if (result is StreamLookup.Ready) result else fallback ?: result
    }

    private suspend fun fetchStream(
        track: Track,
        preferDlna: Boolean = false,
        replacing: PlayableStream? = null,
    ): StreamLookup {
        if (track.isGoPlusLocked) return StreamLookup.Unavailable
        val updateLocalCache = !preferDlna && replacing == null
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
            .filter { replacing == null || it.matchesStream(replacing) }
            .sortedWith(
                compareBy(
                    { candidate -> if (preferDlna) candidate.dlnaRank() else 0 },
                    // Whatever failed before goes last; whatever played goes first.
                    { candidate -> presetScore[candidate.preset.orEmpty()] ?: 0 },
                    { candidate -> presetRank(candidate) },
                ),
            )
        var transientFailure = false
        for (candidate in candidates) {
            if (rateLimitedForMs() > 0) return StreamLookup.RetryLater
            val response = attempt { api.streamUrl(candidate.url, track.track_authorization) }
            eventLog.diagnostic(DiagnosticEvent.STREAM_REQUEST, code = response?.code() ?: 0)
            if (response == null) {
                transientFailure = true
                continue
            }
            if (response.code() in 500..599 || response.code() == 408) transientFailure = true
            if (!response.isSuccessful) {
                android.util.Log.w(
                    "NorppaStream",
                    "${track.id} ${candidate.format.protocol} -> ${response.code()}",
                )
            }
            if (response.code() == 429) {
                // Trying the other transcodings now would only deepen the hole.
                noteRateLimited(response)
                return StreamLookup.RetryLater
            }
            val url = response.body()?.url
            if (!url.isNullOrBlank()) {
                val encrypted = candidate.format.protocol == "ctr-encrypted-hls"
                val ticket = response.body()?.licenseAuthToken
                if (encrypted && ticket.isNullOrBlank()) continue
                if (updateLocalCache) score(candidate.preset.orEmpty(), -1)
                val stream = PlayableStream(
                    url = url,
                    preset = candidate.preset,
                    hls = candidate.format.protocol != "progressive",
                    licenseUri = ticket?.let { "$LICENSE_HOST/playback/widevine?license_token=$it" }
                        .takeIf { encrypted },
                )
                android.util.Log.i(
                    "NorppaStream",
                    "fresh ${track.id} ${url.substringBefore('?')}",
                )
                // Encrypted streams carry a one-shot ticket, so they skip the caches.
                if (!stream.isDrm && updateLocalCache) rememberStream(track.id, stream)
                return StreamLookup.Ready(stream)
            }
            if (updateLocalCache) score(candidate.preset.orEmpty(), +1)
        }
        if (transientFailure) return StreamLookup.RetryLater
        eventLog.diagnostic(DiagnosticEvent.NO_PLAYABLE_STREAM)
        android.util.Log.w("NorppaStream", "no playable candidate for ${track.id}")
        return StreamLookup.Unavailable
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

    /**
     * Re-resolves a track the CDN refused, starting from a fresh copy of the track: the transcodings
     * carry a short-lived `track_authorization`, and api-v2 hands out the same signed URL for the
     * same transcoding otherwise.
     */
    suspend fun refreshStream(track: Track, replacing: PlayableStream? = null): PlayableStream? = withContext(Dispatchers.IO) {
        if (replacing == null) forgetStream(track.id)
        val fresh = runCatching { api.track(track.id) }.getOrNull()
        (fetchStream(fresh ?: track, replacing = replacing) as? StreamLookup.Ready)?.stream
    }

    /**
     * Drops a URL that stopped working. The CDN signs URLs to a device and a moment in time, so one
     * that played an hour ago can answer 403 today; the cure is to ask for a new one.
     */
    fun forgetStream(trackId: Long) {
        streams.remove(trackId)
    }

    /**
     * In memory only, and only for the few minutes a signed URL works. It answers 403 after about five, although
     * its `Policy` claims two hours (see TeamNewPipe/NewPipe#12418).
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
        // Portable metadata must never replace a complete SoundCloud record.
        val portable = tracks.filter { it.kind == "device-track" }.mapTo(hashSetOf()) { it.id }
        rows.forEach { row ->
            if (row.id in portable) return@forEach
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
    internal suspend fun markPlayed(start: PlayStart): Long = withContext(Dispatchers.IO) {
        val owner = start.owner
        val track = start.track
        cacheTracks(listOf(track))
        val row = db.insertPlay(start.history)
        db.pruneHistory(owner, HISTORY_KEEP)
        if (!settings.deviceRecents.value && session.accessToken != null && session.profile.value == owner) {
            val entry = PlayHistoryEntry(
                track_urn = "soundcloud:tracks:${track.id}",
                context_urn = start.from?.likeKey?.takeIf { it.isNotBlank() },
            )
            val startedAt = System.currentTimeMillis()
            val code = attempt {
                val answer = webBridge.request(
                    "POST", "https://api-v2.soundcloud.com/me/play-history",
                    json.encodeToString(PlayHistoryEntry.serializer(), entry),
                    solveChallenge = false,
                )
                // Never repeat a POST whose delivery is uncertain.
                if (answer.unsent && owner == session.profile.value && !settings.deviceRecents.value) {
                    api.reportPlay(entry).code()
                } else answer.code
            } ?: 0
            answers.forget("recents/$owner/")
            eventLog.diagnostic(
                DiagnosticEvent.PLAY_REPORTED, code = code,
                elapsedMs = System.currentTimeMillis() - startedAt,
            )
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

        /** How long a page is shown again without asking: a visit and the way back. */
        const val PAGE_TTL_MS = 5 * 60_000L
        const val RECENTS_TTL_MS = 20_000L

        /** How many batches of a long playlist are fetched side by side. */
        const val TRACKS_AT_ONCE = 4

        /** How long the merged follow feed is reused before the feed tab asks again. */
        const val FEED_TTL_MS = 5 * 60_000L

        /** How many activity pages a profile's reposts are worth before giving up on finding more. */
        const val REPOST_PAGES = 7
    }
}

private fun Transcoding.isFullMp3() = format.protocol == "progressive" &&
    (format.mimeType == null || format.mimeType.substringBefore(';').trim().equals("audio/mpeg", true)) &&
    snipped != true && !url.contains("/preview/")

internal fun Transcoding.dlnaRank(): Int = when {
    isFullMp3() -> 0
    format.protocol == "hls" -> 1
    format.protocol == "progressive" -> 2
    else -> 3
}

// The proxy keeps the original response type and, for HLS, the receiver's segment IDs.
internal fun Transcoding.matchesStream(stream: PlayableStream): Boolean =
    (stream.preset == null || preset == stream.preset) && format.protocol == when {
        stream.isDrm -> "ctr-encrypted-hls"
        stream.hls -> "hls"
        else -> "progressive"
    }
