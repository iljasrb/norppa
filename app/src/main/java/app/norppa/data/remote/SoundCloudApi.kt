package app.norppa.data.remote

import app.norppa.data.model.Collection
import app.norppa.data.model.DownloadRedirect
import app.norppa.data.model.IdCollection
import app.norppa.data.model.LikeItem
import app.norppa.data.model.Playlist
import app.norppa.data.model.SelectionCollection
import app.norppa.data.model.StreamItem
import app.norppa.data.model.StreamUrlResponse
import app.norppa.data.model.Track
import app.norppa.data.model.UrnCollection
import app.norppa.data.model.User
import app.norppa.data.model.WebProfile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.PUT
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Tag
import retrofit2.http.Url

/**
 * The private api-v2 the soundcloud.com web player uses. Not official, not documented, breaks
 * occasionally. Every request needs a `client_id`; signed-in calls also need `Authorization: OAuth …`
 * (see [AuthInterceptor]).
 */
interface SoundCloudApi {

    @GET("me")
    suspend fun me(@Header("Authorization") authorization: String? = null): User

    /**
     * What a permalink names: a track, a user or a playlist, told apart by `kind`. Takes the address as a person
     * would paste it, and answers 404 for anything gone, private or never there.
     */
    @GET("resolve")
    suspend fun resolve(@Query("url") url: String): JsonObject

    /*
     * One endpoint per tab of the site's search page, with the site's own limits: it asks for 20 of
     * each and tags every list request `linked_partitioning=1`. There is no `search/people` — the
     * People tab reads `search/users` — and albums are a search of their own, though
     * [searchPlaylists] still mixes albums into its results, as the site's Playlists tab does.
     */
    @GET("search/tracks")
    suspend fun searchTracks(
        @Query("q") query: String,
        @Query("limit") limit: Int = 20,
        @Query("offset") offset: Int = 0,
        @Query("linked_partitioning") linkedPartitioning: Int = 1,
    ): Collection<Track>

    @GET("search/users")
    suspend fun searchUsers(
        @Query("q") query: String,
        @Query("limit") limit: Int = 20,
        @Query("offset") offset: Int = 0,
        @Query("linked_partitioning") linkedPartitioning: Int = 1,
    ): Collection<User>

    @GET("search/albums")
    suspend fun searchAlbums(
        @Query("q") query: String,
        @Query("limit") limit: Int = 20,
        @Query("offset") offset: Int = 0,
        @Query("linked_partitioning") linkedPartitioning: Int = 1,
    ): Collection<Playlist>

    @GET("search/playlists")
    suspend fun searchPlaylists(
        @Query("q") query: String,
        @Query("limit") limit: Int = 20,
        @Query("offset") offset: Int = 0,
        @Query("linked_partitioning") linkedPartitioning: Int = 1,
    ): Collection<Playlist>

    @GET("tracks/{id}")
    suspend fun track(@Path("id") id: Long): Track

    @GET("tracks/{id}/related")
    suspend fun relatedTracks(
        @Path("id") id: Long,
        @Query("limit") limit: Int = 20,
        @Query("offset") offset: Int = 0,
    ): Collection<Track>

    /** The home feed: one shelf per "selection", each with its own items inline. */
    @GET("mixed-selections")
    suspend fun mixedSelections(
        @Query("limit") limit: Int = 20,
        @Query("offset") offset: Int = 0,
        @Query("linked_partitioning") partitioned: Int = 1,
    ): SelectionCollection

    /**
     * The server's listening history, newest first. The home feed's `recently-played` is not this: it lists the
     * profiles that were opened.
     */
    @GET("me/play-history/tracks")
    suspend fun playHistoryTracks(
        @Query("limit") limit: Int = 50,
        @Query("linked_partitioning") partitioned: Int = 1,
    ): PlayHistoryCollection

    /** Fetch many tracks at once; system playlists only carry ids. */
    @GET("tracks")
    suspend fun tracksByIds(@Query("ids") ids: String): List<Track>

    /** Generated playlists ("Your Mix 1", "Daily Drops", an artist station) only exist by urn. */
    @GET("system-playlists/{urn}")
    suspend fun systemPlaylist(@Path(value = "urn", encoded = true) urn: String): Playlist

    /**
     * The original file a downloadable track ships with: a signed S3 link, so it needs no
     * `Authorization` header of its own and expires about two minutes after it is issued.
     */
    @GET("tracks/{id}/download")
    suspend fun trackDownload(@Path("id") id: Long): DownloadRedirect

    /*
     * The comment *list* is not here: api-v2 has no like data for one, so the list is read from
     * graph.soundcloud.com instead — see [app.norppa.data.remote.CommentGraph].
     */

    /** Removal only: the edge refuses to create a comment over plain HTTP, see [WebBridge]. */
    @DELETE("comments/{id}")
    suspend fun deleteComment(@Path("id") id: Long): Response<Unit>

