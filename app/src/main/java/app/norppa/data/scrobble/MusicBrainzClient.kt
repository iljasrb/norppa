package app.norppa.data.scrobble

import app.norppa.BuildConfig
import app.norppa.di.PlainClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.inject.Inject
import javax.inject.Singleton

/** A recording MusicBrainz is prepared to name. */
data class MbTrack(val artist: String, val title: String, val score: Int)

/**
 * MusicBrainz, for the uploads the local rules cannot place.
 *
 * It is a public service with a one-request-per-second budget and no key: requests are spaced, a 503
 * is retried twice and then given up on, and every answer is cached by the caller so a track is
 * looked up once in its life rather than once per play.
 */
@Singleton
class MusicBrainzClient @Inject constructor(
    @PlainClient private val client: OkHttpClient,
    private val json: Json,
) {

    private val gate = Mutex()
    private var lastCall = 0L

    /** Look a recording up by ISRC: no fuzzy matching, so the answer is exact when it exists. */
    suspend fun byIsrc(isrc: String): MbTrack? {
        val url = HOST.toHttpUrl().newBuilder()
            .addPathSegments("ws/2/isrc/${isrc.trim()}")
            .addQueryParameter("fmt", "json")
            .addQueryParameter("inc", "artist-credits")
            .build()
        return fetch(url.toString())?.recordings?.firstOrNull()?.toMbTrack()
    }

    /** Fuzzy search by credited artist and cleaned title; the caller decides what score is enough. */
    suspend fun search(artist: String, title: String): MbTrack? {
        val query = "recording:\"${title.escapeQuery()}\" AND artist:\"${artist.escapeQuery()}\""
        val url = HOST.toHttpUrl().newBuilder()
            .addPathSegments("ws/2/recording")
            .addQueryParameter("query", query)
            .addQueryParameter("fmt", "json")
            .addQueryParameter("limit", "3")
            .build()
        return fetch(url.toString())?.recordings?.firstOrNull()?.toMbTrack()
    }

    private suspend fun fetch(url: String): MbResponse? = gate.withLock {
        // One request per second, and the gap measured from the end of the last one.
        val wait = RATE_LIMIT_MS - (System.currentTimeMillis() - lastCall)
        if (wait > 0) delay(wait)
        var attempt = 0
        var answer: MbResponse? = null
        while (attempt <= RETRIES && answer == null) {
            answer = withContext(Dispatchers.IO) { request(url) }
            lastCall = System.currentTimeMillis()
            if (answer == null && attempt < RETRIES) {
                attempt++
                delay(1_500L * attempt)
            } else {
                break
            }
        }
        answer
    }

    private fun request(url: String): MbResponse? = runCatching {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use null
            val text = response.body?.string().orEmpty()
            json.decodeFromString(MbResponse.serializer(), text)
        }
    }.getOrNull()

    /** Quotes and backslashes would break the Lucene query MusicBrainz parses. */
    private fun String.escapeQuery(): String = replace("\\", "\\\\").replace("\"", "\\\"")

    private fun MbRecording.toMbTrack(): MbTrack? {
        val artist = artistCredit.joinToString(separator = "") { it.name + it.joinphrase }.trim()
        if (artist.isEmpty() || title.isBlank()) return null
        return MbTrack(artist = artist, title = title.trim(), score = score)
    }

    @Serializable
    private data class MbResponse(val recordings: List<MbRecording> = emptyList())

    @Serializable
    private data class MbRecording(
        val score: Int = 0,
        val title: String = "",
        @SerialName("artist-credit") val artistCredit: List<MbCredit> = emptyList(),
    )

    @Serializable
    private data class MbCredit(val name: String = "", val joinphrase: String = "")

    private companion object {
        const val HOST = "https://musicbrainz.org"
        const val RATE_LIMIT_MS = 1_100L
        const val RETRIES = 2

        /** MusicBrainz asks for a real client string with somewhere to complain. */
        val USER_AGENT = "norppa/${BuildConfig.VERSION_NAME} ( https://github.com/iljasrb/norppa )"
    }
}
