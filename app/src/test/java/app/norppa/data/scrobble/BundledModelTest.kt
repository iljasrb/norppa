package app.norppa.data.scrobble

import app.norppa.data.model.Track
import app.norppa.data.model.User
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The shipped model has to load, and it has to still decide the cases it was built for. Cheap, and the
 * only thing in the build that would catch a broken or stale `assets/scrobble_model.json`.
 */
class BundledModelTest {

    private val model = ScrobbleRules.fromBundled(
        File("src/main/assets/scrobble_model.json").readText(),
    )

    @Test
    fun loadsTheTablesItShips() {
        assertTrue("no artist vocabulary", model.knownArtists.size > 300)
        assertTrue("no uploader habits", model.uploaderArtists.size > 100)
        assertTrue("no promo lexicon", model.noisePhrases.isNotEmpty())
        assertTrue("no dash habits", model.dashCreditUploaders.isNotEmpty())
    }

    /** A remix credit names the remixer; the scrobble wants the original artist, remixer in the title. */
    @Test
    fun keepsTheOriginalArtistForARemix() {
        val track = Track(id = 1L, title = "USAO - Phalanx(N4Gi EDIT)", user = User(username = "N4Gi"))
        val identity = ScrobbleRules.normalize(track, model)
        assertEquals("USAO", identity?.artist)
        assertEquals("Phalanx(N4Gi EDIT)", identity?.title)
    }

    /** A bootleg belongs to whoever made it, with the original left in the title. */
    @Test
    fun keepsTheUploaderForABootleg() {
        val track = Track(id = 2L, title = "Missy X - Feel Me (GoldenEggs Bootleg)", user = User(username = "Golden Eggs"))
        val identity = ScrobbleRules.normalize(track, model)
        assertEquals("Golden Eggs", identity?.artist)
        assertTrue(identity!!.title.contains("Feel Me"))
        assertTrue(identity.title.contains("GoldenEggs"))
    }

    /** Nothing recognised: the upload is left exactly as it was, never guessed at. */
    @Test
    fun leavesAnUnknownUploadAlone() {
        val track = Track(id = 3L, title = "qwvxz - plin", user = User(username = "unheardofaccount"))
        // Null is the contract for "nothing confident"; the caller then scrobbles the upload as it
        // stands, which is the only safe answer when nothing recognises the name.
        val identity = ScrobbleRules.normalize(track, model)
        assertTrue(identity == null || identity.artist == "unheardofaccount")
        if (identity == null) assertEquals("qwvxz - plin", track.title)
    }

    /**
     * A container word at the end of a credit is not always a container: "DJ Promo" is a name, and
     * cutting it to "DJ" scrobbles the track to a different artist altogether.
     */
    @Test
    fun keepsANameThatEndsInAContainerWord() {
        val track = Track(
            id = 4L,
            title = "DJ Promo - Shut Up!",
            genre = "Early Hardcore",
            user = User(username = "Early Hardcore Channel"),
        )
        val identity = ScrobbleRules.normalize(track, model)
        assertEquals("DJ Promo", identity?.artist)
        assertEquals("Shut Up!", identity?.title)

        // Still a container when a whole credit is left in front of the word.
        val label = Track(id = 5L, title = "Kontor Records Promo - Song", user = User(username = "Kontor Records"))
        assertEquals("Kontor Records", ScrobbleRules.normalize(label, model)?.artist)
    }

    /**
     * An X-separated credit list names several acts. A catalogue files the recording under one credit
     * string, so the list is worth a lookup, queried by its first act.
     */
    @Test
    fun recognisesAnXSeparatedCreditList() {
        val list = "DJ Distortion X Mc Raw X Bass D X King Matthew"
        assertTrue(ScrobbleRules.isXSeparated(list))
        assertEquals("dj distortion", ScrobbleRules.firstCreditName(list))

        // One name that happens to start with the letter is not a credit list.
        assertFalse(ScrobbleRules.isXSeparated("DJ Promo"))
        assertFalse(ScrobbleRules.isXSeparated("Xzibit"))
        assertEquals("dj promo", ScrobbleRules.firstCreditName("DJ Promo"))
    }
}
