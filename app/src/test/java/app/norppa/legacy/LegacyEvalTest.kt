package app.norppa.legacy

import app.norppa.data.model.PublisherMetadata
import app.norppa.data.model.Track
import app.norppa.data.model.User
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.io.File

/**
 * Measures what smart scrobbling said before the rework — the rules in [LegacyRules], with the model
 * that shipped with them — on the same held-out labels the new parser is measured on.
 *
 * The point is a fair comparison, not a nostalgic one: same rows, same exact-match rule (case
 * insensitive), each engine with the model it was built with. Skipped unless the labels are on disk:
 *
 *     SCROBBLE_LABELS=/path/labels/mb_version.jsonl \
 *     SCROBBLE_V1_MODEL=/path/model-v1.json \
 *         ./gradlew :app:testDebugUnitTest --tests '*LegacyEvalTest'
 */
class LegacyEvalTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private class Example(
        val title: String,
        val uploader: String?,
        val publisher: String?,
        val artist: String,
        val song: String,
    )

    private fun examples(max: Int = 250_000): List<Example> {
        val path = System.getenv("SCROBBLE_LABELS")?.split(',')?.firstOrNull { it.isNotBlank() }
            ?: return emptyList()
        if (!File(path).isFile) return emptyList()
        val out = ArrayList<Example>()
        File(path).bufferedReader().use { reader ->
            // The same window the new parser is measured on: the first rows of the file, held-out only.
            var read = 0
            while (read < max) {
                val line = reader.readLine() ?: break
                read++
                if (line.isBlank()) continue
                val row = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull() ?: continue
                val input = row["input"]?.asObject() ?: continue
                val gold = row["gold"]?.asObject() ?: continue
                if (row.text("split") != "test") continue
                val artist = gold.text("artist") ?: continue
                val song = gold.text("title") ?: continue
                val title = input.text("title") ?: continue
                out += Example(
                    title = title,
                    uploader = input.text("uploader"),
                    publisher = input.text("publisher_artist"),
                    artist = artist,
                    song = song,
                )
            }
        }
        return out
    }

    private fun kotlinx.serialization.json.JsonElement.asObject(): JsonObject? =
        runCatching { jsonObject }.getOrNull()

    private fun JsonObject.text(key: String): String? {
        val element = this[key] ?: return null
        return runCatching { element.jsonPrimitive.content }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    @Test
    fun `report the rules that shipped before the rework`() {
        val rows = examples()
        org.junit.Assume.assumeTrue("no SCROBBLE_LABELS, nothing to measure", rows.isNotEmpty())
        val modelPath = System.getenv("SCROBBLE_V1_MODEL") ?: return
        val model = LegacyRules.fromBundled(File(modelPath).readText())

        var artistHits = 0
        var titleHits = 0
        var bothHits = 0
        var answered = 0
        val failures = mutableListOf<String>()

        rows.forEach { example ->
            val track = Track(
                id = 1L,
                title = example.title,
                user = User(username = example.uploader.orEmpty()),
                publisher_metadata = example.publisher?.let { PublisherMetadata(artist = it) },
            )
            val identity = LegacyRules.normalize(track, model)
            if (identity != null) answered++
            val artist = identity?.artist ?: example.uploader.orEmpty()
            val title = identity?.title ?: example.title
            val artistHit = artist.equals(example.artist, ignoreCase = true)
            val titleHit = title.equals(example.song, ignoreCase = true)
            if (artistHit) artistHits++
            if (titleHit) titleHits++
            if (artistHit && titleHit) bothHits++ else if (failures.size < 8) {
                failures += "«${example.title}» want '${example.artist}' / '${example.song}' " +
                    "got '$artist' / '$title'"
            }
        }

        fun percent(part: Int, whole: Int) = if (whole == 0) "—" else "%.1f%%".format(100.0 * part / whole)
        val report = mutableListOf<String>()
        report += "== v1 (rules before the rework) on ${rows.size} held-out labels"
        report += "   artist field exact   ${percent(artistHits, rows.size)}"
        report += "   title exact          ${percent(titleHits, rows.size)}"
        report += "   both exact           ${percent(bothHits, rows.size)}"
        report += "   a reading was given  ${percent(answered, rows.size)}"
        report += "   worst cases:"
        failures.forEach { report += "     $it" }
        val path = System.getenv("SCROBBLE_REPORT") ?: "/tmp/scrobble-eval-v1.txt"
        report.forEach(::println)
        File(path).writeText(report.joinToString("\n") + "\n")
    }
}
