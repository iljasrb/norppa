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
 * Reads a track's comments from SoundCloud's GraphQL endpoint, because api-v2 carries no reactions. Paging is an
 * opaque cursor, handed back as `after`. Replies come with the comment they answer.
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
                        .tag(PublicCommentQuery::class.java, PublicCommentQuery)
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
                    permalink = author.permalink,
                    avatar_url = author.avatarUrl,
                )
            },
            self = CommentRef(urn = urn),
            likes = reactions?.reactionCounts.orEmpty()
                .filter { it.reactionTypeValueUrn == LIKE_URN }
                .maxOfOrNull { it.count } ?: 0,
            liked = reactions?.userReaction == LIKE_URN,
            replies = replies?.comments.orEmpty().mapNotNull { it.toComment() },
            replyCount = replies?.total ?: 0,
        )
    }

    /**
     * Creates a comment as the web player does. `token` is null for a comment on the track itself. Null comes back
     * only when the server refused.
     */
    suspend fun post(trackId: Long, body: String, timestampMs: Long?): Comment? =
        postPayload(trackId, body, timestampMs)?.let { payload ->
            withContext(Dispatchers.IO) { send(payload) }?.let { commentFrom(it) }
        }

    /** The mutation exactly as the player sends it, so a refused call can be repeated unchanged. */
    fun postPayload(trackId: Long, body: String, timestampMs: Long?): String? = runCatching {
        json.encodeToString(
            PostRequest(
                operationName = "PostTrackComment",
                query = POST,
                variables = PostVariables(
                    input = CreateTrackCommentInput(
                        trackUrn = "soundcloud:tracks:$trackId",
                        // Required: without it the answer is a 200 that carries an error.
                        // 0 for a comment on the track itself.
                        timestamp = timestampMs ?: 0L,
                        body = body,
                    ),
                ),
            ),
        )
    }.getOrNull()

    /** The created comment out of a mutation answer, or null when the server refused it. */
    fun commentFrom(payload: String): Comment? = runCatching {
        json.decodeFromString<PostEnvelope>(payload)
    }.getOrNull()?.data?.createTrackComment?.comment?.toComment()

    /** One plain call to the endpoint; null when it never answered. */
    suspend fun send(payload: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            client.newCall(
                Request.Builder()
                    .url(GRAPHQL_ENDPOINT)
                    .post(payload.toRequestBody(JSON))
                    .build(),
            ).execute().use { response -> if (response.isSuccessful) response.body?.string() else null }
        }.getOrNull()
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
    private data class Data(
        val trackComments: Page? = null,
        val createTrackComment: Created? = null,
    )

    @Serializable
    private data class Created(val comment: Node? = null)

    @Serializable
    private data class PostRequest(
        val operationName: String,
        val query: String,
        val variables: PostVariables,
        val extensions: Extensions = Extensions(),
    )

    @Serializable
    private data class Extensions(val clientLibrary: ClientLibrary = ClientLibrary())

    @Serializable
    private data class ClientLibrary(val name: String = "@apollo/client", val version: String = "4.3.6")

    @Serializable
    private data class PostVariables(val input: CreateTrackCommentInput)

    @Serializable
    private data class CreateTrackCommentInput(
        val trackUrn: String,
        val timestamp: Long,
        val body: String,
        val token: String? = null,
    )

    @Serializable
    private data class PostEnvelope(
        val data: Data? = null,
        val errors: kotlinx.serialization.json.JsonArray? = null,
    )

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
        val replies: Replies? = null,
    )

    @Serializable
    private data class Replies(val total: Int = 0, val comments: List<Node>? = null)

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
        val permalink: String? = null,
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
              trackComments(trackUrn: ${'$'}urn, options: {first: ${'$'}first, sort: NEWEST, repliesFirst: 16, repliesSort: ASCENDING, after: ${'$'}after}) {
                comments {
                  urn
                  body
                  createdAt
                  trackTime
                  reactions { userReaction reactionCounts { reactionTypeValueUrn count } }
                  user { urn username permalink avatarUrl }
                  replies {
                    total
                    comments {
                      urn
                      body
                      createdAt
                      trackTime
                      reactions { userReaction reactionCounts { reactionTypeValueUrn count } }
                      user { urn username permalink avatarUrl }
                    }
                  }
                }
                pageInfo { endCursor }
              }
            }
        """

        /** Verbatim from the player's own post (minus the reply token, which is null here). */
        const val POST = """
            mutation PostTrackComment(${'$'}input: CreateTrackCommentInput!) {
              __typename
              createTrackComment(input: ${'$'}input) {
                __typename
                comment {
                  __typename
                  urn
                  body
                  createdAt
                  trackTime
                  user { __typename urn username permalink avatarUrl }
                }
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
