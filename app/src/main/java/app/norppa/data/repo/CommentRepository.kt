package app.norppa.data.repo

import app.norppa.data.model.Comment
import app.norppa.data.remote.CommentGraph
import app.norppa.data.remote.CommentPage
import app.norppa.data.remote.GRAPHQL_ENDPOINT
import app.norppa.data.remote.SessionStore
import app.norppa.data.remote.SoundCloudApi
import app.norppa.data.remote.WebBridge
import app.norppa.data.remote.attempt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Reading and writing the comments on a track.
 *
 * The list is read from `graph.soundcloud.com` ([CommentGraph]): api-v2 describes a comment as body,
 * id, timestamp and author, and carries no like data at all, while the list the web player shows
 * states each comment's reactions beside its body. Likes are written back to the same schema.
 *
 * Creates and deletes stay on api-v2, whose shape this app already speaks: `POST
 * tracks/{id}/comments` with `body` and `timestamp` as **query parameters** (a JSON body is a 400)
 * and `DELETE comments/{id}`.
 *
 * Both writes go through [WebBridge] for the same reason likes and follows do (see
 * [LibraryRepository]) — SoundCloud's edge protection fingerprints plain HTTP clients and answers
 * them with a captcha page instead of the API — with one exception: a delete is answered with 204 to
 * a plain client, so it falls back to Retrofit when the WebView is not up yet.
 *
 * Replies cannot be created by anyone: `CreateTrackCommentInput` accepts only trackUrn, timestamp,
 * body and token, checked field by field against the live schema. What the web player calls a reply
 * is a normal comment that opens with `@name: ` — [replyPrefix] is that whole feature.
 */
@Singleton
class CommentRepository @Inject constructor(
    private val api: SoundCloudApi,
    private val graph: CommentGraph,
    private val webBridge: WebBridge,
    private val session: SessionStore,
    private val json: Json,
) {

    /** Who is signed in, so the UI can offer delete on your own comments only. */
    val myUserId: Long? get() = session.userId.value

    /** What the web player prefixes a public reply with; SoundCloud keeps no parent id. */
    fun replyPrefix(username: String?): String = "@${username.orEmpty()}: "

    suspend fun page(trackId: Long, limit: Int = PAGE_SIZE, after: String? = null): CommentPage =
        graph.page(trackId, limit, after)

    /**
     * Posts [body] at [atMs] (null or non-positive means "no timestamp") and returns it as stored.
     * Null means the comment did not land, which for a create means the edge refused it.
     */
    suspend fun post(trackId: Long, body: String, atMs: Long?): Comment? =
        withContext(Dispatchers.IO) {
            val text = body.trim().take(MAX_BODY)
            if (text.isEmpty()) return@withContext null
            val timestamp = atMs?.takeIf { it > 0L }
            // The player's route, captured from a real post: the `PostTrackComment` mutation on
            // `graph.soundcloud.com`. It is a create like any other, so it takes the same two rungs —
            // the plain client first, then the bridge, which is where the edge's check is shown and
            // answered. api-v2's `POST tracks/{id}/comments` answers
            // `400 Did not get or could not parse multiple missing params` to every shape tried, so it is
            // not used at all: that endpoint is simply not how a comment is written.
            val payload = graph.postPayload(trackId, text, timestamp)
            payload?.let { graph.send(it) }?.let { graph.commentFrom(it) }?.let { return@withContext it }
            payload?.let { body ->
                attempt { webBridge.request("POST", GRAPHQL_ENDPOINT, body) }
                    ?.takeIf { it.ok }
                    ?.let { graph.commentFrom(it.body) }
            }
        }

    /**
     * Removes one of your own comments. A 404 is the state we wanted — the comment is gone either
     * way — so it counts as success, the way unliking an unliked track does.
     */
    suspend fun delete(commentId: Long): Boolean = withContext(Dispatchers.IO) {
        val path = "https://api-v2.soundcloud.com/comments/$commentId"
        val viaBridge = attempt { webBridge.request("DELETE", path) }
        when {
            viaBridge == null -> deleteDirect(commentId)
            accepted(viaBridge.code) -> true
            viaBridge.transport -> deleteDirect(commentId)
            else -> false
        }
    }

    /**
     * Likes or unlikes one comment. Same bargain as liking a track: the UI has already flipped it,
     * so the answer only says whether the server agreed.
     */
    suspend fun setLiked(trackId: Long, comment: Comment, liked: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            val payload = graph.reaction(trackId, comment.urn, liked)
            attempt { webBridge.request("POST", GRAPHQL_ENDPOINT, payload) }
                ?.takeIf { it.ok }
                ?.let { graphAccepted(it.body) }
                ?: false
        }

    /** A GraphQL answer carries `data` on success and `errors` (with no data) when it refuses. */
    private fun graphAccepted(body: String): Boolean = runCatching {
        json.parseToJsonElement(body).jsonObject["data"] != null
    }.getOrDefault(false)

    private fun createUrl(trackId: Long, body: String, timestamp: Long?): String = buildString {
        append("https://api-v2.soundcloud.com/tracks/$trackId/comments")
        append("?body=").append(URLEncoder.encode(body, StandardCharsets.UTF_8.name()))
        timestamp?.let { append("&timestamp=").append(it) }
    }

    private suspend fun deleteDirect(commentId: Long): Boolean = attempt {
        val response = api.deleteComment(commentId)
        response.isSuccessful || response.code() == 404
    } ?: false

    private fun accepted(code: Int): Boolean = code in 200..299 || code == 404

    private fun decode(body: String): Comment? =
        runCatching { json.decodeFromString<Comment>(body) }.getOrNull()

    companion object {
        /** The web player's own limit: its form refuses anything past this. */
        const val MAX_BODY = 1_000
        private const val PAGE_SIZE = 50

    }
}
