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
 * Paging is the endpoint's own opaque cursor, handed back as `after`. Replies come with the comment they
 * answer. There is no way to *create* one as such: the server takes a comment that opens with
 * `@permalink: ` and stands at the same moment for an answer to the one there.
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
     * Creates a comment the way the web player does: the `PostTrackComment` mutation on this endpoint.
     *
     * Captured from a real post (`comment.har`) and answered `200` there. api-v2's
     * `POST tracks/{id}/comments` — which this app used to call — answers
     * `400 Did not get or could not parse multiple missing params` to every shape tried (query params,
     * form body, JSON body, nested `comment[…]`, urn path, on three tracks): that endpoint is not how the
     * player writes a comment at all, so no amount of getting the parameters right would have worked.
     *
     * The input is `{trackUrn, timestamp, body, token}`; `token` is null for a comment on the track and
     * not null when it answers another comment. Null comes back only when the server refused, so a caller
     * can tell "not created" from "created, and this is it".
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
                        // Required by `CreateTrackCommentInput`: omitting it answers `200` carrying
                        // `Variable "$input" got invalid value … Expected type Int!, found null`, which
                        // reads like a refusal but is a malformed call. A comment on the track itself
                        // sits at 0; the player sends the playback position.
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
