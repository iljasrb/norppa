package app.norppa.data.scrobble

import app.norppa.BuildConfig
import app.norppa.data.remote.await
import app.norppa.data.remote.retryAfterMs
import app.norppa.di.PlainClient
import app.norppa.data.scrobble.parse.Text
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * The questions smart scrobbling can ask a catalogue.
 *
 * Extracted from [MusicBrainzClient] so the dialogue's steps and its re-ranker can be run against a
 * scripted catalogue in a unit test, with no network and no clock of its own.
 *
 * The contract that matters to the caller: an *answer* is a value — an empty list, or `null` for "no
 * act of this name" — and a question that could not be asked at all throws. The two mean different
 * things, and only the first may be remembered.
 */
interface MbCatalogue {
    suspend fun byIsrc(isrc: String): List<MbTrack>
    suspend fun searchRecordings(query: String, limit: Int = 10): List<MbTrack>
    suspend fun artistNamed(name: String): MbArtistName?

    /** Where a recording was released. Empty when the catalogue does not say. */
    suspend fun releasesOf(recording: String): List<MbReleaseInfo> = emptyList()
}

/** MusicBrainz is not taking questions right now: nobody's answer, and worth asking again later. */
class CatalogueBusy(val retryAfterMs: Long) : IOException("MusicBrainz is busy")

/** One release a recording is on, with what it takes to tell the album from a compilation. */
data class MbReleaseInfo(
    val mbid: String,
    val title: String,
    /** Its release group: every edition of one album shares it. */
    val group: String = "",
    /** "Album", "EP", "Single" … */
    val type: String = "",
    /** "Compilation", "DJ-mix", "Live" … */
    val secondaryTypes: List<String> = emptyList(),
    /** "Official", "Promotion", "Bootleg" … */
    val status: String = "",
    /** Who the release is credited to; empty when that was not said. */
    val artist: String = "",
    val date: String = "",
)

/**
 * The album a scrobble of [artist] should carry, or null when that is not certain.
 *
 * A popular recording sits on dozens of releases, most of them compilations and DJ mixes, and an album
 * filed wrongly stays in the listener's history. So only an official release by the act itself counts,
 * and only when it leaves one candidate: one album, or, for a song that is on no album, one EP or single.
 */
internal fun albumFor(artist: String, releases: List<MbReleaseInfo>): MbReleaseInfo? {
    val credits = Text.credits(artist).filter { it.isNotEmpty() }.toSet()
    val own = releases.filter { release ->
        release.title.isNotBlank() && release.mbid.isNotBlank() && release.group.isNotBlank() &&
            release.status.equals("Official", ignoreCase = true) &&
            release.secondaryTypes.all { it.equals("Soundtrack", ignoreCase = true) } &&
            // A search leaves the credit out when the release is by the recording's own artist.
            (release.artist.isBlank() || Text.credits(release.artist).any { it in credits })
    }
    listOf(setOf("album"), setOf("ep", "single")).forEach { types ->
        val groups = own.filter { it.type.lowercase() in types }.groupBy { it.group }
        if (groups.size > 1) return null
        groups.values.singleOrNull()?.let { editions ->
            return editions.minWithOrNull(compareBy({ it.date.isBlank() }, { it.date }))
        }
    }
    return null
}

/**
 * An act the catalogue knows, as it spells it and with its MBID when it has one: the spelling is what
 * the scrobble carries, the MBID is what lets a service split a credit list.
 *
 * [exact] is the difference between "the catalogue has an act of exactly this name (or files an alias
 * of it under exactly this name)" and "the catalogue returned its closest guess". Only the first is
 * evidence: MusicBrainz answers `artist:"We Will Rock You"` with a cast recording that scores 100 and
 * is not an act called that at all.
 */
data class MbArtistName(
    val name: String,
    val mbid: String = "",
    /** Whether the name — or one of the act's real-name aliases — is exactly the name that was asked about. */
    val exact: Boolean = false,
    /**
     * The only match was a "search hint" alias — a misspelling the catalogue redirects to this act.
     * Evidence the act exists and how it is spelled, never evidence the written form is canonical.
     */
    val viaSearchHint: Boolean = false,
)

