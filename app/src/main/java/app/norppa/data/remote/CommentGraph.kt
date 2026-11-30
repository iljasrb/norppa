package app.norppa.data.remote

import app.norppa.data.model.Comment
import app.norppa.data.model.CommentRef
import app.norppa.data.model.User
import app.norppa.di.ApiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

/** One screenful of a track's comments, [cursor] being where the next one starts (null at the end). */
data class CommentPage(
    val comments: List<Comment>,
    val cursor: String?,
    /** The list could not be read at all, which is not the same as a track with no comments. */
    val failed: Boolean = false,
) {
    val hasMore: Boolean get() = cursor != null
}

/** The web player's own GraphQL endpoint; reads and reaction mutations both go here. */
internal const val GRAPHQL_ENDPOINT = "https://graph.soundcloud.com/graphql"

/**
 * Reads a track's comments from SoundCloud's GraphQL endpoint.
 *
 * api-v2 carries no reaction data — a comment there is body, id, timestamp and its author, nothing
 * else — while the web player's list comes from `trackComments` with a `reactions` block beside the
 * body. Comment likes are only visible on that side, so the list is read from there and the shapes
 * are mapped into [Comment]. This is a plain read: unlike the mutations that live on the same
 * endpoint, it is answered to a normal HTTP client with the app's own client id and token.
 *
 * Paging is the endpoint's own opaque cursor, handed back as `after`; `repliesFirst: 0` asks for no
 * reply bodies. SoundCloud keeps no way to *create* a reply, so those are never shown.
 */
@Singleton
class CommentGraph @Inject constructor(
    @ApiClient private val client: OkHttpClient,
    private val json: Json,
) {

    suspend fun page(trackId: Long, first: Int, after: String?): CommentPage =
        withContext(Dispatchers.IO) {
            val request = GraphRequest(
                operationName = "NorppaTrackComments",
                query = QUERY,
                variables = Variables(
                    urn = "soundcloud:tracks:$trackId",
                    first = first,
                    after = after,
                ),
            )
            val body = runCatching {
                client.newCall(
                    Request.Builder()
                        .url(GRAPHQL_ENDPOINT)
                        .post(json.encodeToString(request).toRequestBody(JSON))
                        .build(),
                ).execute().use { response -> if (response.isSuccessful) response.body?.string() else null }
            }.getOrNull() ?: return@withContext CommentPage(emptyList(), null, failed = true)

            val envelope = runCatching { json.decodeFromString<Envelope>(body) }.getOrNull()
                ?: return@withContext CommentPage(emptyList(), null, failed = true)
            val page = envelope.data?.trackComments
                ?: return@withContext CommentPage(emptyList(), null, failed = true)
            CommentPage(
                comments = page.comments.orEmpty().mapNotNull { it.toComment() },
                cursor = page.pageInfo?.endCursor?.takeIf { it.isNotBlank() },
            )
        }

    private fun Node.toComment(): Comment? {
        val id = urn?.substringAfterLast(':')?.toLongOrNull() ?: return null
        return Comment(
            id = id,
            body = body,
            created_at = createdAt,
            timestamp = trackTime,
            user = user?.let { author ->
                User(
                    id = author.urn?.substringAfterLast(':')?.toLongOrNull() ?: 0L,
                    username = author.username.orEmpty(),
                    avatar_url = author.avatarUrl,
                )
            },
            self = CommentRef(urn = urn),
            likes = reactions?.reactionCounts.orEmpty()
                .filter { it.reactionTypeValueUrn == LIKE_URN }
                .maxOfOrNull { it.count } ?: 0,
            liked = reactions?.userReaction == LIKE_URN,
        )
    }

    /**
     * `upsertInteraction`/`removeInteraction` on the same endpoint, as the web player sends them. A
     * mutation is refused to a plain client by the edge wall, so this only states the URL and body;
     * [app.norppa.data.repo.CommentRepository] runs it through [WebBridge].
     */
    fun reaction(trackId: Long, commentUrn: String, liked: Boolean): String = json.encodeToString(
        ReactionRequest(
            operationName = if (liked) "NorppaLikeComment" else "NorppaUnlikeComment",
            query = if (liked) LIKE else UNLIKE,
            variables = Reaction(
                commentUrn = commentUrn,
                trackUrn = "soundcloud:tracks:$trackId",
            ),
        ),
    )

    // ---- wire ----

    @Serializable
    private data class GraphRequest(
        val operationName: String,
        val query: String,
        val variables: Variables,
    )

    @Serializable
    private data class Variables(val urn: String, val first: Int, val after: String?)

    @Serializable
    private data class Envelope(val data: Data? = null)

    @Serializable
    private data class Data(val trackComments: Page? = null)

    @Serializable
    private data class Page(
        val comments: List<Node>? = null,
        val pageInfo: PageInfo? = null,
    )

    @Serializable
    private data class PageInfo(val endCursor: String? = null)

    @Serializable
    private data class Node(
        val urn: String? = null,
        val body: String? = null,
        val createdAt: String? = null,
        val trackTime: Long? = null,
        val reactions: Reactions? = null,
        val user: Author? = null,
    )

    @Serializable
    private data class Reactions(
        val userReaction: String? = null,
        val reactionCounts: List<ReactionCount>? = null,
    )

    @Serializable
    private data class ReactionCount(
        val reactionTypeValueUrn: String? = null,
        val count: Int = 0,
    )

    @Serializable
    private data class Author(
        val urn: String? = null,
        val username: String? = null,
        val avatarUrl: String? = null,
    )

    @Serializable
    private data class ReactionRequest(
        val operationName: String,
        val query: String,
        val variables: Reaction,
    )

    @Serializable
    private data class Reaction(val commentUrn: String, val trackUrn: String)

    private companion object {
        val JSON = "application/json".toMediaType()

        /** Both list and reaction name the same value; the server states it back this way. */
        const val LIKE_URN = "sc:interactiontypevalue:like"

        const val QUERY = """
            query NorppaTrackComments(${'$'}urn: ID!, ${'$'}first: Int!, ${'$'}after: String) {
              trackComments(trackUrn: ${'$'}urn, options: {first: ${'$'}first, sort: NEWEST, repliesFirst: 0, after: ${'$'}after}) {
                comments {
                  urn
                  body
                  createdAt
                  trackTime
                  reactions { userReaction reactionCounts { reactionTypeValueUrn count } }
                  user { urn username avatarUrl }
                }
                pageInfo { endCursor }
              }
            }
        """

        const val LIKE = """
            mutation NorppaLikeComment(${'$'}commentUrn: String!, ${'$'}trackUrn: String!) {
              upsertInteraction(input: {targetUrn: ${'$'}commentUrn, parentUrn: ${'$'}trackUrn, interactionTypeUrn: "sc:interactiontype:reaction", interactionTypeValueUrn: "sc:interactiontypevalue:like"}) { __typename }
            }
        """

        const val UNLIKE = """
            mutation NorppaUnlikeComment(${'$'}commentUrn: String!, ${'$'}trackUrn: String!) {
              removeInteraction(input: {targetUrn: ${'$'}commentUrn, parentUrn: ${'$'}trackUrn, interactionTypeUrn: "sc:interactiontype:reaction", interactionTypeValueUrn: "sc:interactiontypevalue:like"})
            }
        """
    }
}
