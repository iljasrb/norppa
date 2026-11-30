package app.norppa.data.remote

import app.norppa.data.model.Collection
import app.norppa.data.model.Comment
import app.norppa.data.model.DownloadRedirect
import app.norppa.data.model.LikeItem
import app.norppa.data.model.Playlist
import app.norppa.data.model.SelectionCollection
import app.norppa.data.model.RawCollection
import app.norppa.data.model.StreamUrlResponse
import app.norppa.data.model.Track
import app.norppa.data.model.User
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PUT
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Url

/**
 * The private api-v2 the soundcloud.com web player uses. Not official, not documented, breaks
 * occasionally. Every request needs a `client_id`; signed-in calls also need `Authorization: OAuth …`
 * (see [AuthInterceptor]).
 */
interface SoundCloudApi {

    @GET("me")
    suspend fun me(): User

    @GET("stream")
    suspend fun homeFeed(
        @Query("limit") limit: Int = 30,
        @Query("linked_partitioning") linkedPartitioning: Int = 1,
    ): RawCollection

    @GET("search/tracks")
    suspend fun searchTracks(
        @Query("q") query: String,
        @Query("limit") limit: Int = 30,
        @Query("offset") offset: Int = 0,
        @Query("linked_partitioning") linkedPartitioning: Int = 1,
    ): Collection<Track>

    @GET("search/users")
    suspend fun searchUsers(
        @Query("q") query: String,
        @Query("limit") limit: Int = 20,
        @Query("offset") offset: Int = 0,
    ): Collection<User>

    @GET("search/playlists")
    suspend fun searchPlaylists(
        @Query("q") query: String,
        @Query("limit") limit: Int = 20,
        @Query("offset") offset: Int = 0,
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

    @GET("tracks/{id}/comments")
    suspend fun trackComments(
        @Path("id") id: Long,
        @Query("limit") limit: Int = 50,
        @Query("offset") offset: Int = 0,
        @Query("threaded") threaded: Int = 0,
        @Query("filter_replies") filterReplies: Int = 0,
    ): Collection<Comment>

    /**
     * New comments carry their fields as *query* parameters, not as a JSON body: that is the shape
     * the web player's `commentCreate` route declares, and a JSON body is refused with 400. Only
     * used as the fallback when the bridge cannot run — see [app.norppa.data.repo.CommentRepository].
     */
    @POST("tracks/{id}/comments")
    suspend fun postComment(
        @Path("id") id: Long,
        @Query("body") body: String,
        @Query("timestamp") timestamp: Long? = null,
    ): Comment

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

    @GET("users/{id}/playlists")
    suspend fun userPlaylists(
        @Path("id") id: Long,
        @Query("limit") limit: Int = 20,
        @Query("offset") offset: Int = 0,
    ): Collection<Playlist>

    @GET("users/{id}/likes")
    suspend fun userLikes(
        @Path("id") id: Long,
        @Query("limit") limit: Int = 100,
        @Query("offset") offset: Int = 0,
        @Query("linked_partitioning") linkedPartitioning: Int = 1,
    ): Collection<LikeItem>

    @GET("users/{id}/followings")
    suspend fun followings(
        @Path("id") id: Long,
        @Query("limit") limit: Int = 50,
        @Query("linked_partitioning") linkedPartitioning: Int = 1,
    ): Collection<User>

    @GET("playlists/{id}")
    suspend fun playlist(@Path("id") id: Long): Playlist

    /**
     * Exchange a transcoding URL for a signed, directly playable URL. Returns the raw [Response]
     * because a 429 here carries the stream quota headers (`X-Ratelimit-*`, `Retry-After`) that say
     * how long to stay away — SoundCloud caps this endpoint at 1,500 requests per 24 h.
     */
    @GET
    suspend fun streamUrl(
        @Url transcodingUrl: String,
        @Query("track_authorization") trackAuthorization: String? = null,
    ): retrofit2.Response<StreamUrlResponse>

    // ---- cursor pagination (every `next_href` is a full URL) ----
    @GET
    suspend fun nextLikes(@Url url: String): Collection<LikeItem>

    // ---- writes (DataDome blocks some of these from plain HTTP; see WebBridge) ----
    @PUT("users/{userId}/track_likes/{trackId}")
    suspend fun likeTrack(@Path("userId") userId: Long, @Path("trackId") trackId: Long): Response<Unit>

    @DELETE("users/{userId}/track_likes/{trackId}")
    suspend fun unlikeTrack(@Path("userId") userId: Long, @Path("trackId") trackId: Long): Response<Unit>

    /**
     * Follow and unfollow, on the paths the web player uses: `POST` creates, `DELETE` removes.
     * The public API's `PUT /me/followings/{urn}` on api.soundcloud.com answers 403 to anything
     * that is not a browser, which is what made every follow attempt fail silently.
     */
    @POST("me/followings/{id}")
    suspend fun follow(@Path("id") userId: Long): Response<Unit>

    @DELETE("me/followings/{id}")
    suspend fun unfollow(@Path("id") userId: Long): Response<Unit>

    @POST("playlists")
    suspend fun createPlaylist(@Body body: okhttp3.RequestBody): okhttp3.ResponseBody
}