    @GET("users/{id}")
    suspend fun user(@Path("id") id: Long): User

    @GET("users/{id}/tracks")
    suspend fun userTracks(
        @Path("id") id: Long,
        @Query("limit") limit: Int = 20,
        @Query("offset") offset: Int = 0,
        @Query("linked_partitioning") linkedPartitioning: Int = 1,
    ): Collection<Track>

    @GET("users/{id}/toptracks")
    suspend fun userTopTracks(
        @Path("id") id: Long,
        @Query("limit") limit: Int = 10,
    ): Collection<Track>

    /** "Fans also like": the accounts a profile is adjacent to. */
    @GET("users/{id}/relatedartists")
    suspend fun relatedArtists(
        @Path("id") id: Long,
        @Query("limit") limit: Int = 10,
    ): Collection<User>

    @GET("users/{id}/playlists")
    suspend fun userPlaylists(
        @Path("id") id: Long,
        @Query("limit") limit: Int = 20,
        @Query("offset") offset: Int = 0,
    ): Collection<Playlist>

    /** Albums are playlists with `is_album`. `playlists_without_albums` leaves them out, so none is listed twice. */
    @GET("users/{id}/albums")
    suspend fun userAlbums(
        @Path("id") id: Long,
        @Query("limit") limit: Int = 20,
        @Query("offset") offset: Int = 0,
    ): Collection<Playlist>

    @GET("users/{id}/playlists_without_albums")
    suspend fun userPlaylistsWithoutAlbums(
        @Path("id") id: Long,
        @Query("limit") limit: Int = 20,
        @Query("offset") offset: Int = 0,
    ): Collection<Playlist>

    /** The links an account lists on its page. Keyed by urn: a bare id answers 400. */
    @GET("users/{urn}/web-profiles")
    suspend fun webProfiles(@Path("urn", encoded = true) urn: String): List<WebProfile>

    /**
     * An account's uploads and reposts, newest first. `next_href` has to be followed verbatim. There is no other
     * way to read reposts: `users/{id}/reposts` does not exist.
     */
    @GET("stream/users/{id}")
    suspend fun userStream(
        @Path("id") id: Long,
        @Query("limit") limit: Int = 50,
    ): Collection<StreamItem>

    /** What the people this account follows uploaded and reposted, newest first. OAuth required. */
    @GET("stream")
    suspend fun stream(@Query("limit") limit: Int = 40): Collection<StreamItem>

    @GET
    suspend fun nextStream(@Url url: String): Collection<StreamItem>

    @GET("users/{id}/likes")
    suspend fun userLikes(
        @Path("id") id: Long,
        @Query("limit") limit: Int = 100,
        @Query("offset") offset: Int = 0,
        @Query("linked_partitioning") linkedPartitioning: Int = 1,
    ): Collection<LikeItem>

    /** Likes again, under the name the newer payloads use; paged by `next_href` like the others. */
    @GET
    suspend fun nextUserLikes(@Url url: String): Collection<LikeItem>

    @GET("users/{id}/followings")
    suspend fun followings(
        @Path("id") id: Long,
        @Query("limit") limit: Int = 50,
        @Query("linked_partitioning") linkedPartitioning: Int = 1,
    ): Collection<User>

    @GET
    suspend fun nextUsers(@Url url: String): Collection<User>

    @GET("playlists/{id}")
    suspend fun playlist(@Path("id") id: Long): Playlist

    /**
     * Exchanges a transcoding URL for a signed, playable one. The raw [Response], because a 429 says in its
     * headers how long to stay away.
     */
    @GET
    suspend fun streamUrl(
        @Url transcodingUrl: String,
        @Query("track_authorization") trackAuthorization: String? = null,
    ): retrofit2.Response<StreamUrlResponse>

    // ---- cursor pagination (every `next_href` is a full URL) ----
    @GET
    suspend fun nextHistory(@Url url: String): PlayHistoryCollection

    @GET
    suspend fun nextLikes(@Url url: String): Collection<LikeItem>

    // ---- writes (DataDome blocks some of these from plain HTTP; see WebBridge) ----
    @PUT("users/{userId}/track_likes/{trackId}")
    suspend fun likeTrack(@Path("userId") userId: Long, @Path("trackId") trackId: Long): Response<Unit>

    @DELETE("users/{userId}/track_likes/{trackId}")
    suspend fun unlikeTrack(@Path("userId") userId: Long, @Path("trackId") trackId: Long): Response<Unit>

    /** Playlists and albums are liked by id, and the ones SoundCloud makes by urn, on a path of their own. */
    @PUT("users/{userId}/playlist_likes/{id}")
    suspend fun likePlaylist(@Path("userId") userId: Long, @Path("id") playlistId: Long): Response<Unit>

