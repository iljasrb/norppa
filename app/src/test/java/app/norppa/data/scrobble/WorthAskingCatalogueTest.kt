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

    /**
     * The case that started this: an account called "Golden Eggs" uploading a track with no publisher
     * credit. The reading is confident — the account is the act — but the account name is the weakest
     * witness of how the act spells itself, so one artist-name question is worth spending.
     */
    /**
     * A title that named no act at all. The artist field then holds only the upload's own signature, and
     * the reading's confidence is 1.0 because there was no decision to be unsure about — which every
     * other rule here reads as certainty, so the song-alone question that would have found the act was
     * never asked.
     */
    @Test
    fun `a title that named nobody is worth asking`() {
        assertTrue(
            ScrobbleRules.worthAskingCatalogue(
                isrc = null,
                confidence = 1.0,
                artist = "Some Account",
                namedNobody = true,
            ),
        )
        // Without that flag a confident reading of one act is still final: the flag is about what the
        // artist field holds, not about lowering the bar for every account.
        assertFalse(ScrobbleRules.worthAskingCatalogue(null, 1.0, artist = "Some Account"))
    }

    @Test
    fun `an act that is only the account name is worth one question`() {
        assertTrue(
            ScrobbleRules.actIsOnlyTheAccount(
                artist = "Golden Eggs",
                uploader = "Golden Eggs",
                publisherArtist = null,
            ),
        )
        // Spaces and case are folded, so an account written slightly differently still matches.
        assertTrue(
            ScrobbleRules.actIsOnlyTheAccount(
                artist = "GOLDEN EGGS",
                uploader = "Golden Eggs",
                publisherArtist = "  ",
            ),
        )
    }

    @Test
    fun `an independent witness means the account name is not the question`() {
        // The publisher credits a different name: there is nothing to spell from the account.
        assertFalse(
            ScrobbleRules.actIsOnlyTheAccount(
                artist = "Golden Eggs",
                uploader = "Golden Eggs",
                publisherArtist = "GoldenEggs",
            ),
        )
        // A real act in the title, not the account.
        assertFalse(
            ScrobbleRules.actIsOnlyTheAccount(
                artist = "Golden Eggs",
                uploader = "Some Label",
                publisherArtist = null,
            ),
        )
        assertFalse(ScrobbleRules.actIsOnlyTheAccount("", "", null))
    }

    /**
     * The case that made the fix not work: SoundCloud fills `publisher_metadata.artist` from the
     * uploader, so every upload by "Golden Eggs" carried "Golden Eggs" there. Counting that as an
     * independent witness meant the account's own name was corroborated by the account, the
     * artist-name question was never asked, and the act kept scrobbling as the account spelled it.
     */
    @Test
    fun `a publisher credit that only repeats the account is not a witness`() {
        assertTrue(
            ScrobbleRules.actIsOnlyTheAccount(
                artist = "Golden Eggs",
                uploader = "Golden Eggs",
                publisherArtist = "Golden Eggs",
            ),
        )
        // Case and spacing are folded, so the echo is recognised however it is typed.
        assertTrue(
            ScrobbleRules.actIsOnlyTheAccount(
                artist = "Golden Eggs",
                uploader = "Golden Eggs",
                publisherArtist = "golden  eggs",
            ),
        )
    }
}
