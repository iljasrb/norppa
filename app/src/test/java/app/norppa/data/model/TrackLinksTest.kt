package app.norppa.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The share button hands over whatever this returns, so it has to be the page the API states and
 * nothing invented, and it has to answer null — not an empty extra — when there is no page at all.
 */
class TrackLinksTest {

    @Test
    fun returnsThePageTheApiStates() {
        val track = Track(id = 42L, title = "Rain", permalink_url = "https://soundcloud.com/artist/rain")
        assertEquals("https://soundcloud.com/artist/rain", TrackLinks.permalink(track))
    }

    /** Nothing shares well with a trailing newline in it. */
    @Test
    fun trimsSurroundingWhitespace() {
        val track = Track(id = 42L, permalink_url = "  https://soundcloud.com/artist/rain \n")
        assertEquals("https://soundcloud.com/artist/rain", TrackLinks.permalink(track))
    }

    /** A download queued by an older build comes back without the field, and blank is as good as absent. */
    @Test
    fun hasNothingToShareWithoutAPage() {
        assertNull(TrackLinks.permalink(Track(id = 7L, title = "Sitting on the disk")))
        assertNull(TrackLinks.permalink(Track(id = 7L, permalink_url = "")))
        assertNull(TrackLinks.permalink(Track(id = 7L, permalink_url = "   ")))
    }

    /** The numeric id alone is not an address: the slug belongs to the artist, not the track. */
    @Test
    fun doesNotInventAPageFromTheId() {
        assertNull(TrackLinks.permalink(Track(id = 123456789L, title = "Rain")))
    }
}