/**
 * A recording MusicBrainz is prepared to name. [score] is relative to that result set, not absolute.
 */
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
    /** The first release the recording appeared on, as "1980", "1980-01" or "1980-01-22". */
    val firstReleaseDate: String = "",
    /** Where it was released, as far as this answer said; [albumFor] picks the album out of it. */
    val releases: List<MbReleaseInfo> = emptyList(),
)

/**
 * MusicBrainz, for the uploads the local rules cannot place.
 *
 * It is a public service with a one-request-per-second budget and no key, so every rule the service
 * asks for is enforced here rather than trusted to the caller:
 *
 *  - **pace** — one request at a time, never two less than [MIN_GAP_MS] apart, measured from the start
 *    of the previous one. The documented allowance is one per second per IP and exceeding it is
 *    answered with 503 for *every* request until the rate drops, not with a few dropped ones.
 *  - **identify** — a real User-Agent with a contact URL. A missing one is answered with 403, which no
 *    amount of retrying fixes.
 *  - **wait** — a 503 carries `Retry-After` and mostly means that the service itself is busy, whoever is
 *    asking. It is honoured, with a growing delay on top, and retried at most [RETRIES] times.
 *  - **step back** — after [BUSY_AFTER] refusals in a row nothing is asked for a while: questions fail at
 *    once with [CatalogueBusy], and the plays that need an answer wait for it in the outbox.
 *  - **give up** — a malformed query (400, 500), a bad User-Agent (403) and a missing entity (404) are
 *    final. Retrying an identical query that the search server could not parse fails identically.
 *  - **say so** — a question that went unanswered throws, so the caller can tell "the catalogue did not
 *    answer" from "the catalogue has nothing": the two used to arrive as the same empty answer, and a
 *    week of cached nothing was remembered from a dropped connection.
 *  - **stop when cancelled** — the call is enqueued, not executed, so a dialogue that runs out of time
 *    or is thrown away cancels the socket instead of leaving it to finish.
 *
 * Every verdict is cached by the caller so a track is looked up once in its life rather than once per
 * play. The answers behind it are kept here for the session, because the tracks of one act ask the same
 * questions about it.
 */
