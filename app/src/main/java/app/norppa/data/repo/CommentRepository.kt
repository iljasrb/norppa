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
 * SoundCloud's edge protection fingerprints plain HTTP clients and answers a create with a captcha
 * page instead of the API, while a `fetch` from the logged-in WebView is let through. Deleting is
 * not walled off — `DELETE comments/{id}` answers 204 to a plain client — so that one falls back to
 * Retrofit when the WebView is not up yet.
 *
 * The wire shape is api-v2's own: `POST tracks/{id}/comments` with `body` and `timestamp` as
 * **query parameters** (a JSON body is a 400) and `DELETE comments/{id}` for removal. The web
 * player writes the same comments through a GraphQL `createTrackComment` mutation.
 *
 * There is no reply tree and there are no comment likes in api-v2: a comment comes back flat with no
 * parent field, `createTrackComment` accepts no parent either (checked field by field against the
 * live schema), and every like path under api-v2 answers 404 or has no like fields at all. What the
 * web player calls a reply is a normal comment that opens with `@name: ` — [replyPrefix] is that
 * whole feature. Comment likes do exist, but only in `graph.soundcloud.com`'s `upsertInteraction`
 * mutation, which this app does not speak; its reads would have to move there first.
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

    /**
     * Posts [body] at [atMs] (null or non-positive means "no timestamp") and returns it as stored.
     * Null means the comment did not land, which for a create means the edge refused it.
     */
    suspend fun post(trackId: Long, body: String, atMs: Long?): Comment? =
        withContext(Dispatchers.IO) {
            val text = body.trim().take(MAX_BODY)
            if (text.isEmpty()) return@withContext null
            val timestamp = atMs?.takeIf { it > 0L }
            runCatching { webBridge.request("POST", createUrl(trackId, text, timestamp)) }
                .getOrNull()
                ?.takeIf { it.ok }
                ?.let { decode(it.body) }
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

    private suspend fun deleteDirect(commentId: Long): Boolean = runCatching {
        val response = api.deleteComment(commentId)
        response.isSuccessful || response.code() == 404
    }.getOrDefault(false)

    private fun accepted(code: Int): Boolean = code in 200..299 || code == 404

    private fun decode(body: String): Comment? =
        runCatching { json.decodeFromString<Comment>(body) }.getOrNull()

    companion object {
        /** The web player's own limit: its form refuses anything past this. */
        const val MAX_BODY = 1_000
        private const val PAGE_SIZE = 50
    }
}
