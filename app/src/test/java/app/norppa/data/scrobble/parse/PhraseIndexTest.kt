package app.norppa.data.scrobble.parse

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

/**
 * The phrase automaton against the scan it replaced.
 *
 * [PhraseIndex] finds every spelling of the version lexicon in one pass. It replaced a loop that asked
 * each spelling in turn whether it was in the text, and it has to return exactly what that loop did —
 * same offsets, same whole-word rule, same case folding — or a version bracket starts reading
 * differently and the parsed artist changes with it. [naive] is that loop, kept here as the definition.
 */
class PhraseIndexTest {

    private val heads = PhraseIndex(VersionLexicon.headPhrases)
    private val canonicals = PhraseIndex(VersionLexicon.canonicalPhrases)

    /** Every whole-word, case-insensitive occurrence of [phrase] in [text]. */
    private fun naive(text: String, phrase: String): List<Int> {
        if (phrase.isEmpty() || phrase.length > text.length) return emptyList()
        val found = mutableListOf<Int>()
        for (at in 0..text.length - phrase.length) {
            if (!text.regionMatches(at, phrase, 0, phrase.length, ignoreCase = true)) continue
            val before = text.getOrNull(at - 1)
            val after = text.getOrNull(at + phrase.length)
            if ((before == null || !before.isLetterOrDigit()) && (after == null || !after.isLetterOrDigit())) {
                found += at
            }
        }
        return found
    }

    private fun expected(text: String, phrases: List<String>): List<Pair<String, Int>> =
        phrases.flatMap { phrase -> naive(text, phrase).map { phrase to it } }
            .sortedWith(compareBy({ phrases.indexOf(it.first) }, { it.second }))

    private fun actual(text: String, index: PhraseIndex, phrases: List<String>): List<Pair<String, Int>> {
        val found = mutableListOf<Pair<String, Int>>()
        index.forEachMatch(text) { pattern, at -> found += phrases[pattern] to at }
        return found.sortedWith(compareBy({ phrases.indexOf(it.first) }, { it.second }))
    }

    private fun assertAgrees(text: String) {
        assertEquals("heads of «$text»", expected(text, VersionLexicon.headPhrases), actual(text, heads, VersionLexicon.headPhrases))
        assertEquals(
            "canonical words of «$text»",
            expected(text, VersionLexicon.canonicalPhrases),
            actual(text, canonicals, VersionLexicon.canonicalPhrases),
        )
    }

    @Test
    fun everySpellingOnItsOwn() {
        VersionLexicon.headPhrases.forEach { assertAgrees(it) }
        VersionLexicon.canonicalPhrases.forEach { assertAgrees(it) }
    }

    /** The shapes a bracket actually has, including the ones where two phrases overlap. */
    @Test
    fun theBracketsTitlesCarry() {
        listOf(
            "John Anno Remix", "John Anno Remix / RVNS Edit", "Extended 16:9 Ratio Club Mix",
            "Original Mix", "VIP Mix", "vip mix", "a cappella", "A Cappella Version",
            "Sped Up Version", "slowed + reverb", "Remixed by Maker", "Bootleg", "Bootleg Mix",
            "Mash Up", "mash-up", "Club Edit", "radio edit (clean)", "Remastered 2011",
            "RMX", "Rmx", "rmxd", "r3mix", "EDIT", "Edit.", "edt", "Extended", "ext",
            "Inst. Mix", "Orig", "ver. Radio Edit", "credits", "credit", "credited",
            "unmastered", "mastered", "mixed by Maker", "prod. by Maker", "MIXDOWN", "mixdown",
            "Extended Mix (Extended Mix)", "remixremix", "x remix x", "\u0130stanbul Remix",
            "Remix\u0301", "re-mix", "re-mixed", "Slow\u00A0Reverb", "Slowed & Reverb",
            "", " ", "()", "[]", "🎵 Remix 🎵",
        ).forEach(::assertAgrees)
    }

    @Test
    fun randomBrackets() {
        val alphabet = "abcdefghijklmnopqrstuvwxyz RMXrmx0123456789-+/&(),.[]×İ\u0301\u0308ſ"
        val random = Random(20261205)
        repeat(20_000) {
            val length = random.nextInt(0, 32)
            val text = buildString(length) { repeat(length) { append(alphabet[random.nextInt(alphabet.length)]) } }
            assertAgrees(text)
        }
    }

    /** Random text built out of the lexicon's own words: the overlapping-match cases. */
    @Test
    fun randomTextFromTheLexicon() {
        val pieces = VersionLexicon.headPhrases + listOf(" ", " / ", " - ", "(", ")", " by ", "9", "x")
        val random = Random(99)
        repeat(5_000) {
            val count = random.nextInt(1, 6)
            val text = (1..count).joinToString("") { pieces[random.nextInt(pieces.size)] }
            assertAgrees(text)
        }
    }
}
