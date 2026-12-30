package app.norppa.data.lyrics

import app.norppa.BuildConfig
import app.norppa.data.local.LyricsEntity
import app.norppa.data.local.NorppaDb
import app.norppa.data.remote.attempt
import app.norppa.data.remote.await
import app.norppa.data.scrobble.parse.Text
import app.norppa.di.PlainClient
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

@Serializable
internal data class LrcLibEntry(
    val trackName: String? = null,
    val artistName: String? = null,
    /** Seconds. */
    val duration: Double? = null,
    val instrumental: Boolean = false,
    val syncedLyrics: String? = null,
)

private val creditSeparator = Regex("""(?i)\s+(?:feat\.?|ft\.?|featuring|x|&)\s+|,\s+""")

private fun credits(name: String) = creditSeparator.split(name).map(Text::fold).filter { it.isNotBlank() }

private val uploadSuffix = Regex(
    """(?i)\s*[\[(](?:official (?:music )?(?:audio|video)|lyrics?|lyric video|(?:feat\.?|ft\.?|featuring)\s+[^\])]+)[\])]\s*$"""
)

private fun recordingTitle(title: String) = title.replace(uploadSuffix, "").trim()

/** Keep version labels and require a matching credit even for a close spelling. */
internal fun bestLyrics(found: List<LrcLibEntry>, artist: String, title: String, durationMs: Long): String? {
    val wantedTitle = Text.fold(recordingTitle(title))
    val wantedArtist = Text.fold(artist)
    if (wantedTitle.isBlank() || wantedArtist.isBlank()) return null
    val acts = credits(artist)
    data class Match(val lyrics: String, val distance: Int, val partialCredit: Boolean, val off: Double)
    return found.mapNotNull { entry ->
        val lyrics = entry.syncedLyrics?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val off = abs((entry.duration ?: 0.0) * 1_000 - durationMs)
        if (entry.instrumental || !off.isFinite() || off > MAX_OFF_MS) return@mapNotNull null
        val name = entry.artistName.orEmpty()
        val by = Text.fold(name)
        if (by.isEmpty() || (by != wantedArtist && by !in acts && wantedArtist !in credits(name))) {
            return@mapNotNull null
        }
        val candidate = Text.fold(recordingTitle(entry.trackName.orEmpty()))
        val distance = when {
            candidate == wantedTitle -> 0
            wantedTitle.length !in 8..160 || abs(candidate.length - wantedTitle.length) > 2 -> return@mapNotNull null
            else -> Text.levenshtein(candidate, wantedTitle)
        }
        if (distance > minOf(2, wantedTitle.length / 8)) return@mapNotNull null
        Match(lyrics, distance, by != wantedArtist, off)
    }.minWithOrNull(compareBy<Match> { it.distance }.thenBy { it.partialCredit }.thenBy { it.off })?.lyrics
}

private const val MAX_OFF_MS = 3_000.0

@Serializable
private data class BetterLyricsAnswer(val ttml: String? = null)

/**
 * Timed lyrics. lrclib.net has them line by line, and is told the artist and title of the track. With
 * word timing wanted, betterlyrics.org is asked first, which is told the album and length as well.
 */