    @DELETE("users/{userId}/playlist_likes/{id}")
    suspend fun unlikePlaylist(@Path("userId") userId: Long, @Path("id") playlistId: Long): Response<Unit>

    @PUT("users/{userId}/system_playlist_likes/{urn}")
    suspend fun likeSystemPlaylist(
        @Path("userId") userId: Long,
        @Path(value = "urn", encoded = true) urn: String,
    ): Response<Unit>

    @DELETE("users/{userId}/system_playlist_likes/{urn}")
    suspend fun unlikeSystemPlaylist(
        @Path("userId") userId: Long,
        @Path(value = "urn", encoded = true) urn: String,
    ): Response<Unit>

    @GET("me/playlist_likes/ids")
    suspend fun myLikedPlaylistIds(@Query("limit") limit: Int = 5000): IdCollection

    @GET("me/system_playlist_likes/urns")
    suspend fun myLikedSystemPlaylistUrns(@Query("limit") limit: Int = 5000): UrnCollection

    /** Follow and unfollow, on the web player's paths: the public API's `PUT` answers 403 to anything but a browser. */
    @POST("me/followings/{id}")
    suspend fun follow(@Path("id") userId: Long): Response<Unit>

    @DELETE("me/followings/{id}")
    suspend fun unfollow(@Path("id") userId: Long): Response<Unit>

    /*
     * Reposts. A track is reposted onto the caller's own profile by a `PUT` on
     * `me/track_reposts/{id}` and taken back by a `DELETE` on the same path; a playlist — and an
     * album, which is a playlist — goes through `me/playlist_reposts/{id}`. There is no
     * `me/album_reposts` (404) and no `users/{id}/track_reposts` (404), so the `me/` paths are the
     * only ones. An anonymous `PUT` answers 403 and the `DELETE` 401, which is why the write itself
     * goes through [app.norppa.data.remote.WebBridge] and only falls back to these.
     */
    @PUT("me/track_reposts/{id}")
    suspend fun repostTrack(@Path("id") trackId: Long): Response<Unit>

    @DELETE("me/track_reposts/{id}")
    suspend fun unrepostTrack(@Path("id") trackId: Long): Response<Unit>

    @PUT("me/playlist_reposts/{id}")
    suspend fun repostPlaylist(@Path("id") playlistId: Long): Response<Unit>

    @DELETE("me/playlist_reposts/{id}")
    suspend fun unrepostPlaylist(@Path("id") playlistId: Long): Response<Unit>

    /*
     * Playlist edits, for the plain client. The bridge runs them first (see [WebBridge]) because a
     * `PUT` is the one verb the edge answers with a challenge instead of a verdict, but the bridge
     * being challenged is not the request being wrong: measured on api-v2, a `PUT` from this client
     * is answered 200/204 while the identical call from the WebView is answered 403 with DataDome's
     * captcha page. Playlist edits used to have no route but the bridge, which is why adding to a
     * playlist was the one write that never landed.
     *
     * The raw response body is kept because a create answers with the new playlist and the caller
     * decodes it, exactly as it does with the bridge's answer.
     */
    @POST("playlists")
    suspend fun createPlaylistPlain(@Body body: RequestBody): Response<ResponseBody>

    @GET("playlists/{id}?representation=full")
    suspend fun playlistForEdit(@Path("id") id: Long, @Tag accountRead: AccountRead = AccountRead): Response<ResponseBody>

    @PUT("playlists/{id}")
    suspend fun updatePlaylistPlain(@Path("id") id: Long, @Body body: RequestBody): Response<ResponseBody>

    @DELETE("playlists/{id}")
    suspend fun deletePlaylistPlain(@Path("id") id: Long): Response<ResponseBody>

    /**
     * Every track this account has reposted, as ids, in one call — the repost button's state, the way
     * `me/track_likes/ids` is the like button's. OAuth required; anonymous gets 401.
     */
    @GET("me/track_reposts/ids")
    suspend fun myRepostedTrackIds(): IdCollection

    @GET
    suspend fun nextIds(@Url url: String): IdCollection

    /** Reports one play to the server's listening history, as the web player does. Anonymous gets 401. */
    @POST("me/play-history")
    suspend fun reportPlay(@Body body: PlayHistoryEntry): Response<Unit>

}

object AccountRead

/** One row of `GET me/play-history/tracks`: when the play happened, and the track that was played. */
@Serializable
data class PlayHistoryItem(
    val played_at: Long = 0L,
    val track: Track? = null,
)

/** Response of `GET me/play-history/tracks`; the rows are plays, so one track can appear more than once. */
@Serializable
data class PlayHistoryCollection(
    val collection: List<PlayHistoryItem> = emptyList(),
    val next_href: String? = null,
)

/** Body of `POST me/play-history`: the track's urn, and the playlist/user urn when played from one. */
@Serializable
data class PlayHistoryEntry(
    val track_urn: String,
    val context_urn: String? = null,
)