@Singleton
class MusicBrainzClient @Inject constructor(
    @PlainClient client: OkHttpClient,
    private val json: Json,
) : MbCatalogue {

    /**
     * This client's own copy of the app's client: same pool and dispatcher, but with a whole-call
     * timeout. The search server gives a query three seconds before it gives up on it, so a call still
     * open after [CALL_TIMEOUT_MS] is not going to answer.
     */
    private val http: OkHttpClient = client.newBuilder()
        .callTimeout(CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .build()

    /** One request at a time, so the rate limit is a property of the process and not of a caller. */
    private val gate = Mutex()

    /** When the next request may start. Set from the *start* of the previous one. */
    private var nextAllowedAt = 0L
    private var consecutiveThrottles = 0

    /** Nothing is asked before this; set when the service keeps refusing. */
    @Volatile private var busyUntil = 0L

    private val answers = object : LinkedHashMap<String, MbResponse>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, MbResponse>) = size > ANSWERS
    }

    /** Return all recordings filed under the ISRC so the caller can check the version. */
    override suspend fun byIsrc(isrc: String): List<MbTrack> {
        val url = HOST.toHttpUrl().newBuilder()
            .addPathSegments("ws/2/isrc/${isrc.trim()}")
            .addQueryParameter("fmt", "json")
            .addQueryParameter("inc", "artist-credits")
            .build()
        return fetch(url.toString(), emptyOnNotFound = true).recordings.mapNotNull { it.toMbTrack() }
    }

    /**
     * One question, answered as a ranked list.
     *
     * The score MusicBrainz returns is relative to that result set — the top hit is always 100, and a
     * 100 can come from an alias, a typo or a literal name match — so a caller has to re-rank locally
     * instead of trusting it. [comment], [lengthMs] and [firstReleaseDate] are what make that possible.
     */
    override suspend fun searchRecordings(query: String, limit: Int): List<MbTrack> {
        val url = HOST.toHttpUrl().newBuilder()
            .addPathSegments("ws/2/recording")
            .addQueryParameter("query", query)
            .addQueryParameter("fmt", "json")
            .addQueryParameter("limit", limit.coerceIn(1, 100).toString())
            .build()
        return fetch(url.toString()).recordings.mapNotNull { it.toMbTrack() }
    }

    /**
     * An ISRC names a recording without its releases, so they are browsed for, official ones only.
     */
    override suspend fun releasesOf(recording: String): List<MbReleaseInfo> {
        val url = HOST.toHttpUrl().newBuilder()
            .addPathSegments("ws/2/release")
            .addQueryParameter("recording", recording)
            .addQueryParameter("status", "official")
            .addQueryParameter("inc", "release-groups artist-credits")
            .addQueryParameter("limit", "100")
            .addQueryParameter("fmt", "json")
            .build()
        val answer = fetch(url.toString(), emptyOnNotFound = true)
        // One page does not show every album of a song that is on hundreds of releases.
        if (answer.releaseCount > answer.releases.size) return emptyList()
        return answer.releases.map { it.toInfo() }
    }

    /**
     * Whether a name is an artist MusicBrainz knows, how it spells it, and its MBID when the search
     * returns one.
     *
     * This is the question that settles a credit list: "Maker" existing as an artist is evidence the
     * dash prefix is a name and not part of the song, the canonical spelling is what the scrobble
     * should carry, and the MBID is what a scrobbling service needs to file the play under that act
     * instead of a parsed string. It is also how an inverted reading is caught — the side the parser
     * kept as the song is put through the same question.
     *
     * Both `artist:` and `alias:` are asked: an uploader's name for an act is often one of the act's
     * other names, and the catalogue files the act under its own spelling of it.
     *
     * The question is asked in more than one spelling — see [artistQuery] — because a quoted phrase is
     * matched as written: `artist:"Maker A"` returns nothing at all for an act the catalogue files
     * as "MakerA", and a spelling that cannot be found can never be learned.
     */
    override suspend fun artistNamed(name: String): MbArtistName? {
        val written = name.trim()
        if (written.isEmpty()) return null
        val url = HOST.toHttpUrl().newBuilder()
            .addPathSegments("ws/2/artist")
            .addQueryParameter("query", artistQuery(written))
            .addQueryParameter("fmt", "json")
            .addQueryParameter("limit", ARTIST_CANDIDATES.toString())
            .build()
        val found = fetch(url.toString()).artists
            .filter { it.score >= ARTIST_SCORE }
            .mapNotNull { it.toMbArtistName(written) }
        // A literal name or alias is stronger evidence than spacing or punctuation differences.
        // A search-hint match comes last: it says the act exists, not that the written form is right.
        return found.firstOrNull { it.exact }
            ?: found.firstOrNull {
                Text.creditNames(it.name).size == Text.creditNames(written).size &&
                    Text.sameLetters(it.name, written)
            }
            ?: found.firstOrNull { it.viaSearchHint }
    }

    // ---------------------------------------------------------------------------------------------
    // The wire
    // ---------------------------------------------------------------------------------------------

    /** What one HTTP attempt came back with: an answer, or a reason to try again. */
    private class Attempt(
        val body: MbResponse? = null,
        val status: Int = 0,
        val retryable: Boolean = false,
        val throttled: Boolean = false,
        /** The service's own `Retry-After`, when it sent one. */
        val retryAfterMs: Long = 0L,
    )

    /**
     * One question, paced, retried while the service says the failure was its own, and cancelled with
     * the coroutine that asked.
     *
     * A question that never got an answer throws instead of returning nothing: an empty answer is a
     * fact about the catalogue ("it holds no such recording") and a failed one is a fact about the
     * network, and the dialogue caches the first for a week and must not cache the second at all.
     */
    private suspend fun fetch(url: String, emptyOnNotFound: Boolean = false): MbResponse {
        synchronized(answers) { answers[url] }?.let { return it }
        var attempt = 0
        while (true) {
            val answer = call(url)
            val body = answer.body ?: MbResponse().takeIf { emptyOnNotFound && answer.status == 404 }
            if (body != null) {
                synchronized(answers) { answers[url] = body }
                return body
            }
            if (!answer.retryable || attempt >= RETRIES) {
                if (answer.throttled) throw CatalogueBusy(maxOf(answer.retryAfterMs, MIN_GAP_MS))
                throw IOException("MusicBrainz did not answer")
            }
            attempt++
            if (!answer.throttled) delay(BACKOFF_MS shl (attempt - 1))
        }
    }

    /** One HTTP attempt, spaced from the one before it. */
    private suspend fun call(url: String): Attempt = gate.withLock {
        val busy = busyUntil - System.currentTimeMillis()
        if (busy > 0) throw CatalogueBusy(busy)
        val wait = nextAllowedAt - System.currentTimeMillis()
        if (wait > 0) delay(wait)
        nextAllowedAt = System.currentTimeMillis() + MIN_GAP_MS
        val answer = attempt(url)
        if (answer.throttled) {
            consecutiveThrottles++
            val step = THROTTLE_BACKOFF_MS shl (consecutiveThrottles - 1).coerceAtMost(2)
            nextAllowedAt = System.currentTimeMillis() + maxOf(step, answer.retryAfterMs)
            if (consecutiveThrottles >= BUSY_AFTER) {
                busyUntil = System.currentTimeMillis() + maxOf(BUSY_MS, answer.retryAfterMs)
                // The next question after the break finds out for itself.
                consecutiveThrottles = 0
            }
        } else {
            consecutiveThrottles = 0
        }
        answer
    }

    private suspend fun attempt(url: String): Attempt {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .get()
            .build()
        val call = http.newCall(request)
        val response = try {
            // Enqueued rather than executed, so the coroutine that asked is the one that decides when
            // the request is over: a dialogue that ran out of budget hangs up instead of waiting.
            call.await()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: IOException) {
            // A dropped connection is worth one more try; a cancelled call is not an answer at all.
            return Attempt(retryable = true)
        }
        return response.use { answer ->
            val code = answer.code
            if (!answer.isSuccessful) {
                return@use Attempt(
                    status = code,
                    retryable = code in RETRYABLE,
                    throttled = code == 429 || code == 503,
                    retryAfterMs = answer.header("Retry-After")?.let(::retryAfterMs) ?: 0L,
                )
            }
            val text = answer.body?.string().orEmpty()
            // A body the client cannot read will not read better on a second attempt.
            Attempt(body = runCatching { json.decodeFromString(MbResponse.serializer(), text) }.getOrNull())
        }
    }

    // ---------------------------------------------------------------------------------------------
    // The payload
    // ---------------------------------------------------------------------------------------------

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
            firstReleaseDate = firstReleaseDate.orEmpty(),
            releases = releases.map { it.toInfo() },
        )
    }

    private fun MbRelease.toInfo() = MbReleaseInfo(
        mbid = mbidOf(id),
        title = title.trim(),
        group = group?.id.orEmpty(),
        type = group?.type.orEmpty(),
        secondaryTypes = group?.secondaryTypes.orEmpty(),
        status = status.orEmpty(),
        artist = artistCredit.joinToString("") { it.name + it.joinphrase }.trim(),
        date = date.orEmpty(),
    )

    private fun MbArtist.toMbArtistName(written: String): MbArtistName? {
        if (name.isBlank()) return null
        val exact = exactNameMatch(name, written, aliases)
        return MbArtistName(
            name = name.trim(),
            mbid = mbidOf(id),
            exact = exact,
            viaSearchHint = !exact && searchHintMatch(written, aliases),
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
        val releases: List<MbRelease> = emptyList(),
        @SerialName("release-count") val releaseCount: Int = 0,
    )

    @Serializable
    private data class MbArtist(
        val id: String = "",
        val name: String = "",
        val score: Int = 0,
        val aliases: List<MbAlias> = emptyList(),
    )

    @Serializable
    private data class MbRecording(
        val id: String = "",
        val score: Int = 0,
        val title: String = "",
        val length: Long? = null,
        val disambiguation: String = "",
        @SerialName("first-release-date") val firstReleaseDate: String? = null,
        @SerialName("artist-credit") val artistCredit: List<MbCredit> = emptyList(),
        val releases: List<MbRelease> = emptyList(),
    )

    /** One release a recording appeared on; `date` is "1980", "1980-01" or "1980-01-22". */
    @Serializable
    private data class MbRelease(
        val id: String = "",
        val title: String = "",
        val date: String? = null,
        val status: String? = null,
        @SerialName("release-group") val group: MbReleaseGroup? = null,
        @SerialName("artist-credit") val artistCredit: List<MbCredit> = emptyList(),
    )

    @Serializable
    private data class MbReleaseGroup(
        val id: String = "",
        @SerialName("primary-type") val type: String? = null,
        @SerialName("secondary-types") val secondaryTypes: List<String> = emptyList(),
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

        /**
         * The documented allowance is one request per second per IP; a little over a second leaves room
         * for the round trip that the service measures separately.
         */
        const val MIN_GAP_MS = 1_150L

        /** How long one call may stay open before it is abandoned. */
        const val CALL_TIMEOUT_MS = 8_000L

        /** Attempts after the first, for answers that say "not now" rather than "not ever". */
        const val RETRIES = 3

        const val BACKOFF_MS = 1_000L
        const val THROTTLE_BACKOFF_MS = 1_500L

        /** Refusals in a row that mean "not now" for everybody, and how long to leave it alone then. */
        const val BUSY_AFTER = 6
        const val BUSY_MS = 45_000L

        /** How many answers are kept for the session. */
        const val ANSWERS = 256

        /**
         * 503 is the documented throttle; 429 is its HTTP-standard spelling; 502/504 mean the proxy in
         * front of the service lost the answer, not that the question was wrong.
         */
        val RETRYABLE = setOf(429, 502, 503, 504)

        /** A name is taken as an artist only when the search is this sure of it. */
        const val ARTIST_SCORE = 85

        /** How many artists one name question may return, for the aliases to be considered at all. */
        const val ARTIST_CANDIDATES = 5

        /** A near miss still has to be spelled like the name it is standing in for. */

        val MBID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

        /**
         * MusicBrainz asks for a real client string with somewhere to complain. A request without one
         * is answered with 403, which is a bug in the client and not something to retry.
         */
        val USER_AGENT = "norppa/${BuildConfig.VERSION_NAME} ( https://github.com/iljasrb/norppa )"
    }
}

