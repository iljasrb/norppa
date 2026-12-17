package app.norppa.data.scrobble

import app.norppa.data.scrobble.parse.ScrobbleWeights
import app.norppa.data.scrobble.parse.TitleInput
import app.norppa.data.scrobble.parse.TitleParser
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * The parser scored against the publisher credit of real uploads, for a regression check that does not
 * need the MusicBrainz label dump.
 *
 * The dump is one line per upload, tab separated: `title`, `uploader`, `publisher artist`. The app's own
 * corpus already holds one — `scrobble`/`learn_sample` in the local database:
 *
 * ```
 * adb shell run-as app.norppa.debug sqlite3 -separator $'\t' databases/norppa.db \
 *     'select title, uploader, artist from learn_sample where artist != "";' > /tmp/real.tsv
 * SCROBBLE_REAL=/tmp/real.tsv ./gradlew :app:testDebugUnitTest --tests '*RealTitlesEvalTest*'
 * ```
 *
 * What it counts, and what it deliberately does not:
 *
 * - **exact** — the acts we credit are the acts the label names. Order, spacing, punctuation and the
 *   way several acts are joined are not evidence, so they are folded away; "A x B" and "B & A" agree.
 * - **every act present** — every act the label names is in our credit. This is the number that matters
 *   for a scrobble: a dropped act lands the play on the wrong page, while an act the label left out
 *   (the publisher field often names only the first) is not a miss.
 * - **no extra act** — the precision direction the older columns never measured: nothing we credit is
 *   absent from the label. A parser that credits every name in the title used to score 100% "present".
 * - **no-leak columns** — the same two metrics with the publisher credit *withheld* from the parser's
 *   input. The fed columns score a parser that was handed the answer as a feature; the no-leak columns
 *   are the honest estimate of what the parser reads from the title alone.
 * - **dropped** — the label named an act we did not credit. The list of these, with the title, is the
 *   part worth reading: each one is a case to fix, not a percentage to move.
 *
 * It skips itself loudly when SCROBBLE_REAL is unset (a skipped test, not a green one that measured
 * nothing), so a normal build stays offline and hermetic.
 */
class RealTitlesEvalTest {

    @Test
    fun scoresTheParserAgainstRealPublisherCredits() {
        val path = System.getenv("SCROBBLE_REAL")
        org.junit.Assume.assumeTrue("no SCROBBLE_REAL, nothing to measure", !path.isNullOrBlank())
        val dump = File(path!!)
        org.junit.Assume.assumeTrue("SCROBBLE_REAL does not point at a file: $path", dump.isFile)
        val model = ScrobbleRules.fromBundled(File("src/main/assets/scrobble_model.json").readText())
        // A fitted table on disk (SCROBBLE_WEIGHTS_IN) or in the artifact is scored, not ignored.
        val parser = TitleParser(model, ScrobbleWeights.of(fittedWeights() ?: model.weights))

        var rows = 0
        var exact = 0
        var present = 0
        var precise = 0
        var leakFreeExact = 0
        var leakFreePresent = 0
        val misses = mutableListOf<String>()
        dump.forEachLine { line ->
            val parts = line.split('\t')
            if (parts.size < 3 || parts[2].isBlank()) return@forEachLine
            val (title, uploader, label) = Triple(parts[0], parts[1], parts[2])
            val acts = actsOf(label)
            if (acts.isEmpty()) return@forEachLine
            rows++
            // As the app runs it: the publisher credit is a real input when the upload carries one.
            val parsed = parser.parse(TitleInput(title, uploader, label))
            val credited = actsOf(parsed.artist?.takeIf { it.isNotBlank() } ?: uploader)
            if (credited == acts) exact++
            if (acts.all { it in credited }) present++ else misses += "$title  →  ${parsed.artist}"
            if (credited.isNotEmpty() && credited.all { it in acts }) precise++
            // The same row with the answer withheld: what the title alone is worth.
            val leakFree = parser.parse(TitleInput(title, uploader, null))
            val leakFreeCredited = actsOf(leakFree.artist?.takeIf { it.isNotBlank() } ?: uploader)
            if (leakFreeCredited == acts) leakFreeExact++
            if (acts.all { it in leakFreeCredited }) leakFreePresent++
        }
        org.junit.Assume.assumeTrue("the dump had no usable rows", rows > 0)
        // Gradle swallows a test's stdout, so the report is written beside the dump it scored.
        File("$path.report.txt").writeText(
            buildString {
                appendLine(
                    "real titles: $rows · exact ${percent(exact, rows)}" +
                        " · every act present ${percent(present, rows)}" +
                        " · no extra act ${percent(precise, rows)}" +
                        " · ${rows - present} with an act dropped",
                )
                appendLine(
                    "no-leak (publisher withheld): exact ${percent(leakFreeExact, rows)}" +
                        " · every act present ${percent(leakFreePresent, rows)}",
                )
                misses.sorted().forEach { appendLine("dropped: $it") }
            },
        )
    }

    /**
     * The acts a credit names, folded to what is comparable: "Panda Eyes x Teminite", "Panda Eyes,
     * Teminite" and "Teminite & Panda Eyes" are one answer written three ways.
     */
    private fun actsOf(credit: String?): Set<String> {
        if (credit.isNullOrBlank()) return emptySet()
        val withoutFeatures = credit.replace(FEATURED, "")
        val split = withoutFeatures.replace(',', '&').replace(JOINER, "&")
        return split.split('&')
            .map { it.lowercase(Locale.ROOT).filter { char -> char.isLetterOrDigit() || char == '&' } }
            .filter { it.isNotEmpty() }
            .toCollection(linkedSetOf())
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

    private fun percent(part: Int, whole: Int) =
        "%d/%d (%.0f%%)".format(part, whole, part * 100.0 / whole)

    private companion object {
        val FEATURED = Regex("\\b(?:feat|ft|featuring)\\.?\\s+.*$", RegexOption.IGNORE_CASE)
        val JOINER = Regex("\\s+(?:x|×|vs\\.?|\\+|/|and)\\s*", RegexOption.IGNORE_CASE)
    }
}
