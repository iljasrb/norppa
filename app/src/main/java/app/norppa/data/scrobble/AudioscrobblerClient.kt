package app.norppa.data.scrobble

import app.norppa.BuildConfig
import app.norppa.data.remote.await
import app.norppa.di.PlainClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** A refusal from the service, with the API error number or HTTP status it came with. */
class ScrobbleException(
    message: String,
    val apiError: Int? = null,
    val httpStatus: Int? = null,
    val ignoredCode: Int? = null,
    /** How long the service asked to be left alone, when it said. */
    val retryAfterMs: Long = 0L,
) : IOException(message)

/** `runCatching`, except that a cancelled coroutine is not an answer from the service. */
internal inline fun <T> answered(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failed: Exception) {
    Result.failure(failed)
}

/** The next step on a good answer, whose own failure is a failure of the call. */
internal inline fun <T, R> Result<T>.then(block: (T) -> R): Result<R> =
    fold(onSuccess = { answered { block(it) } }, onFailure = { Result.failure(it) })

internal fun Response.retryAfterMs(): Long =
    header("Retry-After")?.trim()?.toLongOrNull()?.coerceIn(0L, 3_600L)?.times(1_000L) ?: 0L

/**
 * The Audioscrobbler 2.0 API as Last.fm and GNU FM (Libre.fm) implement it: form-encoded POSTs whose
 * `api_sig` is `md5(sorted-key-value-pairs + secret)`, and a session key that stands in for the user
 * after a browser round-trip.
 *
 * The signing secret is the user's own, entered in settings: this app registers no API account of its
 * own, so there is no key to ship or get rate-limited.
 */
@Singleton
class AudioscrobblerClient @Inject constructor(
    @PlainClient private val client: OkHttpClient,
    private val json: Json,
) {

    suspend fun requestToken(
        service: ScrobbleService,
        apiKey: String,
        secret: String,
    ): Result<String> = call(service.apiHost, apiKey, secret, "auth.getToken")
        .then { body ->
            body["token"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: throw ScrobbleException("No token in the reply")
        }

    suspend fun session(
        service: ScrobbleService,
        apiKey: String,
        secret: String,
        token: String,
    ): Result<ScrobbleSession> = call(
        service.apiHost,
        apiKey,
        secret,
        "auth.getSession",
        mapOf("token" to token),
    ).then { body ->
        val session = body["session"]?.jsonObject ?: throw ScrobbleException("No session in the reply")
        val key = session["key"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val name = session["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (key.isBlank()) throw ScrobbleException("No session key in the reply")
        ScrobbleSession(key = key, username = name.ifBlank { "you" })
    }

    suspend fun nowPlaying(
        service: ScrobbleService,
        apiKey: String,
        secret: String,
        sessionKey: String,
        track: ScrobbleTrack,
    ): Result<Unit> {
        val params = buildMap {
            put("sk", sessionKey)
            // The Audioscrobbler API has one artist field and no notion of a credit, so the first act
            // of the credit is what goes out: "A & B" is a string no artist page owns.
            put("artist", track.leadArtist)
            put("track", track.title)
            if (track.durationSeconds > 0) put("duration", track.durationSeconds.toString())
            track.album?.let { put("album", it) }
            // The recording id, when smart scrobbling found one: Last.fm files the play against that
            // recording rather than guessing from the text, and Libre.fm accepts the same field.
            track.mbid?.takeIf { it.isNotBlank() }?.let { put("mbid", it) }
        }
        return call(service.apiHost, apiKey, secret, "track.updateNowPlaying", params).then { body ->
            val entry = body["nowplaying"] as? JsonObject
            checkIgnored(entry)
        }
    }

    suspend fun scrobble(
        service: ScrobbleService,
        apiKey: String,
        secret: String,
        sessionKey: String,
        track: ScrobbleTrack,
    ): Result<Unit> {
        val params = buildMap {
            put("sk", sessionKey)
            // One artist field, no credit: the first act of the credit is what the API can file the
            // play under.
            put("artist[0]", track.leadArtist)
            put("track[0]", track.title)
            put("timestamp[0]", track.startedAt.toString())
            if (track.durationSeconds > 0) put("duration[0]", track.durationSeconds.toString())
            track.album?.let { put("album[0]", it) }
            track.mbid?.takeIf { it.isNotBlank() }?.let { put("mbid[0]", it) }
        }
        return call(service.apiHost, apiKey, secret, "track.scrobble", params).then { body ->
            val entry = (body["scrobbles"] as? JsonObject)?.let { scrobbles ->
                val item = scrobbles["scrobble"]
                (item as? JsonObject) ?: ((item as? JsonArray)?.firstOrNull() as? JsonObject)
            }
            checkIgnored(entry)
        }
    }

    private fun checkIgnored(entry: JsonObject?) {
        val ignored = entry?.get("ignoredMessage") as? JsonObject
        val code = (ignored?.get("code") as? JsonPrimitive)?.intOrNull ?: return
        if (code != 0) throw ScrobbleException("The service ignored the play (code $code)", ignoredCode = code)
    }

    private suspend fun call(
        host: String,
        apiKey: String,
        secret: String,
        method: String,
        params: Map<String, String> = emptyMap(),
    ): Result<JsonObject> = withContext(Dispatchers.IO) {
        answered {
            val fields = linkedMapOf(
                "method" to method,
                "api_key" to apiKey,
                "format" to "json",
            ).apply { putAll(params) }
            val form = FormBody.Builder().apply {
                fields.forEach { (name, value) -> add(name, value) }
                // The authspec excludes `format` and `callback` from the signature; signing them
                // makes every call fail with error 13 "Invalid method signature".
                add("api_sig", sign(fields.filterKeys { it != "format" && it != "callback" }, secret))
            }.build()
            val request = Request.Builder()
                .url(host)
                .header("User-Agent", "norppa/${BuildConfig.VERSION_NAME}")
                .post(form)
                .build()
            client.newCall(request).await().use { response ->
                val text = response.body?.string().orEmpty()
                val body = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
                // Both services report a bad key, signature or session as a JSON error with HTTP 200,
                // so the body is checked before the status code.
                val apiError = body?.get("error")?.jsonPrimitive?.intOrNull
                if (apiError != null) {
                    throw ScrobbleException(
                        body["message"]?.jsonPrimitive?.contentOrNull ?: "error $apiError",
                        apiError,
                    )
                }
                if (!response.isSuccessful) {
                    throw ScrobbleException("HTTP ${response.code}", httpStatus = response.code, retryAfterMs = response.retryAfterMs())
                }
                body ?: throw ScrobbleException("Unexpected reply")
            }
        }
    }

    /**
     * `md5` of the parameters in key order with the shared secret appended, per the API docs. The
     * caller passes the fields already stripped of `format`/`callback`, which the spec leaves out.
     */
    private fun sign(fields: Map<String, String>, secret: String): String {
        val raw = fields.toSortedMap()
            .entries
            .joinToString(separator = "") { (name, value) -> name + value } + secret
        return MessageDigest.getInstance("MD5")
            .digest(raw.toByteArray(Charsets.UTF_8))
            // The root locale, because `%x` renders in the locale's own digits: in a locale with
            // Arabic-Indic or Devanagari numerals the hex would not be hex, and every signature —
            // and so every scrobble — would be refused.
            .joinToString(separator = "") { String.format(Locale.ROOT, "%02x", it.toInt() and 0xff) }
    }
}
