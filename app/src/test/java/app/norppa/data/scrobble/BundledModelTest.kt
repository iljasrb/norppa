package app.norppa.data.scrobble

import app.norppa.data.scrobble.parse.TitleInput
import app.norppa.data.scrobble.parse.TitleParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The shipped model has to load, and it has to still decide the cases it was built for. Cheap, and the
 * only thing in the build that would catch a broken or stale `assets/scrobble_model.json`.
 */
class BundledModelTest {

    private val text = File("src/main/assets/scrobble_model.json").readText()
    private val model = ScrobbleRules.fromBundled(text)
    private val parser = TitleParser(model)

    @Test
    fun loadsTheTablesItShips() {
        assertTrue("no artist vocabulary", model.knownArtists.size > 300)
        assertTrue("no uploader habits", model.uploaderArtists.size > 100)
        assertTrue("no promo lexicon", model.noisePhrases.isNotEmpty())
        assertTrue("no dash habits", model.dashCreditUploaders.isNotEmpty())
        assertTrue("no credit vocabulary", model.knownCredits.isNotEmpty())
    }

    /** A model that cannot be read is an empty model, never a crash on the first scrobble. */
    @Test
    fun anUnreadableModelIsEmpty() {
        assertTrue(ScrobbleRules.fromBundled("{ not json").knownArtists.isEmpty())
        assertTrue(ScrobbleRules.fromBundled("""{"version":1,"unknownFutureKey":true}""").knownArtists.isEmpty())
    }

    /** Every name the model carries is folded, so a lookup can never miss on case or punctuation. */
    @Test
    fun theVocabularyIsFolded() {
        val sample = model.knownArtists.take(200)
        sample.forEach { name ->
            assertEquals(name, ScrobbleRules.fold(name))
        }
    }

    /**
     * What the vocabulary is for: the parser can tell an act from a song because the likes have seen
     * the name before. Without the model the same title has no evidence either way.
     */
    @Test
    fun aKnownActBeatsAnUnknownOne() {
        val known = model.knownArtists.firstOrNull { it.length in 4..12 && it.none(Char::isDigit) }
        assertTrue("the model has to carry at least one plain name", known != null)
        val display = model.knownCredits.firstOrNull { ScrobbleRules.fold(it) == known }
            ?: model.knownArtists.first { it == known }
        val withModel = parser.parse(TitleInput("Late Night Drive - $display", "somechannel"))
        val withoutModel = TitleParser(ScrobbleModel()).parse(TitleInput("Late Night Drive - $display", "somechannel"))
        assertTrue(
            "the known name has to be read as the act: $withModel",
            withModel.artist?.let { ScrobbleRules.fold(it) } == known,
        )
        assertEquals("the other side is the song", "Late Night Drive", withModel.title)
        // The empty model has nothing to go on, so it falls back to the left-hand convention.
        assertTrue(withoutModel.title.isNotBlank())
    }

    /** A remix credit names the remixer; the scrobble wants the original act, remixer in the title. */
    @Test
    fun keepsTheOriginalArtistForARemix() {
        val parsed = parser.parse(TitleInput("USAO - Phalanx(N4Gi EDIT)", "N4Gi"))
        assertEquals("USAO", parsed.artist)
        assertEquals("Phalanx (N4Gi Edit)", parsed.title)
    }

    /** A bootleg belongs to whoever made it, with the original left in the title. */
    @Test
    fun keepsTheUploaderForABootleg() {
        val parsed = parser.parse(TitleInput("Missy X - Feel Me (GoldenEggs Bootleg)", "Golden Eggs"))
        assertEquals("GoldenEggs", parsed.artist)
        assertTrue(parsed.title.contains("Feel Me"))
        assertTrue(parsed.title.contains("GoldenEggs"))
    }

    /**
     * A container word at the end of a credit is not always a container: "DJ Promo" is a name, and
     * cutting it to "DJ" scrobbles the track to a different artist altogether.
     */
    @Test
    fun keepsANameThatEndsInAContainerWord() {
        val djPromo = parser.parse(TitleInput("DJ Promo - Shut Up!", "Early Hardcore Channel", "DJ Promo"))
        assertEquals("DJ Promo", djPromo.artist)
        assertEquals("Shut Up!", djPromo.title)

        // Still a container when a whole credit is left in front of the word.
        val label = parser.parse(TitleInput("Kontor Records Promo - Song", "Kontor Records"))
        assertEquals("Kontor Records", label.artist)
    }

    /**
     * An X-separated credit list names several acts. Whichever of them made this version is in the
     * title; the artist field carries the list, joined the one way the app writes it.
     */
    @Test
    fun recognisesAnXSeparatedCreditList() {
        assertTrue(ScrobbleRules.isXSeparated("DJ Distortion X Mc Raw X Bass D X King Matthew"))
        assertEquals("dj distortion", ScrobbleRules.firstCreditName("DJ Distortion X Mc Raw X Bass D X King Matthew"))

        // One name that happens to start with the letter is not a credit list.
        assertTrue(!ScrobbleRules.isXSeparated("DJ Promo"))
        assertTrue(!ScrobbleRules.isXSeparated("Xzibit"))
        assertEquals("dj promo", ScrobbleRules.firstCreditName("DJ Promo"))
    }
}