/**
 * The artist-name question, in every spelling worth asking at once.
 *
 * MusicBrainz matches a quoted name as a phrase, so the account's own spacing can hide an act the
 * catalogue does hold: `artist:"Maker A"` returns nothing at all, because that act is filed as
 * "MakerA". The name as written and the same name with its spaces closed up go into one query, so
 * the second spelling costs neither a second request nor a second of the rate limit.
 *
 * The answer is still judged against the name that was *written*: an act found this way matches by its
 * letters, which is a respelling (`Text.sameLetters`) and never an identification of a different act.
 */
internal fun artistQuery(written: String): String = askedSpellings(written)
    .joinToString(" OR ") { spelling ->
        val escaped = spelling.escapeQuery()
        "artist:\"$escaped\" OR alias:\"$escaped\""
    }

/** The spellings of a name worth asking about: as written, and with its spaces closed up. */
internal fun askedSpellings(written: String): List<String> {
    val closed = written.filterNot { it.isWhitespace() }
    if (closed.isEmpty() || closed == written) return listOf(written)
    return listOf(written, closed)
}

/** Quotes and backslashes would break the Lucene query MusicBrainz parses. */
internal fun String.escapeQuery(): String = buildString(length) {
    this@escapeQuery.forEach { character ->
        if (character in LUCENE_SPECIAL) append('\\')
        append(character)
    }
}

