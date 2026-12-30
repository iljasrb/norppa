package app.norppa.data.scrobble.parse

import app.norppa.data.scrobble.ScrobbleRules
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.text.Normalizer
import kotlin.random.Random

/**
 * The fast fold against the slow one.
 *
 * [Text.fold] was four regex passes, an NFD normalise and a split. It is now a single pass over the
 * code points, because it is the function every hypothesis scores with and the parser is asked about
 * a title per card. Rewriting it is only safe if the rewrite is *the same function*, so [reference] is
 * the old pipeline kept verbatim, and this test drags the new one over the inputs where a difference
 * could hide: every code point of the BMP on its own and between two letters, the supplementary
 * planes sampled, the shipped vocabulary, and random strings drawn from the characters that matter.
 */
class FoldEquivalenceTest {

    /** The pipeline as it was before the rewrite. Do not "improve" this: it is the specification. */
    private fun reference(name: String): String {
        val combining = Regex("\\p{Mn}+")
        val nonWord = Regex("[^\\p{L}\\p{N}&]+")
        val separatorChars = Regex("[&×,;+/]")
        val separatorWords = Regex("\\b(?:feat|ft|featuring|vs|b2b)\\b", RegexOption.IGNORE_CASE)
        val stripped = Normalizer.normalize(Text.homoglyphs(name), Normalizer.Form.NFD)
        val plain = combining.replace(stripped, "").lowercase()
        // An "x" joins only between two names, and is a letter of the name everywhere else.
        val joiningX = Regex("(?<=[^\\s&×,;+/]\\s{1,24})x(?=\\s+[^\\s&×,;+/])")
        val joined = joiningX.replace(plain, " ")
        val separated = separatorWords.replace(separatorChars.replace(joined, " "), " ")
        return nonWord.replace(separated, " ").split(' ').filter { it.isNotEmpty() }.joinToString(" ")
    }

    private fun assertSame(input: String) {
        assertEquals("fold of «$input»", reference(input), Text.fold(input))
    }

    /** Every BMP code point alone and inside a word: the marks, the separators, the letterless. */
    @Test
    fun everyBasicPlaneCodePoint() {
        var code = 0
        while (code <= 0xFFFF) {
            if (code !in 0xD800..0xDFFF) {
                val char = code.toChar().toString()
                assertSame(char)
                assertSame("a${char}b")
                assertSame("${char}x$char")
                assertSame("x$char")
            }
            code++
        }
    }

    /** The planes above the BMP, where a code point is two chars and a lenient loop would split it. */
    @Test
    fun supplementaryPlanes() {
        val planes = intArrayOf(
            0x1D400, // mathematical bold A
            0x1F1E6, // regional indicator
            0x1F600, // emoji
            0x10400, // Deseret capital, which does have a lowercase
            0x1D7CE, // mathematical digit
            0x2F800, // CJK compatibility ideograph
        )
        planes.forEach { plane ->
            val text = String(Character.toChars(plane))
            assertSame(text)
            assertSame("a${text}b")
            assertSame("A - $text (Remix)")
        }
    }

    /** The characters the fold has special rules for, in the combinations that test those rules. */
    @Test
    fun theCharactersWithRules() {
        val cases = listOf(
            "Maker & Other", "Maker x Other", "Maker × Other", "Maker, Other", "Maker; Other",
            "Maker / Other", "Maker + Other", "X", "x", "X X", "xXx", "Maker X", "X Maker", "X-Maker", "Maker X & Other", "Maker & X", "a_x_b", "A_X_B",
            "feat. Maker", "featuring Maker", "FEATURING Maker", "Maker feat Maker",
            "a feat b", "feat", "ft", "vs", "b2b", "B2B", "ft.", "ft5", "5ft", "ftward",
            "İstanbul", "İstanbul İI", "ıI", "ſ", "S", "ß", "ẞ", "K", "\u212A",
            "VIENCΛ", "MАKI", "愛乙女★DOLL", "きら☆ぴか", "♡", "♪", "✷",
            "é", "éa", "e\u0301a", "a\u0301", "\u0301", "a\u0301\u0301b",
            "ＡＢＣ", "１２３", "Ⅷ", "½", "①", "NO\u00A0BREAK", "tab\there", "line\nbreak",
            "\u200bzero", "zero\u200b", "soft\u00adhyphen", "\u202Ertl\u202C",
            "   ", "", "-", " - ", "((", "))", "[]", "{}", "【】", "「」",
            "Dr. Donk", "JAY Z", "Jay-Z", "Golden Eggs", "GoldenEggs",
        )
        cases.forEach(::assertSame)
    }

    /** The vocabulary that ships, folded: fifty thousand names, every one of them a real input. */
    @Test
    fun theShippedVocabulary() {
        val model = ScrobbleRules.fromBundled(File("src/main/assets/scrobble_model.json").readText())
        model.knownArtists.forEach(::assertSame)
        model.decorations.forEach(::assertSame)
    }

    /** Random strings over the alphabet that decides the rules, so a rare pair cannot hide. */
    @Test
    fun randomStrings() {
        val alphabet = (
            "aA1_-.,;:+/&×x featuringvsb\t\u0301\u0308İıſß\u212A\u200b\u202E" +
                "éÅøΩЖ愛★♪  ()[]{}【】“”'\""
            ).toCharArray()
        val random = Random(20260101)
        repeat(20_000) {
            val length = random.nextInt(0, 24)
            val text = buildString(length) { repeat(length) { append(alphabet[random.nextInt(alphabet.size)]) } }
            assertSame(text)
        }
    }

    /** Folding a folded name changes nothing: the key is already as plain as it gets. */
    @Test
    fun foldIsIdempotent() {
        val inputs = theCharactersWithRulesInputs() + listOf("Maker x Other", "İstanbul", "a\u0301b")
        inputs.forEach { input ->
            val once = Text.fold(input)
            assertEquals("fold twice of «$input»", once, Text.fold(once))
        }
    }

    private fun theCharactersWithRulesInputs() = listOf(
        "Maker & Other", "feat. Maker", "VIENCΛ", "MАKI", "愛乙女★DOLL", "é", "éa", "a\u0301",
        "Ⅷ", "½", "\u200bzero", "Golden Eggs", "Dr. Donk",
    )
}
