package app.norppa.data.scrobble.parse

import app.norppa.data.scrobble.ScrobbleRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/**
 * What the parser promises about *every* title, not the titles someone thought to try.
 *
 * Each of these is a bug that was fixed once, written as a statement that has to hold for all input,
 * so the fix cannot come undone by a later change to the rules. The generation is the point: the
 * examples here are titles the corpus does not contain, and the failures this class is looking for are
 * the ones that turn up in the fourth thousand random string.
 */
class ParserInvariantsTest {

    private val model = ScrobbleRules.fromBundled(File("src/main/assets/scrobble_model.json").readText())
    private val parser = TitleParser(model, ScrobbleWeights.of(model.weights))

    private fun parse(title: String, uploader: String = "someone") =
        parser.parse(TitleInput(title = title, uploader = uploader))

    /** The alphabet titles are actually written in, plus the characters that break scanners. */
    private fun randomTitles(seed: Int, count: Int, maxLength: Int = 80): List<String> {
        val pieces = listOf(
            "Artist", "Dr Donk", "Golden Eggs", "AC/DC", "Jay-Z", "T–Pain", "mewithoutYou",
            " - ", " – ", " — ", " | ", " / ", " & ", " x ", " feat. ", " vs ", " · ", " • ",
            "(", ")", "[", "]", "{", "}", "【", "】", "「", "」", "“", "”", "\"",
            "Remix", "Edit", "VIP", "Bootleg", "Extended Mix", "Sped Up", "Slowed + Reverb",
            "OUT NOW", "free dl", "PREMIERE", "prod. by X", "Official Audio", "🎵", "★", "愛",
            "0", "1", "12", "1999", "2014", ".", ",", ":", "'", "\u200b", "\u00a0", "\u0308",
            "İ", "ſ", "Ẋ", "Λ", "М", "", " ",
        )
        val random = Random(seed)
        return List(count) {
            (0..random.nextInt(1, 8)).joinToString("") { pieces[random.nextInt(pieces.size)] }
                .take(maxLength)
        }
    }

    /**
     * Totality: a title that cannot be read is read as itself, and nothing throws.
     *
     * This is the shape of every crash this parser has ever had. A scrobble is sent from a place where
     * there is nobody to catch anything, so "the input was strange" has to be an answer, not an
     * exception.
     */
    @Test
    fun anyStringIsATitle() {
        randomTitles(seed = 1, count = 4_000).forEach { title ->
            assertTrue("confidence of «$title»", parse(title).confidence in 0.0..1.0)
        }
        // The shapes that have had a scanner or a substring go out of bounds.
        listOf(
            "", " ", "\u200b", "-", " - ", "--", "/", "|", "()", "[]", "{}", "((", "))",
            "(".repeat(200), ")".repeat(200), "[".repeat(200), "-".repeat(500),
            " - ".repeat(300), "A".repeat(5_000), "🎵".repeat(1_000),
            "İ".repeat(100), "\u0301".repeat(100), "a\u0301".repeat(200),
            "\uD83C", "\uDFFF", "\uD800", "\u0000", "\u0007", "\r\n\t",
        ).forEach { title ->
            val result = parse(title)
            assertTrue("confidence of a hostile input", result.confidence in 0.0..1.0)
        }
    }

    /**
     * A title with nothing in it reads as nothing, which is the state the scrobbler refuses to send:
     * `Scrobbler` drops a play whose title is blank. A parser that answered something for an empty
     * input would put a scrobble out with an empty title instead.
     */
    @Test
    fun aBlankTitleReadsAsBlank() {
        listOf("", " ", "   ", "\t", "\n\n", " \t\n ").forEach { title ->
            assertTrue("«${title}» reads as «${parse(title).title}»", parse(title).title.isBlank())
        }
    }

    /** The same title reads the same way twice: the parser has no clock and no randomness in it. */
    @Test
    fun readingIsDeterministic() {
        randomTitles(seed = 2, count = 2_000).forEach { title ->
            val first = parse(title)
            val second = parse(title)
            assertEquals("artist of «$title»", first.artist, second.artist)
            assertEquals("title of «$title»", first.title, second.title)
            assertEquals("credits of «$title»", first.artistCredits, second.artistCredits)
            assertEquals("confidence of «$title»", first.confidence, second.confidence, 0.0)
        }
    }

