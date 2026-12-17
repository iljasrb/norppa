package app.norppa.data.scrobble.parse

import app.norppa.data.scrobble.ScrobbleRules
import app.norppa.data.scrobble.ScrobbleModel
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
 *
 * Two optional knobs make the run enforceable rather than informational:
 *
 *     SCROBBLE_FLOOR_BOTH=0.982 …  fail the build when both-exact drops below the checked-in baseline
 *     SCROBBLE_ABLATE=1 …          also score the held-out rows with the gold artist names removed
 *                                  from the vocabulary (the honesty column; streams the file twice)
 */
class ScrobbleEvalTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Streams the label rows one at a time. The full MusicBrainz-derived file is 1.4 M rows and
     * hundreds of megabytes, which a test JVM streams fine but does not hold, so there is no cap by
     * default; SCROBBLE_LABEL_LIMIT sets one explicitly, and hitting it is printed rather than silent.
     */
    private fun forEachLabel(
        only: String? = null,
        limit: Int = labelLimit(),
        block: (Example) -> Unit,
    ) {
        val paths = System.getenv("SCROBBLE_LABELS")?.split(',')?.filter { it.isNotBlank() } ?: return
        var count = 0
        for (path in paths.filter { File(it).isFile }) {
            File(path).bufferedReader().use { reader ->
                while (count < limit) {
                    val line = reader.readLine() ?: break
                    if (line.isBlank()) continue
                    val example = runCatching {
                        parseExample(json.parseToJsonElement(line).jsonObject)
                    }.getOrNull() ?: continue
                    if (only != null && example.split != only) continue
                    count++
                    block(example)
                }
            }
            if (count >= limit) break
        }
        if (count >= limit && limit != Int.MAX_VALUE) {
            println("labels: stopped at the explicit $limit-row limit")
        }
    }

    /** The row cap, when one was asked for; the whole file by default. */
    private fun labelLimit(): Int =
        System.getenv("SCROBBLE_LABEL_LIMIT")?.toIntOrNull()?.takeIf { it > 0 } ?: Int.MAX_VALUE

    private fun parseExample(row: JsonObject): Example {
        val input = row["input"]!!.jsonObject
        val gold = row["gold"]!!.jsonObject
        return Example(
            title = input["title"]!!.jsonPrimitive.content,
            uploader = input["uploader"]?.textOrNull(),
            publisher = input["publisher_artist"]?.textOrNull(),
            album = input["album"]?.textOrNull(),
            genre = input["genre"]?.textOrNull(),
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
        val album: String?,
        val genre: String?,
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
        album = example.album,
        genre = example.genre,
    )

    /**
     * The whole engine, on held-out data: artist and title exactly as they would be scrobbled, and the
     * same measurement for the two weaker ways of reading an upload (what the app did before, and what
     * it does with smart scrobbling switched off).
     */
    @Test
    fun `report accuracy on the labelled corpora`() {
        var anyLabels = false
        val model = ScrobbleRules.fromBundled(File("src/main/assets/scrobble_model.json").readText())
        // A fitted table can be measured before it ships: point SCROBBLE_WEIGHTS_IN at the TSV the
        // fitting test wrote and this run scores it on the same held-out rows as the shipped table.
        val parser = TitleParser(model, ScrobbleWeights.of(fittedWeights() ?: model.weights))

        var testCount = 0
        var sawTestSplit = false
        var artistHits = 0
        var artistSetHits = 0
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

        fun measure(example: Example) {
            testCount++
            val parsed = parser.parse(input(example))
            val artistHit = parsed.artist.equals(example.artist, ignoreCase = true)
            // The credit as a set: every act the label names is credited, in any order or join.
            val artistSetHit = Text.credits(parsed.artist.orEmpty()).toSet() == Text.credits(example.artist).toSet()
            // Case-insensitively, like Last.fm: MusicBrainz spells a remix "remix" 43 times for every
            // "Remix", so demanding one casing would measure the corpus, not the parser.
            val titleHit = parsed.title.equals(example.song, ignoreCase = true)
            if (artistHit) artistHits++
            if (artistSetHit) artistSetHits++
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

        // Held-out rows are streamed, never held: the whole 1.4 M-row file fits through here.
        forEachLabel { example ->
            anyLabels = true
            if (example.split == "test") {
                sawTestSplit = true
                measure(example)
            }
        }
        if (testCount == 0) {
            // No test split in the file: score every row, as the old capped run did.
            println("no test split found, scoring every row")
            forEachLabel { example -> anyLabels = true; measure(example) }
        }
        org.junit.Assume.assumeTrue("no SCROBBLE_LABELS, nothing to measure", anyLabels)
        org.junit.Assume.assumeTrue("need at least a hundred held-out labels", testCount >= 100)

        fun percent(part: Int, whole: Int) = if (whole == 0) "—" else "%.1f%%".format(100.0 * part / whole)

        val report = mutableListOf<String>()
        report += "== smart scrobble accuracy ($testCount held-out labels)"
        report += "   artist field exact   ${percent(artistHits, testCount)}"
        report += "   artist credit as a set ${percent(artistSetHits, testCount)}"
        report += "   title exact          ${percent(titleHits, testCount)}"
        report += "   both exact           ${percent(bothHits, testCount)}"
        report += "   -- today, smart off: artist ${percent(rawArtistHits, testCount)}  both ${percent(rawBothHits, testCount)}"
        report += "   per version type:"
        perType.entries.sortedByDescending { it.value[0] }.forEach { (type, counts) ->
            report += "     %-14s %6d  artist %6s  both %6s".format(
                type.ifEmpty { "(none)" }, counts[0], percent(counts[1], counts[0]), percent(counts[2], counts[0]))
        }
        report += "   what is still wrong:"
        errorKinds.entries.sortedByDescending { it.value }.forEach { (kind, count) ->
            report += "     %-22s %6d  %s".format(kind, count, percent(count, testCount))
        }

        // The honesty column, opt-in (SCROBBLE_ABLATE=1) because it streams the label file again.
        // The shipped vocabulary is mined from the same dump with no split filter, so the headline
        // number above is measured with a dictionary that knows the test answers; this column scores
        // the same rows with every gold artist name of the scored split removed from the vocabulary.
        // It is an estimate — names are folded from the gold credit, not re-mined with the split
        // filter — and it is reported, never asserted: the first run establishes its baseline.
        if (System.getenv("SCROBBLE_ABLATE") == "1") {
            val goldNames = mutableSetOf<String>()
            forEachLabel { example ->
                if (!sawTestSplit || example.split == "test") goldNames += Text.fold(example.artist)
            }
            val ablatedModel = ScrobbleModel(
                knownArtists = model.knownArtists - goldNames,
                decorations = model.decorations,
                weights = model.weights,
            )
            val ablatedParser = TitleParser(ablatedModel, ScrobbleWeights.of(fittedWeights() ?: model.weights))
            var ablatedRows = 0
            var ablatedArtist = 0
            var ablatedBoth = 0
            forEachLabel { example ->
                if (sawTestSplit && example.split != "test") return@forEachLabel
                ablatedRows++
                val parsed = ablatedParser.parse(input(example))
                val artistHit = parsed.artist.equals(example.artist, ignoreCase = true)
                if (artistHit) ablatedArtist++
                if (artistHit && parsed.title.equals(example.song, ignoreCase = true)) ablatedBoth++
            }
            report += "   -- ablated vocabulary (${goldNames.size} gold names removed):" +
                " artist ${percent(ablatedArtist, ablatedRows)}  both ${percent(ablatedBoth, ablatedRows)}"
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

        // The no-regression rule, made enforceable: point SCROBBLE_FLOOR_BOTH at the checked-in
        // baseline for the corpus being scored (0.982 for the MusicBrainz file, 0.215 for the
        // silver set) and a regression fails the build instead of printing a lower percentage
        // nobody reads. Unset means no assertion, so ad-hoc runs stay ad-hoc.
        System.getenv("SCROBBLE_FLOOR_BOTH")?.toDoubleOrNull()?.let { floor ->
            val both = bothHits.toDouble() / testCount.coerceAtLeast(1)
            org.junit.Assert.assertTrue(
                "both exact %.4f is below the SCROBBLE_FLOOR_BOTH floor of %.4f".format(both, floor),
                both >= floor,
            )
        }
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
     * Fits the orientation weights by softmax regression over the enumerated hypotheses, against the
     * objective that ships: the reading whose *rendered artist* reproduces the gold credit, compared
     * as a set of acts. Rendering each hypothesis through the ownership rules first is what makes the
     * fit aim at the artist field that goes out instead of at the dash direction that stands in for it.
     *
     * With the hypotheses already enumerated, scoring them is the whole inference, so a linear model is
     * the right size of answer: it learns how much each piece of evidence is worth relative to the
     * others, which is exactly what the hand-set table guesses. The feature map carries raw indicator
     * values, so the fitted numbers are shippable coefficients, not ratios.
     *
     * The file is streamed, never held: every fifth title by hash is held out (a measurement, not a
     * memory — the snapshot that wins on the held-out rows is the one that would ship), and the rest
     * train online in one pass. Every feature gets its own decaying step (Adagrad), because one weight
     * is set by hundreds of thousands of rows and another by a few hundred, and a single learning rate
     * makes the rare ones thrash. The hand-set table is scored beside the fit.
     */
    @Test
    fun `fit the orientation weights`() {
        val out = System.getenv("SCROBBLE_WEIGHTS_OUT")
        val configured = System.getenv("SCROBBLE_LABELS")?.isNotBlank() == true
        org.junit.Assume.assumeTrue(
            "no SCROBBLE_LABELS/SCROBBLE_WEIGHTS_OUT, nothing to fit",
            configured && !out.isNullOrBlank(),
        )
        val model = ScrobbleRules.fromBundled(File("src/main/assets/scrobble_model.json").readText())
        val parser = TitleParser(model)
        val defaults = ScrobbleWeights.DEFAULT.asMap()
        val names = defaults.keys.toList()
        var weights = defaults.toMutableMap()
        val step = names.associateWith { 0.0 }.toMutableMap()

        // No limit by default: the full 1.4 M-row label file streams through here. SCROBBLE_TRAIN_LIMIT
        // caps it explicitly, and the held-out fifth is capped by SCROBBLE_VALID_LIMIT.
        val trainLimit = System.getenv("SCROBBLE_TRAIN_LIMIT")?.toIntOrNull()?.takeIf { it > 0 } ?: Int.MAX_VALUE
        val validCap = System.getenv("SCROBBLE_VALID_LIMIT")?.toIntOrNull()?.takeIf { it > 0 } ?: 20_000

        // The held-out set, kept compact: only the feature maps and the label, capped. Held out by hash
        // of the title, so the split does not depend on the order of the file.
        val valid = mutableListOf<Pair<List<Map<String, Double>>, Int>>()
        var trainSeen = 0
        var labelled = 0
        var bestScore = -1.0
        var bestWeights = defaults.toMap()
        var bestAt = 0

        fun labelOf(example: Example, pairs: List<Pair<Hypothesis, ParseResult>>): Int {
            // The shipped objective: the reading whose rendered artist credit, as a set, equals the
            // gold credit. Order and join are not evidence.
            val gold = Text.credits(example.artist).toSet()
            return pairs.indexOfFirst { (_, result) -> Text.credits(result.artist.orEmpty()).toSet() == gold }
        }

        fun rank1(candidate: Map<String, Double>): Double {
            if (valid.isEmpty()) return 0.0
            val hits = valid.count { (features, label) ->
                val best = features.indices.maxByOrNull { dot(candidate, features[it]) } ?: return@count false
                best == label
            }
            return 100.0 * hits / valid.size
        }

        // One streaming pass over the training rows: every fifth title by hash goes to the held-out
        // set, the rest train online (Adagrad), and the held-out rank-1 is checked every EVAL_EVERY
        // rows so the snapshot that wins on held-out data is the one that is kept.
        forEachLabel(only = "train", limit = trainLimit) { example ->
            val pairs = parser.analyseWithResults(input(example))
            if (pairs.size < 2) return@forEachLabel
            val label = labelOf(example, pairs)
            if (label < 0) return@forEachLabel
            labelled++
            if (Math.floorMod(example.title.hashCode(), 5) == 0) {
                if (valid.size < validCap) valid += pairs.map { it.first.features } to label
                return@forEachLabel
            }
            trainSeen++
            val scores = pairs.map { dot(weights, it.first.features) }
            val probabilities = softmax(scores)
            pairs.forEachIndexed { index, pair ->
                val error = probabilities[index] - if (index == label) 1.0 else 0.0
                if (error == 0.0) return@forEachIndexed
                pair.first.features.forEach { (name, value) ->
                    // Adagrad: the step is scaled by how much this weight has already moved, so a
                    // rare feature is not drowned by a common one.
                    if (name !in weights) return@forEach
                    val gradient = error * value + L2 * weights.getValue(name)
                    step[name] = step.getValue(name) + gradient * gradient
                    weights[name] = weights.getValue(name) -
                        LEARNING_RATE * gradient / (Math.sqrt(step.getValue(name)) + 1e-8)
                }
            }
            if (trainSeen % EVAL_EVERY == 0) {
                val score = rank1(weights)
                println("   after $trainSeen rows: held-out rank-1 %.2f%%".format(score))
                if (score > bestScore) {
                    bestScore = score
                    bestWeights = weights.toMap()
                    bestAt = trainSeen
                }
            }
        }
        org.junit.Assume.assumeTrue("no labelled training rows", labelled > 0)
        println("== fitted on $trainSeen rows (labelled $labelled), held out ${valid.size}")
        run {
            val score = rank1(weights)
            println("   after all $trainSeen rows: held-out rank-1 %.2f%%".format(score))
            if (score > bestScore) {
                bestScore = score
                bestWeights = weights.toMap()
                bestAt = trainSeen
            }
        }

        val before = rank1(defaults)
        if (before >= bestScore) {
            bestScore = before
            bestWeights = defaults.toMap()
            bestAt = 0
        }
        val best = bestScore
        println("== hand-set table: held-out rank-1 %.2f%%".format(before))
        println("   fitted table:   held-out rank-1 %.2f%%  (after $bestAt rows)".format(best))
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
        /** Held-out rank-1 is checked every this many training rows, so the best snapshot is kept. */
        const val EVAL_EVERY = 25_000

        /** Adagrad's base step: large, because the accumulated squared gradient divides it down. */
        const val LEARNING_RATE = 0.5

        const val L2 = 1e-4
    }
}
