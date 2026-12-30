package app.norppa.data.scrobble

import app.norppa.BuildConfig
import app.norppa.data.remote.await
import app.norppa.di.PlainClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

/**
 * ListenBrainz's own API: a user token in an `Authorization` header and a JSON listen. There is no
 * browser round-trip and no request signing — the token is minted on the website and pasted in.
 */
@Singleton
class ListenBrainzClient @Inject constructor(
    @PlainClient private val client: OkHttpClient,
    private val json: Json,
) {

    /** Returns the username the token belongs to, which is also how a wrong token is caught. */
    suspend fun validateToken(token: String): Result<String> {
        val request = Request.Builder()
            .url("$HOST/1/validate-token")
            .header("Authorization", "Token $token")
            .header("User-Agent", userAgent())
            .get()
            .build()
        return execute(request).then { body ->
            val valid = body["valid"]?.jsonPrimitive?.contentOrNull == "true"
            val name = body["user_name"]?.jsonPrimitive?.contentOrNull
            if (!valid || name.isNullOrBlank()) {
                throw ScrobbleException(
                    body["message"]?.jsonPrimitive?.contentOrNull ?: "That token was refused",
                    httpStatus = 401,
                )
            }
            name
        }
    }

    suspend fun nowPlaying(token: String, track: ScrobbleTrack): Result<Unit> =
        post(token, listen(track, playingNow = true, importing = false))

    /**
     * @param importing a listen that is being handed over late — a retry from the session queue. The
     *   API has a type for that ("import"), which files the play under the time it happened instead of
     *   treating it as one that just finished, and a type for a play submitted on time ("single").
     */
    suspend fun submit(token: String, track: ScrobbleTrack, importing: Boolean = false): Result<Unit> =
        post(token, listen(track, playingNow = false, importing = importing))

    private suspend fun post(token: String, body: String): Result<Unit> {
        val request = Request.Builder()
            .url("$HOST/1/submit-listens")
            .header("Authorization", "Token $token")
            .header("User-Agent", userAgent())
            .post(body.toRequestBody(JSON))
            .build()
        return execute(request).map { }
    }

    private fun listen(track: ScrobbleTrack, playingNow: Boolean, importing: Boolean): String = buildJsonObject {
        put(
            "listen_type",
            when {
                playingNow -> "playing_now"
                importing -> "import"
                else -> "single"
            },
        )
        putJsonArray("payload") {
            add(
                buildJsonObject {
                    // A playing_now listen carries no timestamp: it means "right now".
                    if (!playingNow) put("listened_at", track.startedAt)
                    put("track_metadata", metadata(track))
                },
            )
        }
    }.toString()

    private fun metadata(track: ScrobbleTrack): JsonObject = buildJsonObject {
        // One joined string: ListenBrainz renders artist_name verbatim unless its own mapper matched
        // the listen, which is what artist_mbids below are for.
        put("artist_name", track.artist)
        put("track_name", track.title)
        track.album?.let { put("release_name", it) }
        put(
            "additional_info",
            buildJsonObject {
                if (track.durationSeconds > 0) put("duration_ms", track.durationSeconds * 1000)
                track.isrc?.let { put("isrc", it) }
                track.mbid?.takeIf { it.isNotBlank() }?.let { put("recording_mbid", it) }
                // The release rides the recording id: sent only when the recording itself was
                // identified, so a wrong recording can never donate its release.
                track.releaseMbid?.takeIf { it.isNotBlank() && !track.mbid.isNullOrBlank() }?.let {
                    put("release_mbid", it)
                }
                if (track.tags.isNotEmpty()) {
                    putJsonArray("tags") { track.tags.forEach { add(JsonPrimitive(it)) } }
                }
                // The credit's acts, so the listen maps to the recording's own artist credit instead
                // of one unparsed string. Sent whenever the acts' ids are known — a recording verdict
                // is one way to learn them, per-act lookups are another — not only after a verdict.
                // (`artist_names` is deliberately not sent: the server validates no such field and
                // reads nothing of it, so it would be payload nobody reads.)
                if (track.artistMbids.isNotEmpty()) {
                    putJsonArray("artist_mbids") { track.artistMbids.forEach { add(JsonPrimitive(it)) } }
                }
                put("submission_client", "norppa")
                put("submission_client_version", BuildConfig.VERSION_NAME)
                put("media_player", "norppa")
            },
        )
    }

    private suspend fun execute(request: Request): Result<JsonObject> = withContext(Dispatchers.IO) {
        answered {
            client.newCall(request).await().use { response ->
                val text = response.body?.string().orEmpty()
                val body = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
                if (!response.isSuccessful) {
                    val message = body?.get("error")?.jsonPrimitive?.contentOrNull
                        ?: body?.get("message")?.jsonPrimitive?.contentOrNull
                        ?: "HTTP ${response.code}"
                    throw ScrobbleException(
                        message, httpStatus = response.code, retryAfterMs = response.retryAfterMs(),
                    )
                }
                body ?: throw ScrobbleException("Unexpected reply")
            }
        }
    }

    private fun userAgent(): String = "norppa/${BuildConfig.VERSION_NAME} ( https://github.com/iljasrb/norppa )"

    private companion object {
        const val HOST = "https://api.listenbrainz.org"
        val JSON = "application/json".toMediaType()
    }
}