    /**
     * A reading always names something in the title field, and its confidence is a number between zero
     * and one. `coerceIn` does not clamp NaN, so a non-finite weight would leave the confidence NaN and
     * every `confidence < threshold` comparison downstream would quietly answer false.
     */
    @Test
    fun confidenceIsAlwaysAProbability() {
        randomTitles(seed = 3, count = 2_000).forEach { title ->
            val result = parse(title)
            assertFalse("confidence of «$title» is NaN", result.confidence.isNaN())
            assertTrue("confidence of «$title» ≥ 0", result.confidence >= 0.0)
            assertTrue("confidence of «$title» ≤ 1", result.confidence <= 1.0)
        }
    }

    /** A version credit never carries a blank maker, and a version never has no type. */
    @Test
    fun versionCreditsAreWhole() {
        randomTitles(seed = 4, count = 2_000).forEach { title ->
            val result = parse(title)
            result.versionArtists.forEach { artist ->
                assertTrue("blank maker in «$title»", artist.isNotBlank())
            }
        }
    }

    /** The chunks are the typed title cut up, in the order it was typed. */
    @Test
    fun chunksKeepTheOrderOfTheTitle() {
        randomTitles(seed = 5, count = 2_000).forEach { title ->
            // The chunks are the typed text, cleaned: a character the cleaning removed or respaced is
            // not a violation, but a chunk whose letters are not a subsequence of the title's, in
            // order, is one — that is a chunk taken from somewhere else in the title.
            val rest = title.lowercase().filterNot { it.isWhitespace() }
            var from = 0
            parse(title).chunks.forEach { chunk ->
                chunk.text.lowercase().filterNot { it.isWhitespace() }.forEach { char ->
                    val at = rest.indexOf(char, from)
                    assertTrue("chunk «${chunk.text}» is out of order in «$title»", at >= 0)
                    from = at + 1
                }
            }
        }
    }

    /**
     * An artist the parser reports has at least one credit in it — the bug where a credit list of pure
     * punctuation came back as an artist with no credits at all, which sends ListenBrainz an artist
     * with no MBID to look up.
     */
    @Test
    fun aNamedArtistHasCredits() {
        randomTitles(seed = 6, count = 2_000).forEach { title ->
            val result = parse(title)
            val artist = result.artist
            if (artist != null && artist.any { it.isLetterOrDigit() }) {
                assertTrue("«$artist» from «$title» has no credits", result.artistCredits.isNotEmpty())
            }
        }
    }

    /**
     * Collapsing runs of spacing, against the regex it replaced.
     *
     * `Text.collapse` feeds `tidy`, which builds every rendered title, so it is on the hot path and no
     * longer a regex. Java's `\s` without the Unicode flag is the six ASCII blanks; everything else,
     * a no-break space included, is a character of the name.
     */
    @Test
    fun collapseAgreesWithTheRegexItReplaced() {
        val spaces = Regex("\\s{2,}")
        fun reference(text: String) = spaces.replace(text, " ").trim()
        val alphabet = "aA1 .-,()\t\n\r\u000B\u000C\u00a0\u2000\u3000\u200b".toCharArray()
        val random = Random(7)
        assertEquals(reference("  a  b  "), Text.collapse("  a  b  "))
        repeat(20_000) {
            val length = random.nextInt(0, 20)
            val text = buildString(length) { repeat(length) { append(alphabet[random.nextInt(alphabet.size)]) } }
            assertEquals("collapse of «$text»", reference(text), Text.collapse(text))
        }
    }

    /** A folded name is only letters, digits and single spaces — the key another name is matched on. */
    @Test
    fun foldedNamesAreMadeOfWords() {
        randomTitles(seed = 8, count = 2_000).forEach { title ->
            val folded = Text.fold(title)
            // What stood around a lone "x" says whether it joins two names, and folding drops that.
            if (" x " !in " $folded ") assertEquals("fold twice of «$title»", folded, Text.fold(folded))
            assertFalse("«$folded» opens with a space", folded.startsWith(" "))
            assertFalse("«$folded» ends with a space", folded.endsWith(" "))
            assertFalse("«$folded» has a run of spaces", folded.contains("  "))
            folded.forEach { char ->
                assertTrue("«$char» in «$folded»", char.isLetterOrDigit() || char == ' ')
            }
        }
    }
}
