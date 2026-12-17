package app.norppa.data.scrobble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What an alias match is allowed to mean.
 *
 * MusicBrainz files several kinds of alias under an act, and they are not equal evidence: an
 * "Artist name" alias is another real name of the act, while a "Search hint" is a misspelling the
 * catalogue redirects ("Led Zepplin" → Led Zeppelin). Only the first may bless a written form as
 * canonical; a hint says the act exists and how it is spelled, nothing about the typo that found it.
 */
class MusicBrainzAliasTest {

    private val nameAlias = MbAlias(name = "Led Zeppelin", type = "Artist name")
    private val legalAlias = MbAlias(name = "Led Zeppelin", type = "Legal name")
    private val hintAlias = MbAlias(name = "Led Zepplin", type = "Search hint")
    private val untypedAlias = MbAlias(name = "Led Zeppelin")

    @Test
    fun `the primary name is always an exact match`() {
        assertTrue(exactNameMatch("Led Zeppelin", "led zeppelin", emptyList()))
        assertFalse(exactNameMatch("Led Zeppelin", "Led Zepplin", emptyList()))
    }

    @Test
    fun `a real-name alias confers exactness`() {
        assertTrue(exactNameMatch("Led Zeppelin", "Led Zeppelin", listOf(nameAlias)))
        assertTrue(exactNameMatch("Led Zeppelin", "Led Zeppelin", listOf(legalAlias)))
        // Untyped aliases keep the old behaviour: far more often a real name than a hint.
        assertTrue(exactNameMatch("Led Zeppelin", "Led Zeppelin", listOf(untypedAlias)))
    }

    @Test
    fun `a search-hint alias never confers exactness`() {
        assertFalse(exactNameMatch("Led Zeppelin", "Led Zepplin", listOf(hintAlias)))
        assertTrue(searchHintMatch("Led Zepplin", listOf(hintAlias)))
        // …and a hint for a different spelling matches nothing at all.
        assertFalse(searchHintMatch("Led Zeppelin", listOf(hintAlias)))
    }

    @Test
    fun `a hint match is still reported as a match, just not an exact one`() {
        // The caller falls back to the hint match so the act's existence and canonical spelling
        // survive; only the exactness claim is withheld.
        val aliases = listOf(hintAlias)
        assertFalse(exactNameMatch("Led Zeppelin", "Led Zepplin", aliases))
        assertTrue(searchHintMatch("Led Zepplin", aliases))
    }

    @Test
    fun `the hint test is case-insensitive about the type word`() {
        assertFalse(exactNameMatch("Act", "Actt", listOf(MbAlias(name = "Actt", type = "SEARCH HINT"))))
    }
}
