package app.norppa.data.scrobble

import app.norppa.data.scrobble.parse.Text
import kotlin.math.abs

/** What the catalogue settled, and why. */
data class MbVerdict(
    val artist: String,
    val title: String,
    val confidence: Double,
    val reasons: List<String>,
)

/**
 * The MusicBrainz half of smart scrobbling: a conversation with a budget.
 *
 * The old client asked one question and gave up. This one spends its requests where they change the
 * answer, and stops when the budget is gone:
 *
 *  1. an ISRC, which is an exact key and settles everything;
 *  2. the credited artist with the song, which is the normal case;
 *  3. the song alone, re-ranked locally — MusicBrainz' score is relative to its own result set, so the
 *     top hit is always 100 and raw scores cannot be compared between questions;
 *  4. the artist name alone, which tells us whether a dash prefix is a real act at all;
 *  5. the title the uploader typed, for when the parser's cleaning was the thing that was wrong;
 *  6. the title with the version attached, which is how an edit finds its parent recording.
 *
 * Every round can end the conversation early. Nothing here throws: a failed request is one turn fewer.
 */
class MusicBrainzDialogue(
    private val client: MusicBrainzClient,
    private val maxRequests: Int = 6,
    private val deadlineMs: Long = 3_000L,
) {

    private var asked = 0
    private var startedAt = 0L

    private fun canAsk(): Boolean {
        if (startedAt == 0L) startedAt = System.currentTimeMillis()
        if (asked >= maxRequests) return false
        return System.currentTimeMillis() - startedAt < deadlineMs
    }

    private suspend fun <T> ask(block: suspend () -> T?): T? {
        if (!canAsk()) return null
        asked++
        return runCatching { block() }.getOrNull()
    }

    /**
     * @param artist the act the parser settled on
     * @param title the song, cleaned and with its version credit attached
     * @param baseTitle the song without the version credit, which is what a catalogue holds
     * @param versionArtists who the uploader said made this version
     */
    suspend fun resolve(
        isrc: String?,
        artist: String,
        title: String,
        baseTitle: String,
        uploadTitle: String,
        publisherArtist: String?,
        versionArtists: List<String>,
    ): MbVerdict? {
        val reasons = mutableListOf<String>()

        // 1. An ISRC is the recording. Nothing else needs asking.
        if (isrc != null) {
            val exact = ask { client.byIsrc(isrc) }
            if (exact != null) {
                reasons += "isrc $isrc is exactly ${exact.artist} — ${exact.title}"
                return MbVerdict(exact.artist, exact.title, 0.98, reasons)
            }
        }

        // 2/3. The act and the song, then the song alone re-ranked.
        val credited = ask { client.searchRecordings(query(artist, baseTitle), 5) }
        val byTitle = ask { client.searchRecordings("recording:\"${baseTitle.escape()}\"", 12) }
        val candidates = (credited.orEmpty() + byTitle.orEmpty()).distinctBy { it.title.lowercase() + "|" + it.artist.lowercase() }

        val ranked = candidates.map { candidate ->
            candidate to rank(candidate, baseTitle, artist, publisherArtist, versionArtists)
        }.sortedByDescending { it.second }

        val best = ranked.firstOrNull()
        // The act exists but the recording does not: the parser's artist was right and only the title
        // needs the catalogue's spelling.
        if (best != null && best.second >= ACCEPT) {
            val (candidate, score) = best
            reasons += "musicbrainz: ${candidate.artist} — ${candidate.title} (${score.asPercent()})"
            if (candidate.title.foldEquals(baseTitle)) reasons += "the catalogue spells the song the same way"
            return MbVerdict(candidate.artist, candidate.title, confidenceOf(score), reasons)
        }

        // 4. The act alone: is the dash prefix a name at all?
        val canonical = ask { client.artistNamed(artist) }
        if (canonical != null) {
            reasons += "musicbrainz knows the act as \"$canonical\""
            // 5. The upload as typed, for when our cleaning was the wrong part.
            val raw = ask { client.searchRecordings("recording:\"${uploadTitle.escape()}\"", 5) }
            val match = raw.orEmpty().maxByOrNull { rank(it, baseTitle, artist, publisherArtist, versionArtists) }
            if (match != null && rank(match, baseTitle, artist, publisherArtist, versionArtists) >= WEAK) {
                reasons += "the upload's own spelling finds ${match.artist} — ${match.title}"
                return MbVerdict(match.artist, match.title, 0.72, reasons)
            }
            if (Text.fold(canonical) != Text.fold(artist)) {
                return MbVerdict(canonical, title, 0.7, reasons)
            }
        }

        // 6. The version as a whole: "Song (X Remix)" is a recording of its own when it is in there.
        if (versionArtists.isNotEmpty()) {
            val versioned = ask { client.searchRecordings("recording:\"${title.escape()}\"", 5) }
            val hit = versioned.orEmpty().maxByOrNull { rank(it, baseTitle, artist, publisherArtist, versionArtists) }
            if (hit != null && rank(hit, baseTitle, artist, publisherArtist, versionArtists) >= WEAK) {
                reasons += "the version itself is catalogued as ${hit.artist} — ${hit.title}"
                return MbVerdict(hit.artist, hit.title, 0.78, reasons)
            }
        }
        return null
    }

    private fun query(artist: String, title: String): String =
        "recording:\"${title.escape()}\" AND artist:\"${artist.escape()}\""

    /**
     * Re-ranks a candidate against what the upload actually said. A catalogue hit is only useful if it
     * is *this* act and *this* song; the score MusicBrainz attached describes its own result set.
     */
    private fun rank(
        candidate: MbTrack,
        baseTitle: String,
        artist: String,
        publisherArtist: String?,
        versionArtists: List<String>,
    ): Double {
        var score = 0.0
        val titleFit = Text.similarity(candidate.title, baseTitle)
        score += TITLE_WEIGHT * titleFit
        // A catalogue title that carries our version credit is a better witness than a bare one.
        if (versionArtists.isNotEmpty() && versionArtists.any { candidate.title.contains(it, true) }) {
            score += VERSION_WITNESS
        }
        val artistFit = maxOf(
            Text.similarity(candidate.artist, artist),
            publisherArtist?.let { Text.similarity(candidate.artist, it) } ?: 0.0,
        )
        score += ARTIST_WEIGHT * artistFit
        if (candidate.comment.isNotBlank() && versionArtists.any { candidate.comment.contains(it, true) }) {
            score += VERSION_WITNESS
        }
        return score
    }

    private fun confidenceOf(score: Double): Double =
        (0.14 * score + 0.42).coerceIn(0.5, 0.95)

    private fun Double.asPercent(): String = "${(this * 100).toInt()}%"

    private fun String.foldEquals(other: String): Boolean = Text.fold(this) == Text.fold(other)

    private fun String.escape(): String = replace("\\", "\\\\").replace("\"", "\\\"")

    private companion object {
        const val TITLE_WEIGHT = 2.0
        const val ARTIST_WEIGHT = 1.6
        const val VERSION_WITNESS = 0.6

        /** Enough local agreement to accept a catalogue hit. */
        const val ACCEPT = 2.6
        const val WEAK = 1.9

        @Suppress("unused")
        fun Long.deltaSeconds(other: Long): Long = abs(this - other) / 1000
    }
}