@Singleton
class LyricsRepository @Inject constructor(
    @PlainClient private val client: OkHttpClient,
    private val json: Json,
    private val db: NorppaDb,
) {
    suspend fun of(
        trackId: Long, artist: String, title: String, durationMs: Long, album: String? = null,
        byWord: Boolean = false, onCached: suspend (Lyrics) -> Unit = {},
    ): Lyrics? {
        if (artist.isBlank() || title.isBlank() || durationMs !in SONG_MS) return null
        val key = "v2|${Text.fold(artist)}|${Text.fold(title)}" + if (byWord) "|words" else ""
        val now = System.currentTimeMillis()
        val kept = db.lyrics(trackId)?.takeIf { it.key == key }
        val cached = kept?.let { withContext(Dispatchers.Default) { parseLrc(it.lrc) } }
        if (kept != null) {
            if (cached == null && now - kept.fetchedAt < MISS_TTL_MS) return null
            if (cached != null) {
                if (!needsWordRefresh(byWord, cached, now - kept.fetchedAt)) return cached
                onCached(cached)
            }
        }
        return withContext(Dispatchers.IO) {
            val words = if (byWord) attempt { searchWords(artist, title, album, durationMs) } else ""
            // A provider outage must not replace good lines or reset their expiry.
            if (words == null && cached != null) return@withContext cached
            val lrc = words?.takeIf { it.isNotBlank() && parseLrc(it)?.byWord == true }
                ?: kept?.lrc?.takeIf { cached != null }
                ?: (attempt { findLines(artist, title, durationMs) } ?: return@withContext null)
            if (words != null) attempt { db.putLyrics(LyricsEntity(trackId, key, lrc, now)) }
            parseLrc(lrc)
        }
    }

    /**
     * Lyrics with timed words, or an empty text when there are none. Only what the service has already
     * looked up for somebody is open to all; for anything else it answers 401, which is a miss here.
     * It files songs by album too, and an upload's album is often not the one it knows.
     */
    private suspend fun searchWords(artist: String, title: String, album: String?, durationMs: Long): String {
        for (release in listOfNotNull(album?.trim()?.takeIf { it.isNotEmpty() }, "")) {
            val url = "https://api.betterlyrics.org/getLyrics".toHttpUrl().newBuilder()
                .addQueryParameter("s", title.trim())
                .addQueryParameter("a", artist.trim())
                .apply { if (release.isNotEmpty()) addQueryParameter("al", release) }
                .addQueryParameter("d", ((durationMs + 500) / 1_000).toString())
                .build()
            val ttml = client.newCall(request(url)).await().use { response ->
                when {
                    response.code == 401 || response.code == 404 -> null
                    !response.isSuccessful -> throw IOException("betterlyrics answered ${response.code}")
                    else -> json.decodeFromString<BetterLyricsAnswer>(response.body?.string().orEmpty()).ttml
                }
            }
            ttml?.let { lrcFromTtml(it, durationMs) }?.let { return it }
        }
        return ""
    }

    private fun request(url: HttpUrl) = Request.Builder().url(url)
        .header("User-Agent", "norppa/${BuildConfig.VERSION_NAME} (https://github.com/iljasrb/norppa)")
        .build()

    private suspend fun findLines(artist: String, title: String, durationMs: Long): String {
        bestLyrics(search(artist, title), artist, title, durationMs)?.let { return it }
        // A strict title query cannot return misspellings. Limit the retry to the primary act.
        val primary = creditSeparator.split(artist, limit = 2).first().trim()
        val cleaned = recordingTitle(title)
        val retry = search(primary, cleaned.takeIf { it != title || primary != artist })
        return bestLyrics(retry, artist, title, durationMs).orEmpty()
    }

    private suspend fun search(artist: String, title: String?): List<LrcLibEntry> {
        val url = "https://lrclib.net/api/search".toHttpUrl().newBuilder()
            .apply { if (!title.isNullOrBlank()) addQueryParameter("track_name", title) }
            .addQueryParameter("artist_name", artist)
            .build()
        return client.newCall(request(url)).await().use { response ->
            if (!response.isSuccessful) throw IOException("lrclib answered ${response.code}")
            json.decodeFromString(response.body?.string() ?: throw IOException("lrclib answered nothing"))
        }
    }

    private companion object {
        /** Shorter is a jingle and longer is a mix; neither has a song's words. */
        val SONG_MS = 30_000L..900_000L
        const val MISS_TTL_MS = 14L * 24 * 60 * 60_000
    }
}


internal fun needsWordRefresh(requested: Boolean, cached: Lyrics, ageMs: Long) =
    requested && !cached.byWord && ageMs >= 24 * 60 * 60_000L
