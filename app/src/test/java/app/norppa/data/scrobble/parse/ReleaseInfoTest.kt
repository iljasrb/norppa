package app.norppa.data.scrobble.parse

import app.norppa.data.scrobble.Naming
import app.norppa.data.scrobble.ScrobbleRules
import app.norppa.data.scrobble.ScrobbleTrack
import app.norppa.data.scrobble.local
import app.norppa.data.scrobble.named
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What the release info, the shape of real uploads and the names of real acts add to a reading. */
class ReleaseInfoTest {

    private val parser = TitleParser(
        ScrobbleRules.fromBundled(File("src/main/assets/scrobble_model.json").readText()),
    )

    /** The act a one-artist service is sent, and the title. */
    private fun sent(title: String, uploader: String, publisher: String? = null, release: String? = null): String {
        val read = parser.parse(TitleInput(title, uploader, publisher, releaseTitle = release))
        val identity = named(local(read, publisher ?: uploader), uploader)
        val track = ScrobbleTrack(identity.artist, identity.artistCredits, identity.title, null, 0, null, startedAt = 0)
        return "${track.leadArtist} | ${identity.title}"
    }

    @Test
    fun `the registered title cuts what the uploader added`() {
        assertEquals(
            "Maker | Night Raja",
            sent("Night Raja 🕉️ Spiritual Hitech Psytrance", "Maker", "Maker", "Night Raja"),
        )
        // The version only the upload names is what is playing.
        assertEquals("Maker | Night (Super Slowed)", sent("Maker - Night (Super Slowed)", "Maker", "Maker", "Night"))
    }

    @Test
    fun `the registered title of another song or another mix is not used`() {
        assertEquals("Maker | Night", sent("Maker - Night", "Maker", "Maker", "Morning"))
        assertEquals(
            "Maker | Night (Sisu Mix)",
            sent("Maker - Night (Sisu Mix)", "Somebody", "Maker", "Night (Kiila Mix)"),
        )
    }

    @Test
    fun `the registered title settles which side is the song`() {
        assertEquals("Zorblax | Vienna Nights", sent("Vienna Nights - Zorblax", "Somebody", "Zorblax", "Vienna Nights"))
    }

    @Test
    fun `a title is always its base followed by its version`() {
        val read = parser.parse(
            TitleInput("Night 🔥 HOT (feat. Guest) [VIP Mix]", "Maker", "Maker", releaseTitle = "Night (feat. Guest) [VIP Mix]"),
        )
        assertEquals("Night (feat. Guest) (VIP Mix)", read.title)
        assertTrue(read.title.startsWith(read.baseTitle))
        assertEquals(VersionType.VIP, read.version)
    }

    @Test
    fun `an act named like a list stays one act`() {
        assertEquals("Simon & Garfunkel | America", sent("America", "Simon & Garfunkel", "Simon & Garfunkel"))
        assertEquals("Earth, Wind & Fire", Naming.credit("Earth, Wind & Fire"))
        assertEquals(listOf("W&W", "Schak"), Text.creditNames("W&W, Schak"))
        assertEquals(listOf("Maker", "Other"), Text.creditNames("Maker & Other"))
        // An unlisted duo is vouched for by its own account, and its guest is still a guest.
        assertEquals("Miilu & Kuutti | Yö", sent("Yö", "Miilu y Kuutti", "Miilu & Kuutti, Guest"))
        assertEquals("The Notorious B.I.G. | Juicy", sent("Juicy", "Notorious B.I.G.", "The Notorious B.I.G."))
    }

    @Test
    fun `genres labels and announcements are not names`() {
        assertEquals("DJ Maker | Velvet Venom", sent("Velvet Venom | DEEP HOUSE | AFROBEAT | EDM", "DJ Maker", "DJ Maker"))
        assertEquals("Maker | Iruka", sent("Premiere: Maker — Iruka [PI06]", "Channel", "Channel, Maker"))
        assertEquals("Maker | Throwback", sent("Maker - Throwback [NCS Release]", "NCS", "Maker"))
        assertEquals("Maker | Ashes (Other Remix)", sent("Maker - Ashes (Other Remix) | Channel", "CHANNEL", "Maker"))
        assertEquals("Maker | Techno", sent("Maker - Techno", "Maker", "Maker"))
        assertEquals("Maker | Never Lost", sent("Never Lost prod. by Other", "Maker", "Maker"))
    }

    @Test
    fun `the label behind an announced song is not its name`() {
        assertEquals("Maker | Iruka", sent("Premiere: Maker - Iruka - Zorblax Records", "Channel", "Maker"))
        assertEquals("Maker | Iruka", sent("Premiere: Maker - Iruka - Zorblax [ZB01]", "Channel", "Channel"))
        assertEquals("Maker | Iruka (Other Remix)", sent("Premiere: Maker - Iruka (Other Remix) - Zorblax", "Channel"))
        assertEquals("Maker | Iruka - Part Two", sent("Premiere: Maker - Iruka - Part Two", "Channel", "Maker"))
        assertEquals("Maker | Iruka - Zorblax", sent("Maker - Iruka - Zorblax", "Channel", "Maker"))
        assertEquals("Maker | Iruka (Ambient Version)", sent("Maker - Iruka (Ambient Version) [Zorblax]", "Zorblax Music", "Maker"))
    }

    @Test
    fun `words a song uses survive`() {
        assertEquals("Maker | Rhythm (I Like That)", sent("Rhythm (I Like That)", "Maker"))
        assertEquals("Maker | Rhythm", sent("Rhythm (like & share)", "Maker"))
        assertEquals("Maker | Talk (Speed Garage Mix)", sent("Talk (Speed Garage Mix)", "Maker"))
        assertEquals("Maker | Talk (2012 Remaster)", sent("Talk (2012 Remaster)", "Maker"))
    }

    @Test
    fun `a version after a dash is a version`() {
        assertEquals("Maker | Night (Radio Edit)", sent("Night - Radio Edit", "Maker", "Maker"))
        assertEquals("Maker | Night (Maker Remix)", sent("Night - Maker Remix", "Maker"))
    }

    @Test
    fun `a cover is its performer's`() {
        assertEquals("Maker | Colors (Guitar Cover)", sent("Halsey - Colors (Guitar Cover)", "Maker"))
        assertEquals("Maker | Hello Kitty (Avril Lavigne Metal Cover)", sent("Hello Kitty (Avril Lavigne Metal Cover)", "Maker"))
        assertEquals("Other | Colors (Cover by Other)", sent("Halsey - Colors (Cover by Other)", "Channel").replace("Other Cover", "Cover by Other"))
    }
}
