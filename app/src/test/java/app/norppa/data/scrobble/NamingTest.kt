package app.norppa.data.scrobble

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The two metadata rules the services ask for, applied to the finished strings.
 *
 * Apple's "Music Style Guide" and Spotify's "Metadata Formatting Guidelines" agree on what an artist
 * and a title field are for: one spelling of an act, collaborators joined the same way every time,
 * nothing in the field that is not the field's content, and punctuation a catalogue can match. These
 * pin each of those on the strings an uploader actually types.
 */
class NamingTest {

    @Test
    fun `collaborators are joined with an ampersand however they were typed`() {
        assertEquals("A & B", Naming.credit("A, B"))
        assertEquals("A & B", Naming.credit("A x B"))
        assertEquals("A & B", Naming.credit("A × B"))
        assertEquals("A & B", Naming.credit("A vs B"))
        assertEquals("A & B & C", Naming.credit("A / B / C"))
        // Already the shape the services want: nothing moves.
        assertEquals("Simon & Garfunkel", Naming.credit("Simon & Garfunkel"))
        // A name that is one act stays one act.
        assertEquals("AC/DC", Naming.credit("AC/DC"))
        assertEquals("P·A·L", Naming.credit("P·A·L"))
    }

    @Test
    fun `a featured act keeps its marker and only its own joining is tidied`() {
        assertEquals("Noisia feat. Foreign Beggars", Naming.credit("Noisia ft. Foreign Beggars"))
        // "featuring" is not a marker anywhere in the pipeline — not in the parser's feat-in-text
        // extraction, not in the credit-name split, not here — so it stays part of the act name
        // instead of being rewritten to "feat." in the display string alone.
        assertEquals("A & B featuring C & D", Naming.credit("A & B featuring C, D"))
    }

    @Test
    fun `typographic punctuation becomes the ascii a catalogue matches`() {
        assertEquals("Don't Stop", Naming.plain("Don’t Stop"))
        assertEquals("\"Song\"", Naming.plain("“Song”"))
        assertEquals("A - B", Naming.plain("A — B"))
        assertEquals("Wait...", Naming.plain("Wait…"))
        // Non-breaking and thin spaces are spaces, not characters of a name.
        assertEquals("Golden Eggs", Naming.plain("Golden\u00a0Eggs"))
        // A spaced middot separates credits; unspaced it is a letter of somebody's name.
        assertEquals("A B", Naming.plain("A · B"))
        assertEquals("P·A·L", Naming.plain("P·A·L"))
        assertEquals("Ad·ver·sary", Naming.plain("Ad·ver·sary"))
    }

    @Test
    fun `advertising comes out of the title and the song stays`() {
        assertEquals("Beyond The Way", Naming.title("Beyond The Way (Out Now)"))
        assertEquals("Beyond The Way", Naming.title("Beyond The Way [FREE DOWNLOAD]"))
        assertEquals("Beyond The Way", Naming.title("Beyond The Way | OUT NOW"))
        assertEquals("Beyond The Way", Naming.title("(Official Video) Beyond The Way"))
        assertEquals("Beyond The Way", Naming.title("Beyond The Way https://soundcloud.com/golden-eggs"))
        // Words that could be a song's own are left alone.
        assertEquals("Out of Nowhere", Naming.title("Out of Nowhere"))
        assertEquals("Beyond The Way (X Remix)", Naming.title("Beyond The Way (X Remix)"))
    }

    @Test
    fun `the rules are idempotent`() {
        val once = Naming.title("‘Beyond’ The Way — (Out Now)")
        assertEquals(once, Naming.title(once))
        val credit = Naming.credit("A, B feat. C x D")
        assertEquals(credit, Naming.credit(credit))
    }

    @Test
    fun `an empty field is not invented`() {
        assertEquals("", Naming.credit(""))
        assertEquals("", Naming.title("   "))
    }

    // ---- a catalogue verdict may not swallow a version the uploader typed ----

    @Test
    fun `a source match supplies the title and keeps the version credit`() {
        assertEquals(
            "Rave Devolution (苔原 KICK Edit)",
            titleAfterVerdict(
                typed = "RAVE DEVOLUTION (苔原 KICK Edit)",
                baseTitle = "RAVE DEVOLUTION",
                hasVersion = true,
                verdict = MbVerdict("Example", "Rave Devolution", 0.9, emptyList(), sourceOnly = true),
            ),
        )
    }

    @Test
    fun `a verdict that carries the version itself wins`() {
        assertEquals(
            "Rave Devolution (Kick Edit)",
            titleAfterVerdict(
                typed = "Rave Devolution (苔原 KICK Edit)",
                baseTitle = "Rave Devolution",
                hasVersion = true,
                verdict = MbVerdict(
                    "Example", "Rave Devolution (Kick Edit)", 0.9, emptyList(), versionConfirmed = true,
                ),
            ),
        )
    }

    @Test
    fun `an upload with no version takes the catalogue title`() {
        assertEquals(
            "Rave Devolution",
            titleAfterVerdict(
                typed = "rave devolution",
                baseTitle = "rave devolution",
                hasVersion = false,
                verdict = MbVerdict("Example", "Rave Devolution", 0.9, emptyList()),
            ),
        )
    }

    @Test
    fun `a verdict on a reading that is not exact leaves the typed title alone`() {
        assertEquals(
            "Rave Devolution (苔原 KICK Edit)",
            titleAfterVerdict(
                typed = "Rave Devolution (苔原 KICK Edit)",
                baseTitle = "Rave Devolution",
                hasVersion = true,
                verdict = MbVerdict("Example", "Rave Devolution", 0.7, emptyList()),
            ),
        )
    }
}
