package app.norppa.data.scrobble

import app.norppa.data.scrobble.parse.ScrobbleWeights
import app.norppa.data.scrobble.parse.Text
import app.norppa.data.scrobble.parse.TitleInput
import app.norppa.data.scrobble.parse.TitleParser
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/**
 * The offline reading scored on real uploads, against what a music catalogue files under the same ISRC.
 *
 * `tools/scrobble-corpus/label.py` builds the file from public tracks. An upload is only counted when
 * the catalogue's recording is as long as the upload, because uploaders put the original's ISRC on
 * their own edits. Uploads are split by account into `dev`, to work on, and `test`, to believe:
 *
 *     SCROBBLE_GOLD=gold.jsonl SCROBBLE_MISSES=misses.tsv ./gradlew :app:testDebugUnitTest \
 *         --tests '*CatalogueLabelsEvalTest'
 *
 * - **act**: the act Last.fm would be sent is one of the recording's main artists;
 * - **title**: the song and its version agree. Guests named in the title and "Original Mix" are left
 *   out of the comparison, since the catalogues do not agree on writing them.
 */
class CatalogueLabelsEvalTest {

    @Serializable
    private data class Gold(val title: String, val artist: String, val contrib: List<List<String>>, val dur: Long)

    @Serializable
    private data class Row(
        val title: String,
        val uploader: String,
        val publisher: String? = null,
        val album: String? = null,
        val release_title: String? = null,
        val genre: String? = null,
        val duration: Long = 0,
        val g: Gold,
    )

    private class Tally {
        var rows = 0
        var act = 0
        var title = 0
        var both = 0
        fun line() = "%5d rows  act %5.1f %%  title %5.1f %%  both %5.1f %%"
            .format(rows, act.share(), title.share(), both.share())
        private fun Int.share() = 100.0 * this / rows.coerceAtLeast(1)
    }

    @Test
    fun `report accuracy on uploads a catalogue knows`() {
        val path = System.getenv("SCROBBLE_GOLD")
        assumeTrue("no SCROBBLE_GOLD, nothing to measure", !path.isNullOrBlank())
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
        val model = ScrobbleRules.fromBundled(File("src/main/assets/scrobble_model.json").readText())
        val parser = TitleParser(model, ScrobbleWeights.of(model.weights))
        val tallies = sortedMapOf<String, Tally>()
        val misses = System.getenv("SCROBBLE_MISSES")?.let { File(it).printWriter() }

        File(path!!).forEachLine { line ->
            val row = json.decodeFromString(Row.serializer(), line)
            if (abs(row.duration / 1000 - row.g.dur) > 3) return@forEachLine
            val read = parser.parse(
                TitleInput(row.title, row.uploader, row.publisher, row.album, row.genre, row.release_title)
            )
            val uploadedArtist = row.publisher?.takeIf { it.isNotBlank() } ?: row.uploader
            val identity = named(local(read, uploadedArtist), row.uploader)
            val title = identity.title
            val sent = ScrobbleTrack(
                identity.artist, identity.artistCredits, title, null, 0, null, startedAt = 0,
            ).leadArtist
            val mains = row.g.contrib.filter { it.getOrNull(1) != "Featured" }.map { it[0] } + row.g.artist
            val actOk = mains.any { Text.sameLetters(it, sent) || it.equals(sent, ignoreCase = true) }
            val titleOk = song(title) == song(row.g.title)
            val split = if (Text.fold(row.uploader).hashCode().mod(2) == 0) "dev" else "test"
            for (name in listOf(split, "all")) tallies.getOrPut(name) { Tally() }.apply {
                rows++
                if (actOk) act++
                if (titleOk) this.title++
                if (actOk && titleOk) both++
            }
            if (split == "dev" && !(actOk && titleOk)) misses?.println(
                listOf(
                    (if (actOk) "-" else "A") + (if (titleOk) "-" else "T"), row.title, row.uploader,
                    row.publisher.orEmpty(), row.release_title.orEmpty(), "=> $sent | $title",
                    "GOLD ${row.g.artist} | ${row.g.title}",
                ).joinToString("\t")
            )
        }
        misses?.close()
        tallies.forEach { (name, tally) -> println("catalogue labels, ${name.padEnd(4)} ${tally.line()}") }
    }

    private fun song(title: String): String = Text.fold(
        title.replace(GUESTS, " ").replace(ORIGINAL, " ")
    ).filter { it.isLetterOrDigit() }.ifEmpty { title.lowercase().trim() }

    private companion object {
        val GUESTS = Regex("[(\\[](?:feat|ft|featuring|with)\\b[^)\\]]*[)\\]]|\\s(?:feat|ft)\\.?\\s[^(\\[]*", RegexOption.IGNORE_CASE)
        val ORIGINAL = Regex("[(\\[]?original (?:mix|version)[)\\]]?", RegexOption.IGNORE_CASE)
    }
}
