package app.norppa.data.repo

import app.norppa.data.model.Comment
import app.norppa.data.remote.SessionStore
import app.norppa.data.remote.SoundCloudApi
import app.norppa.data.remote.WebBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Singleton

/** One page of a track's comments. [hasMore] mirrors the presence of a `next_href`. */
data class CommentsPage(val comments: List<Comment>, val hasMore: Boolean)

/**
 * Reading and writing the comments on a track.
 *
 * Writes go through [WebBridge] for the same reason likes and follows do (see [LibraryRepository]):
 * SoundCloud's edge protection fingerprints plain HTTP clients and answers their writes with a
 * captcha page instead of the API. A `fetch` from the logged-in WebView is allowed.
 *
 * The wire shape is the web player's `commentCreate`/`commentDelete` pair from its own route table:
 * `POST tracks/{id}/comments` with `body` and `timestamp` as **query parameters** (a JSON body is a
 * 400) and `DELETE comments/{id}` for removal. The current web client posts the same comment through
 * a GraphQL `PostTrackComment` mutation; api-v2 is the API this app already speaks, and both were
 * checked against a live session.
 *
 * There is no reply tree and there are no comment likes to model: comments come back flat with no
 * parent field, the create route accepts no parent, and every like path (`comments/{id}/likes`,
 * `me/comment_likes/{id}`) answers 404. A public "reply" is what the web player itself posts — a
 * normal comment that opens with `@name: ` — so [replyPrefix] is the whole feature.
 */
@Singleton
class CommentRepository @Inject constructor(
    private val api: SoundCloudApi,
    private val webBridge: WebBridge,
    private val session: SessionStore,
    private val json: Json,
) {

    /** Who is signed in, so the UI can offer delete on your own comments only. */
    val myUserId: Long? get() = session.userId.value

    /** What the web player prefixes a public reply with; SoundCloud keeps no parent id. */
    fun replyPrefix(username: String?): String = "@${username.orEmpty()}: "

    suspend fun page(trackId: Long, limit: Int = PAGE_SIZE, offset: Int = 0): CommentsPage =
        withContext(Dispatchers.IO) {
            runCatching {
                val page = api.trackComments(trackId, limit = limit, offset = offset)
                CommentsPage(comments = page.collection, hasMore = page.next_href != null)
            }.getOrDefault(CommentsPage(emptyList(), hasMore = false))
        }

    /** Posts [body] at [atMs] (null or non-positive means "no timestamp") and returns it as stored. */
    suspend fun post(trackId: Long, body: String, atMs: Long?): Comment? =
        withContext(Dispatchers.IO) {
            val text = body.trim().take(MAX_BODY)
            if (text.isEmpty()) return@withContext null
            val timestamp = atMs?.takeIf { it > 0L }
            val viaBridge = runCatching { webBridge.request("POST", createUrl(trackId, text, timestamp)) }
                .getOrNull()
            when {
                viaBridge == null -> postDirect(trackId, text, timestamp)
                viaBridge.ok -> decode(viaBridge.body)
                // No usable WebView is not a refusal: a plain client is usually walled off, but the
                // one request is cheap and settles it (same reasoning as LibraryRepository).
                viaBridge.transport -> postDirect(trackId, text, timestamp)
                else -> null
            }
        }

    /**
     * Removes one of your own comments. A 404 is the state we wanted — the comment is gone either
     * way — so it counts as success, the way unliking an unliked track does.
     */
    suspend fun delete(commentId: Long): Boolean = withContext(Dispatchers.IO) {
        val path = "https://api-v2.soundcloud.com/comments/$commentId"
        val viaBridge = runCatching { webBridge.request("DELETE", path) }.getOrNull()
        when {
            viaBridge == null -> deleteDirect(commentId)
            accepted(viaBridge.code) -> true
            viaBridge.transport -> deleteDirect(commentId)
            else -> false
        }
    }

    private fun createUrl(trackId: Long, body: String, timestamp: Long?): String = buildString {
        append("https://api-v2.soundcloud.com/tracks/$trackId/comments")
        append("?body=").append(URLEncoder.encode(body, StandardCharsets.UTF_8.name()))
        timestamp?.let { append("&timestamp=").append(it) }
    }

    private suspend fun postDirect(trackId: Long, body: String, timestamp: Long?): Comment? =
        runCatching { api.postComment(trackId, body, timestamp) }.getOrNull()

    private suspend fun deleteDirect(commentId: Long): Boolean = runCatching {
        val response = api.deleteComment(commentId)
        response.isSuccessful || response.code() == 404
    }.getOrDefault(false)

    private fun accepted(code: Int): Boolean = code in 200..299 || code == 404

    private fun decode(body: String): Comment? =
        runCatching { json.decodeFromString<Comment>(body) }.getOrNull()

    private companion object {
        /** The web player's own limit: its form refuses anything past this. */
        const val MAX_BODY = 1_000
        const val PAGE_SIZE = 50
    }
}
