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

/**
 * The questions smart scrobbling can ask a catalogue.
 *
 * Extracted from [MusicBrainzClient] so the dialogue's steps and its re-ranker can be run against a
 * scripted catalogue in a unit test, with no network and no clock of its own.
 */
interface MbCatalogue {
    suspend fun byIsrc(isrc: String): MbTrack?
    suspend fun searchRecordings(query: String, limit: Int = 10): List<MbTrack>
    suspend fun artistNamed(name: String): MbArtistName?
}

/**
 * An act the catalogue knows, as it spells it and with its MBID when it has one: the spelling is what
 * the scrobble carries, the MBID is what lets a service split a credit list.
 */
data class MbArtistName(val name: String, val mbid: String = "")

/** A recording MusicBrainz is prepared to name. [score] is relative to that result set, not absolute. */
data class MbTrack(
    val artist: String,
    val title: String,
    val score: Int,
    val lengthMs: Long = 0L,
    /** MusicBrainz' own disambiguation comment ("remix", "live", "2011 remaster"). */
    val comment: String = "",
    /**
     * The recording's MusicBrainz id. Both scrobbling APIs take it as the field that ties a play to one
     * recording, so it is worth carrying from the lookup all the way to the submission.
     */
    val mbid: String = "",
    /** The MBIDs of the acts on the recording's credit, in credit order: what a service needs to split it. */
    val artistMbids: List<String> = emptyList(),
)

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
) : MbCatalogue {

    private val gate = Mutex()
    private var lastCall = 0L

    /** Look a recording up by ISRC: no fuzzy matching, so the answer is exact when it exists. */
    override suspend fun byIsrc(isrc: String): MbTrack? {
        val url = HOST.toHttpUrl().newBuilder()
            .addPathSegments("ws/2/isrc/${isrc.trim()}")
            .addQueryParameter("fmt", "json")
            .addQueryParameter("inc", "artist-credits")
            .build()
        return fetch(url.toString())?.recordings?.firstOrNull()?.toMbTrack()
    }

    /**
     * One question, answered as a ranked list.
     *
     * The score MusicBrainz returns is relative to that result set — the top hit is always 100 — so a
     * caller has to re-rank locally instead of trusting it. [comment] and [lengthMs] are what make
     * that possible.
     */
    override suspend fun searchRecordings(query: String, limit: Int): List<MbTrack> {
        val url = HOST.toHttpUrl().newBuilder()
            .addPathSegments("ws/2/recording")
            .addQueryParameter("query", query)
            .addQueryParameter("fmt", "json")
            .addQueryParameter("limit", limit.coerceIn(1, 100).toString())
            .addQueryParameter("inc", "artist-credits")
            .build()
        return fetch(url.toString())?.recordings?.mapNotNull { it.toMbTrack() }.orEmpty()
    }

    /**
     * Whether a name is an artist MusicBrainz knows, how it spells it, and its MBID when the search
     * returns one.
     *
     * This is the question that settles a credit list: "Maker" existing as an artist is evidence the
     * dash prefix is a name and not part of the song, the canonical spelling is what the scrobble
     * should carry, and the MBID is what a scrobbling service needs to file the play under that act
     * instead of a parsed string.
     */
    override suspend fun artistNamed(name: String): MbArtistName? {
        val url = HOST.toHttpUrl().newBuilder()
            .addPathSegments("ws/2/artist")
            .addQueryParameter("query", "artist:\"${name.escapeQuery()}\"")
            .addQueryParameter("fmt", "json")
            .addQueryParameter("limit", "1")
            .build()
        return fetch(url.toString())?.artists?.firstOrNull()
            ?.takeIf { it.score >= ARTIST_SCORE }
            ?.let { MbArtistName(name = it.name, mbid = mbidOf(it.id)) }
            ?.takeIf { it.name.isNotBlank() }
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
        return MbTrack(
            artist = artist,
            title = title.trim(),
            score = score,
            lengthMs = length ?: 0L,
            comment = disambiguation,
            mbid = mbidOf(id),
            artistMbids = artistCredit.map { mbidOf(it.artist.id) }.filter { it.isNotEmpty() }.distinct(),
        )
    }

    /**
     * A MusicBrainz identifier, or nothing.
     *
     * An MBID is a UUID — 36 characters, 8-4-4-4-12, hex — and MusicBrainz writes it in lower case.
     * Anything else is an artefact of a parse, and sending it to a service would file the play against
     * a recording that does not exist.
     */
    private fun mbidOf(value: String): String {
        val trimmed = value.trim().lowercase()
        return if (MBID.matches(trimmed)) trimmed else ""
    }

    @Serializable
    private data class MbResponse(
        val recordings: List<MbRecording> = emptyList(),
        val artists: List<MbArtist> = emptyList(),
    )

    @Serializable
    private data class MbArtist(val id: String = "", val name: String = "", val score: Int = 0)

    @Serializable
    private data class MbRecording(
        val id: String = "",
        val score: Int = 0,
        val title: String = "",
        val length: Long? = null,
        val disambiguation: String = "",
        @SerialName("artist-credit") val artistCredit: List<MbCredit> = emptyList(),
    )

    @Serializable
    private data class MbCredit(
        val name: String = "",
        val joinphrase: String = "",
        val artist: MbArtistRef = MbArtistRef(),
    )

    /** The artist an `artist-credit` entry points at; [id] is its MBID. */
    @Serializable
    private data class MbArtistRef(val id: String = "", val name: String = "")

    private companion object {
        const val HOST = "https://musicbrainz.org"
        const val RATE_LIMIT_MS = 1_100L
        const val RETRIES = 2

        /** A name is taken as an artist only when the search is this sure of it. */
        const val ARTIST_SCORE = 85

        val MBID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

        /** MusicBrainz asks for a real client string with somewhere to complain. */
        val USER_AGENT = "norppa/${BuildConfig.VERSION_NAME} ( https://github.com/iljasrb/norppa )"
    }
}
