package app.norppa.data.remote

import app.norppa.di.ApiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Likes and reposts as the web player performs them: `ToggleTrackLike` and `ToggleTrackRepost` on
 * [GRAPHQL_ENDPOINT], keyed by the track's urn.
 */
@Singleton
class ReactionGraph @Inject constructor(
    @ApiClient private val client: OkHttpClient,
    private val json: Json,
) {

    /**
     * Like or unlike [trackId]. The answer is a status code: 200 only when the mutation's own field came back,
     * [REFUSED] for a 200 that carries an error instead, 0 when there was no answer.
     */
    suspend fun setLiked(trackId: Long, liked: Boolean): Int = send(
        operation = "ToggleTrackLike",
        query = LIKE_QUERY,
        variables = LikeVariables(trackUrn = urn(trackId), like = liked),
        variablesSerializer = LikeVariables.serializer(),
        expects = if (liked) {
            Expectation("likeTrack", "Like", absentCountsAsDone = false)
        } else {
            Expectation("unlikeTrack", "Like", absentCountsAsDone = true)
        },
    )

    /** Repost [trackId] onto the signed-in account, or take it back. */
    suspend fun setReposted(trackId: Long, reposted: Boolean): Int = send(
        operation = "ToggleTrackRepost",
        query = REPOST_QUERY,
        variables = RepostVariables(trackUrn = urn(trackId), repost = reposted),
        variablesSerializer = RepostVariables.serializer(),
        expects = if (reposted) {
            Expectation("repostTrack", "Repost", absentCountsAsDone = false)
        } else {
            Expectation("unrepostTrack", "RemoveRepostSuccess", absentCountsAsDone = true)
        },
    )

    /** Sends one mutation. A body that fails to serialize reads as a refusal, not as an exception. */
    private suspend fun <T> send(
        operation: String,
        query: String,
        variables: T,
        variablesSerializer: KSerializer<T>,
        expects: Expectation,
    ): Int = withContext(Dispatchers.IO) {
        try {
            val request = GraphRequest(operation, query, variables)
            val payload = json.encodeToString(GraphRequest.serializer(variablesSerializer), request)
            val answered = client.newCall(
                Request.Builder()
                    .url(GRAPHQL_ENDPOINT)
                    .post(payload.toRequestBody(JSON))
                    .header("Origin", "https://soundcloud.com")
                    .header("Referer", "https://soundcloud.com/")
                    .header("Accept", "*/*")
                    .build(),
            ).execute().use { answer ->
                if (!answer.isSuccessful) return@withContext answer.code
                answer.body?.string().orEmpty()
            }
            val envelope = runCatching { json.decodeFromString<Envelope>(answered) }.getOrNull()
                ?: return@withContext REFUSED
            // An error still arrives as 200, so the mutation's own field is the only proof. `ResourceNotFound` is
            // what an unlike wanted and a like did not.
            if (!envelope.errors.isNullOrEmpty()) return@withContext REFUSED
            val node = envelope.data?.get(expects.field) as? JsonObject ?: return@withContext REFUSED
            val typename = node["__typename"]?.jsonPrimitive?.contentOrNull ?: return@withContext REFUSED
            val done = typename == expects.typename || (expects.absentCountsAsDone && typename in ABSENT_TYPES)
            if (done) 200 else REFUSED
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            0
        }
    }

    private fun urn(trackId: Long) = "soundcloud:tracks:$trackId"

    /** What a landed mutation answers with: the field it sets, and the type that field carries. */
    private data class Expectation(
        val field: String,
        val typename: String,
        /** `unlike`/`unrepost` on something that was not there is the state the caller wanted. */
        val absentCountsAsDone: Boolean,
    )

    // ---- wire ----

    @Serializable
    private data class GraphRequest<T>(
        val operationName: String,
        val query: String,
        val variables: T,
        val extensions: Extensions = Extensions(),
    )

    /** The player states its client library; an Apollo-shaped request is what the endpoint expects. */
    @Serializable
    private data class Extensions(val clientLibrary: ClientLibrary = ClientLibrary())

    @Serializable
    private data class ClientLibrary(val name: String = "@apollo/client", val version: String = "4.3.6")

    @Serializable
    private data class LikeVariables(val trackUrn: String, val like: Boolean)

    @Serializable
    private data class RepostVariables(val trackUrn: String, val repost: Boolean)

    @Serializable
    private data class Envelope(
        val data: JsonObject? = null,
        val errors: kotlinx.serialization.json.JsonArray? = null,
    )

    private companion object {
        val JSON = "application/json".toMediaType()

        /** Not a code the endpoint sends: it answers a refusal with 200. */
        const val REFUSED = 422

        /** The endpoint's "there is no such row", which an unlike/unrepost may legitimately meet. */
        val ABSENT_TYPES = setOf("ResourceNotFound")

        /** Verbatim from the player's `ToggleTrackLike`. */
        const val LIKE_QUERY =
            "mutation ToggleTrackLike(\$trackUrn: ID!, \$like: Boolean!) {\n" +
                "  __typename\n" +
                "  likeTrack(payload: {trackUrn: \$trackUrn}) @include(if: \$like) {\n" +
                "    __typename\n" +
                "  }\n" +
                "  unlikeTrack(payload: {trackUrn: \$trackUrn}) @skip(if: \$like) {\n" +
                "    __typename\n" +
                "  }\n" +
                "}"

        /** Verbatim from the player's `ToggleTrackRepost`, alias included. */
        const val REPOST_QUERY =
            "mutation ToggleTrackRepost(\$trackUrn: ID!, \$repost: Boolean!) {\n" +
                "  __typename\n" +
                "  repostTrack(trackRepost: {urn: \$trackUrn}) @include(if: \$repost) {\n" +
                "    __typename\n" +
                "  }\n" +
                "  unrepostTrack: removeTrackRepost(payload: {urn: \$trackUrn}) @skip(if: \$repost) {\n" +
                "    __typename\n" +
                "  }\n" +
                "}"
    }
}
