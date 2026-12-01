package app.norppa.data.scrobble.parse

import app.norppa.data.scrobble.ScrobbleRules
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.io.File
import kotlin.math.exp

/**
 * Measures the parser on labelled data, and fits the weights it scores with.
 *
 * Both halves are skipped unless the corpora are on disk, so CI stays offline:
 *
 *     SCROBBLE_LABELS=/path/labels/mb_version.jsonl \
 *         ./gradlew :app:testDebugUnitTest --tests '*ScrobbleEvalTest'
 *
 * The labels come from `tools/scrobble-dataset/mb_versions.py` (MusicBrainz canonical dump) and from
 * the SoundCloud corpus, both in the JSONL of DATASET_FORMAT.md.
 */
class ScrobbleEvalTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Streams the corpora and keeps a bounded sample: the full MusicBrainz-derived set is millions of
     * rows and hundreds of megabytes, and a test JVM does not need to hold it to measure a percentage.
     */
    private fun labels(max: Int = 250_000, only: String? = null): List<Example> {
        val paths = System.getenv("SCROBBLE_LABELS")?.split(',')?.filter { it.isNotBlank() } ?: return emptyList()
        val examples = ArrayList<Example>()
        for (path in paths.filter { File(it).isFile }) {
            File(path).bufferedReader().use { reader ->
                while (examples.size < max) {
                    val line = reader.readLine() ?: break
                    if (line.isBlank()) continue
                    val example = runCatching {
                        parseExample(json.parseToJsonElement(line).jsonObject)
                    }.getOrNull() ?: continue
                    if (only != null && example.split != only) continue
                    examples += example
                }
            }
            if (examples.size >= max) break
        }
        return examples
    }

    private fun parseExample(row: JsonObject): Example {
        val input = row["input"]!!.jsonObject
        val gold = row["gold"]!!.jsonObject
        return Example(
            title = input["title"]!!.jsonPrimitive.content,
            uploader = input["uploader"]?.textOrNull(),
            publisher = input["publisher_artist"]?.textOrNull(),
            artist = gold["artist"]!!.jsonPrimitive.content,
            song = gold["title"]!!.jsonPrimitive.content,
            versionType = gold["version_type"]?.textOrNull().orEmpty(),
            split = row["split"]?.textOrNull() ?: "train",
            source = row["source"]?.textOrNull() ?: "?",
        )
    }

    /** A JSON value as text, and null for a missing or null key. */
    private fun kotlinx.serialization.json.JsonElement.textOrNull(): String? = runCatching {
        if (this is kotlinx.serialization.json.JsonNull) null else jsonPrimitive.content
    }.getOrNull()

    private data class Example(
        val title: String,
        val uploader: String?,
        val publisher: String?,
        val artist: String,
        val song: String,
        val versionType: String,
        val split: String,
        val source: String,
    )

    private fun input(example: Example) = TitleInput(
        title = example.title,
        uploader = example.uploader,
        publisherArtist = example.publisher,
    )

    /**
     * The whole engine, on held-out data: artist and title exactly as they would be scrobbled, and the
     * same measurement for the two weaker ways of reading an upload (what the app did before, and what
     * it does with smart scrobbling switched off).
     */
    @Test
    fun `report accuracy on the labelled corpora`() {
        val examples = labels()
        org.junit.Assume.assumeTrue(
            "no SCROBBLE_LABELS, nothing to measure",
            examples.isNotEmpty(),
        )
        val model = ScrobbleRules.fromBundled(File("src/main/assets/scrobble_model.json").readText())
        val parser = TitleParser(model, ScrobbleWeights.of(model.weights))

        val test = examples.filter { it.split == "test" }.ifEmpty { examples }
        org.junit.Assume.assumeTrue("need at least a hundred held-out labels", test.size >= 100)
        var artistHits = 0
        var titleHits = 0
        var bothHits = 0
        var rawArtistHits = 0
        var rawBothHits = 0
        val perType = mutableMapOf<String, IntArray>()
        val failures = mutableListOf<String>()
        // Error taxonomy: which kind of mistake is left, so the next change is aimed at the biggest bar
        // instead of at whatever example happened to be printed.
        val errorKinds = mutableMapOf<String, Int>()

        test.forEach { example ->
            val parsed = parser.parse(input(example))
            val artistHit = parsed.artist.equals(example.artist, ignoreCase = true)
            // Case-insensitively, like Last.fm: MusicBrainz spells a remix "remix" 43 times for every
            // "Remix", so demanding one casing would measure the corpus, not the parser.
            val titleHit = parsed.title.equals(example.song, ignoreCase = true)
            if (artistHit) artistHits++
            if (titleHit) titleHits++
            if (artistHit && titleHit) bothHits++ else {
                if (failures.size < 10) {
                    failures += "«${example.title}» [${example.versionType}] want '${example.artist}' / '${example.song}' " +
                        "got '${parsed.artist}' / '${parsed.title}'"
                }
                val kind = classify(example, parsed, artistHit, titleHit)
                errorKinds[kind] = (errorKinds[kind] ?: 0) + 1
            }
            // What the app does today with smart scrobbling off: the upload goes out as it stands.
            val rawArtist = example.uploader.orEmpty().ifEmpty { example.publisher.orEmpty() }
            if (rawArtist.equals(example.artist, ignoreCase = true)) rawArtistHits++
            if (rawArtist.equals(example.artist, ignoreCase = true) &&
                example.title.equals(example.song, ignoreCase = true)
            ) rawBothHits++

            val bucket = perType.getOrPut(example.versionType) { IntArray(3) }
            bucket[0]++
            if (artistHit) bucket[1]++
            if (artistHit && titleHit) bucket[2]++
        }

        fun percent(part: Int, whole: Int) = if (whole == 0) "—" else "%.1f%%".format(100.0 * part / whole)

        val report = mutableListOf<String>()
        report += "== smart scrobble accuracy (${test.size} held-out labels)"
        report += "   artist field exact   ${percent(artistHits, test.size)}"
        report += "   title exact          ${percent(titleHits, test.size)}"
        report += "   both exact           ${percent(bothHits, test.size)}"
        report += "   -- today, smart off: artist ${percent(rawArtistHits, test.size)}  both ${percent(rawBothHits, test.size)}"
        report += "   per version type:"
        perType.entries.sortedByDescending { it.value[0] }.forEach { (type, counts) ->
            report += "     %-14s %6d  artist %6s  both %6s".format(
                type.ifEmpty { "(none)" }, counts[0], percent(counts[1], counts[0]), percent(counts[2], counts[0]))
        }
        report += "   what is still wrong:"
        errorKinds.entries.sortedByDescending { it.value }.forEach { (kind, count) ->
            report += "     %-22s %6d  %s".format(kind, count, percent(count, test.size))
        }
        if (failures.isNotEmpty()) {
            report += "   worst cases:"
            failures.forEach { report += "     $it" }
        }
        // Gradle swallows a test's stdout, and this report is the measurement the work is aimed at, so
        // it is written where it can be read and diffed against the previous run.
        val path = System.getenv("SCROBBLE_REPORT") ?: "/tmp/scrobble-eval.txt"
        report.forEach(::println)
        File(path).writeText(report.joinToString("\n") + "\n")
        println("report written to $path")
    }

    /**
     * Which kind of mistake a wrong row is. The order matters: a row is filed under the first thing
     * that is wrong, from the coarsest to the finest.
     */
    private fun classify(
        example: Example,
        parsed: ParseResult,
        artistHit: Boolean,
        titleHit: Boolean,
    ): String {
        val gotArtist = Text.fold(parsed.artist.orEmpty())
        val wantArtist = Text.fold(example.artist)
        val uploader = Text.fold(example.uploader.orEmpty())
        val publisher = Text.fold(example.publisher.orEmpty())
        if (!artistHit) {
            return when {
                gotArtist == uploader && wantArtist != uploader -> "artist: took the account"
                wantArtist == uploader -> "artist: refused the account"
                gotArtist == publisher -> "artist: took the publisher"
                wantArtist.split(' ') .size > gotArtist.split(' ').size -> "artist: lost a credit"
                else -> "artist: picked the wrong side"
            }
        }
        val ourCredit = parsed.title.substringAfter(" (", "")
        val wantCredit = example.song.substringAfter(" (", "")
        return when {
            parsed.title.equals(example.song, ignoreCase = true) -> "casing"
            ourCredit.isEmpty() && wantCredit.isNotEmpty() -> "title: lost the version"
            ourCredit.isNotEmpty() && wantCredit.isEmpty() -> "title: added a version"
            ourCredit.isNotEmpty() && wantCredit.isNotEmpty() -> "title: version spelled differently"
            else -> "title: base differs"
        }
    }

    /**
     * Fits the orientation weights by softmax regression over the enumerated hypotheses.
     *
     * With the hypotheses already enumerated, scoring them is the whole inference, so a linear model
     * fitted by stochastic gradient descent is the right size of answer: it learns how much each piece
     * of evidence is worth relative to the others, which is exactly what the hand-set table guesses.
     * The label for an example is the hypothesis whose song side is the song: that identifies the
     * artist side too, and it keeps the trained objective independent of the ownership rules.
     */
    @Test
    fun `fit the orientation weights`() {
        val out = System.getenv("SCROBBLE_WEIGHTS_OUT")
        val examples = labels(only = "train")
        org.junit.Assume.assumeTrue(
            "no SCROBBLE_LABELS/SCROBBLE_WEIGHTS_OUT, nothing to fit",
            examples.isNotEmpty() && !out.isNullOrBlank(),
        )
        val model = ScrobbleRules.fromBundled(File("src/main/assets/scrobble_model.json").readText())
        val parser = TitleParser(model)
        val names = ScrobbleWeights.DEFAULT.asMap().keys.toList()
        val weights = names.associateWith { ScrobbleWeights.DEFAULT.asMap().getValue(it) }.toMutableMap()

        val limit = (System.getenv("SCROBBLE_TRAIN_LIMIT") ?: "400000").toInt()
        val rows = examples.take(limit)
        var used = 0
        var correctBefore = 0
        repeat(EPOCHS) { epoch ->
            val rate = LEARNING_RATE / (1.0 + epoch)
            rows.forEach { example ->
                val hypotheses = parser.analyse(input(example))
                if (hypotheses.size < 2) return@forEach
                val label = hypotheses.indexOfFirst { Text.fold(it.titleRaw) == Text.fold(baseOf(example.song)) }
                if (label < 0) return@forEach
                used++
                if (epoch == 0 && label == 0) correctBefore++
                val scores = hypotheses.map { h -> dot(weights, h.features) }
                val probabilities = softmax(scores)
                hypotheses.forEachIndexed { index, hypothesis ->
                    val error = probabilities[index] - if (index == label) 1.0 else 0.0
                    if (error == 0.0) return@forEachIndexed
                    hypothesis.features.forEach { (name, value) ->
                        weights[name] = (weights.getValue(name) - rate * (error * value + L2 * weights.getValue(name)))
                    }
                }
            }
        }
        println("== fitted on $used hypothesis sets (${rows.size} examples, $EPOCHS epochs)")
        println("   rank-1 before fitting: %.1f%%".format(100.0 * correctBefore / used.coerceAtLeast(1)))
        names.forEach { name ->
            println("   %-24s %7.3f  (was %7.3f)".format(name, weights.getValue(name), ScrobbleWeights.DEFAULT.asMap().getValue(name)))
        }
        File(out!!).writeText(weights.entries.joinToString("\n") { (name, value) -> "$name\t$value" })
        println("   written to $out")
        // A fitted table that drives everything to one feature is not a fit, it is a collapse.
        org.junit.Assert.assertTrue(
            "the fitted weights should stay in a sane range",
            weights.values.all { it > -12.0 && it < 12.0 },
        )
    }

    /**
     * The song without its version credits. A chain carries two brackets ("Song (X Remix) (Y Edit)"),
     * so every trailing group comes off, not just the last one.
     */
    private fun baseOf(song: String): String {
        var text = song.trim()
        while (true) {
            val stripped = text.replace(Regex("\\s*\\([^()]*\\)\\s*$"), "").trim()
            if (stripped == text) return text
            text = stripped
        }
    }

    private fun dot(weights: Map<String, Double>, features: Map<String, Double>): Double {
        var total = 0.0
        features.forEach { (name, value) -> total += (weights[name] ?: 0.0) * value }
        return total
    }

    private fun softmax(scores: List<Double>): List<Double> {
        if (scores.isEmpty()) return emptyList()
        val max = scores.max()
        val exp = scores.map { exp(it - max) }
        val sum = exp.sum()
        return exp.map { if (sum > 0) it / sum else 1.0 / scores.size }
    }

    private companion object {
        const val EPOCHS = 6
        const val LEARNING_RATE = 0.08
        const val L2 = 1e-5
    }
}