/** Lucene's own special characters: they are syntax unless they are escaped. */
private val LUCENE_SPECIAL = "+-&|!(){}[]^\"~*?:\\/".toSet()

/** One alternative name the catalogue files under an act, with the kind of name it is. */
@Serializable
internal data class MbAlias(val name: String = "", val locale: String = "", val type: String = "")

/** A "search hint" alias is a misspelling the catalogue redirects, not a name the act answers to. */
private fun MbAlias.isSearchHint(): Boolean = type.contains("search hint", ignoreCase = true)

/**
 * Whether the written name is exactly the act's own name: the primary name, or an alias that is a
 * real name of the act. A search-hint alias never confers this — it used to, and a misspelling
 * ("Led Zepplin") was then blessed as the canonical spelling in the scrobble and the spelling
 * memory. Untyped aliases keep the old behaviour: the catalogue omits the type rarely, and an
 * untyped alias is far more often a real name than a hint.
 */
internal fun exactNameMatch(primaryName: String, written: String, aliases: List<MbAlias>): Boolean =
    primaryName.equals(written, ignoreCase = true) ||
        aliases.any { it.name.equals(written, ignoreCase = true) && !it.isSearchHint() }

/** Whether the only thing that matched was a search-hint alias: the act exists, the spelling does not. */
internal fun searchHintMatch(written: String, aliases: List<MbAlias>): Boolean =
    aliases.any { it.name.equals(written, ignoreCase = true) && it.isSearchHint() }
