package app.norppa.data.scrobble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When the catalogue is worth a request.
 *
 * The ISRC case is the one that regressed: a release-bearing upload was read confidently, no lookup
 * was made, and the scrobble went out without a recording MBID — so ListenBrainz had nothing to map
 * the play to, and the artist credit stayed one unparsed string.
 */
class WorthAskingCatalogueTest {

    @Test
    fun `an isrc is worth asking even when the reading is sure`() {
        assertTrue(
            ScrobbleRules.worthAskingCatalogue(
                isrc = "QZS662506812",
                confidence = 0.99,
                artist = "Menniel & Oxytocin",
            ),
        )
    }

    @Test
    fun `a thin reading is worth asking`() {
        assertTrue(ScrobbleRules.worthAskingCatalogue(null, 0.6, artist = "Some Act"))
    }

    @Test
    fun `a confident reading of one act is taken as final`() {
        assertFalse(ScrobbleRules.worthAskingCatalogue(null, 0.95, artist = "Some Act"))
        assertFalse(ScrobbleRules.worthAskingCatalogue(null, 0.95, artist = ""))
        assertFalse(ScrobbleRules.worthAskingCatalogue(isrc = null, confidence = 0.95, artist = "  "))
    }

    @Test
    fun `a credit list is worth asking whoever it credits`() {
        assertTrue(
            ScrobbleRules.worthAskingCatalogue(
                isrc = null,
                confidence = 0.95,
                artist = "DJ Distortion X Mc Raw X Bass D X King Matthew",
            ),
        )
        // A single name that merely starts with the letter is not a list.
        assertFalse(ScrobbleRules.worthAskingCatalogue(null, 0.95, artist = "Xzibit"))
    }
}
