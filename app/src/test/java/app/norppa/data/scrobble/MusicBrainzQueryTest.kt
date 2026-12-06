package app.norppa.data.scrobble

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The artist-name question, as it goes to the catalogue.
 *
 * The case these pin is the one that had no answer at all: MusicBrainz matches a quoted name as a
 * phrase, so `artist:"Golden Eggs"` returns nothing for an act it files as "GoldenEggs". A question
 * that cannot be answered teaches nothing, however many times it is asked.
 */
class MusicBrainzQueryTest {

    @Test
    fun `the same name with its spaces closed is asked in the same query`() {
        assertEquals(
            "artist:\"Golden Eggs\" OR alias:\"Golden Eggs\" OR " +
                "artist:\"GoldenEggs\" OR alias:\"GoldenEggs\"",
            artistQuery("Golden Eggs"),
        )
    }

    @Test
    fun `a name with no space asks one spelling, not the same one twice`() {
        assertEquals(listOf("GoldenEggs"), askedSpellings("GoldenEggs"))
        assertEquals("artist:\"GoldenEggs\" OR alias:\"GoldenEggs\"", artistQuery("GoldenEggs"))
    }

    @Test
    fun `a three word name closes every space`() {
        assertEquals(listOf("A B C", "ABC"), askedSpellings("A B C"))
        // A name that is only whitespace is asked as it is; there is nothing to close up.
        assertEquals(listOf("   "), askedSpellings("   "))
    }

    @Test
    fun `Lucene's own syntax is escaped in every spelling`() {
        assertEquals("artist:\"Jay\\-Z\" OR alias:\"Jay\\-Z\"", artistQuery("Jay-Z"))
        // A slash is part of a name, not a joiner, and it left the spelling list alone.
        assertEquals(listOf("AC/DC"), askedSpellings("AC/DC"))
    }
}
