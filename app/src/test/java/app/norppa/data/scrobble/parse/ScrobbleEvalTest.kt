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
        // A fitted table can be measured before it ships: point SCROBBLE_WEIGHTS_IN at the TSV the
        // fitting test wrote and this run scores it on the same held-out rows as the shipped table.
        val parser = TitleParser(model, ScrobbleWeights.of(fittedWeights() ?: model.weights))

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
        // Every wrong row, with the evidence that produced it, when a path is given. Ten examples say
        // what a mistake looks like; the whole set says which mistake is worth fixing.
        val dump = System.getenv("SCROBBLE_FAILURES")?.let { mutableListOf<String>() }
        // One worked example per kind of mistake, so the report argues for the fix as well as the count.
        val samples = mutableMapOf<String, MutableList<String>>()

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
                val bucket = samples.getOrPut(kind) { mutableListOf() }
                if (bucket.size < 3) {
                    bucket += "«${example.title}» want '${example.artist}' / '${example.song}' " +
                        "got '${parsed.artist}' / '${parsed.title}'"
                }
                dump?.add(
                    """{"kind":"${kind.escapeJson()}","title":"${example.title.escapeJson()}",""" +
                        """"uploader":"${example.uploader.orEmpty().escapeJson()}",""" +
                        """"publisher":"${example.publisher.orEmpty().escapeJson()}",""" +
                        """"want_artist":"${example.artist.escapeJson()}",""" +
                        """"want_title":"${example.song.escapeJson()}",""" +
                        """"got_artist":"${parsed.artist.orEmpty().escapeJson()}",""" +
                        """"got_title":"${parsed.title.escapeJson()}",""" +
                        """"version":"${example.versionType.escapeJson()}",""" +
                        """"source":"${parsed.source.name}",""" +
                        """"confidence":${"%.3f".format(java.util.Locale.ROOT, parsed.confidence)},""" +
                        """"reasons":"${parsed.reasons.joinToString(" | ").escapeJson()}"}""",
                )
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
        if (samples.isNotEmpty()) {
            report += "   a case for every kind:"
            errorKinds.entries.sortedByDescending { it.value }.forEach { (kind, count) ->
                samples[kind]?.forEach { report += "     %-22s %6d  %s".format(kind, count, it) }
            }
        }
        // Gradle swallows a test's stdout, and this report is the measurement the work is aimed at, so
        // it is written where it can be read and diffed against the previous run.
        val path = System.getenv("SCROBBLE_REPORT") ?: "/tmp/scrobble-eval.txt"
        report.forEach(::println)
        File(path).writeText(report.joinToString("\n") + "\n")
        // The whole wrong set, one JSON object per row, for whoever is deciding what to fix next.
        System.getenv("SCROBBLE_FAILURES")?.let { dumpPath ->
            File(dumpPath).writeText(dump.orEmpty().joinToString("\n", postfix = "\n"))
            println("${dump.orEmpty().size} wrong rows written to $dumpPath")
        }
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

    /** A fitted table on disk, in the `name<TAB>value` form the fitting test writes. */
    private fun fittedWeights(): Map<String, Double>? {
        val path = System.getenv("SCROBBLE_WEIGHTS_IN") ?: return null
        val file = File(path).takeIf { it.isFile } ?: return null
        return file.readLines()
            .mapNotNull { line ->
                val parts = line.split('\t')
                if (parts.size != 2) null else parts[0] to (parts[1].toDoubleOrNull() ?: return@mapNotNull null)
            }
            .toMap()
    }

    /**
     * Fits the orientation weights by softmax regression over the enumerated hypotheses.
     *
     * With the hypotheses already enumerated, scoring them is the whole inference, so a linear model is
     * the right size of answer: it learns how much each piece of evidence is worth relative to the
     * others, which is exactly what the hand-set table guesses. The label for an example is the
     * hypothesis whose song side is the song: that identifies the artist side too, and it keeps the
     * trained objective independent of the ownership rules.
     *
     * Two things done here are what the previous fit lacked. Every feature gets its own decaying step
     * (Adagrad), because one weight is set by hundreds of thousands of rows and another by a few hundred,
     * and a single learning rate makes the rare ones thrash. And every fifth row is held out, so the
     * reported number is a measurement rather than a memory: the snapshot that wins on the held-out rows
     * is the one that would ship, and the hand-set table is scored beside it.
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
        val defaults = ScrobbleWeights.DEFAULT.asMap()
        val names = defaults.keys.toList()
        var weights = defaults.toMutableMap()
        val step = names.associateWith { 0.0 }.toMutableMap()

        val limit = (System.getenv("SCROBBLE_TRAIN_LIMIT") ?: "240000").toInt()
        // Held out by hash of the title, so the split does not depend on the order of the file.
        val rows = examples.take(limit).map { example ->
            example to parser.analyse(input(example)).let { hypotheses ->
                val label = hypotheses.indexOfFirst { Text.fold(it.titleRaw) == Text.fold(baseOf(example.song)) }
                if (hypotheses.size < 2 || label < 0) null else hypotheses to label
            }
        }
        val usable = rows.mapNotNull { (example, data) -> data?.let { example to it } }
        val train = usable.filter { Math.floorMod(it.first.title.hashCode(), 5) != 0 }
        val valid = usable.filter { Math.floorMod(it.first.title.hashCode(), 5) == 0 }
        println("== fitting on ${train.size} rows, held out ${valid.size}")

        fun rank1(candidate: Map<String, Double>, set: List<Pair<Example, Pair<List<Hypothesis>, Int>>>): Double {
            if (set.isEmpty()) return 0.0
            val hits = set.count { (_, data) ->
                val (hypotheses, label) = data
                val best = hypotheses.indices.maxByOrNull { dot(candidate, hypotheses[it].features) } ?: return@count false
                best == label
            }
            return 100.0 * hits / set.size
        }

        val before = rank1(defaults, valid)
        var best = before
        var bestWeights = weights.toMap()
        var bestEpoch = 0
        repeat(EPOCHS) { epoch ->
            train.forEach { (_, data) ->
                val (hypotheses, label) = data
                val scores = hypotheses.map { hook -> dot(weights, hook.features) }
                val probabilities = softmax(scores)
                hypotheses.forEachIndexed { index, hypothesis ->
                    val error = probabilities[index] - if (index == label) 1.0 else 0.0
                    if (error == 0.0) return@forEachIndexed
                    hypothesis.features.forEach { (name, value) ->
                        // Adagrad: the step is scaled by how much this weight has already moved, so a
                        // rare feature is not drowned by a common one.
                        if (name !in weights) return@forEach
                        val gradient = error * value + L2 * weights.getValue(name)
                        step[name] = step.getValue(name) + gradient * gradient
                        weights[name] = weights.getValue(name) -
                            LEARNING_RATE * gradient / (Math.sqrt(step.getValue(name)) + 1e-8)
                    }
                }
            }
            val score = rank1(weights, valid)
            println("   epoch ${epoch + 1}: held-out rank-1 %.2f%%".format(score))
            if (score > best) {
                best = score
                bestWeights = weights.toMap()
                bestEpoch = epoch + 1
            }
        }

        println("== hand-set table: held-out rank-1 %.2f%%".format(before))
        println("   fitted table:   held-out rank-1 %.2f%%  (epoch $bestEpoch)".format(best))
        names.forEach { name ->
            println("   %-24s %7.3f  (was %7.3f)".format(name, bestWeights.getValue(name), defaults.getValue(name)))
        }
        File(out!!).writeText(bestWeights.entries.joinToString("\n") { (name, value) -> "$name\t$value" })
        println("   written to $out")
        // A fitted table that drives everything to one feature is not a fit, it is a collapse.
        org.junit.Assert.assertTrue(
            "the fitted weights should stay in a sane range",
            bestWeights.values.all { it > -12.0 && it < 12.0 },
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

    /** A field of the failure dump: JSON the analysis script can read without guessing the quoting. */
    private fun String.escapeJson(): String = buildString(length + 8) {
        this@escapeJson.forEach { char ->
            when (char) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (char < ' ') append("\\u%04x".format(char.code)) else append(char)
            }
        }
    }

    private companion object {
        const val EPOCHS = 6

        /** Adagrad's base step: large, because the accumulated squared gradient divides it down. */
        const val LEARNING_RATE = 0.5

        const val L2 = 1e-4
    }
}
