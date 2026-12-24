package app.norppa.data.repo

import app.norppa.data.model.Comment
import app.norppa.data.model.User
import app.norppa.data.remote.CommentGraph
import app.norppa.data.remote.CommentPage
import app.norppa.data.remote.GRAPHQL_ENDPOINT
import app.norppa.data.remote.SessionStore
import app.norppa.data.remote.SoundCloudApi
import app.norppa.data.remote.WebBridge
import app.norppa.data.remote.attempt
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/**
 * Reading and writing the comments on a track, through [CommentGraph]: api-v2 carries no likes for them.
 * Writes go through [WebBridge], because the edge refuses them from a plain client. A reply is a normal
 * comment that opens with [replyPrefix] at the moment of the one it answers; the server files it there.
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
    val myUserId: Long? get() = session.userId

    /** Opens a reply to a comment of [user]: the name in their address, which is not always the one shown. */
    fun replyPrefix(user: User?): String = "@${user?.permalink ?: user?.username.orEmpty()}: "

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
            // The player's own mutation: api-v2's `POST tracks/{id}/comments` answers 400 to every shape tried.
            val payload = graph.postPayload(trackId, text, timestamp) ?: return@withContext null
            val answer = attempt { webBridge.request("POST", GRAPHQL_ENDPOINT, payload) }
            when {
                answer == null -> null
                answer.ok -> graph.commentFrom(answer.body)
                // See [sendWrite][app.norppa.data.remote.sendWrite].
                answer.unsent -> graph.send(payload)?.let(graph::commentFrom)
                else -> null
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
