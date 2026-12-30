package app.norppa.data.scrobble.parse

import app.norppa.data.scrobble.ChunkRole
import app.norppa.data.scrobble.ScrobbleRules
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Titles where the act is not one side of one dash. Each needs a witness, and stays as it was without. */
class HarderTitlesTest {

    private val parser = TitleParser(ScrobbleRules.fromBundled(File("src/main/assets/scrobble_model.json").readText()))

    private fun check(title: String, uploader: String, publisher: String?, artist: String?, song: String) {
        val result = parser.parse(TitleInput(title, uploader, publisher))
        assertEquals("artist of «$title»", artist, result.artist)
        assertEquals("title of «$title»", song, result.title)
    }

    @Test fun `acts with a dash each`() {
        check("Vexlorn - Dormund - Paper Lanterns", "Vexlorn", "Vexlorn, Dormund", "Vexlorn & Dormund", "Paper Lanterns")
        val roles = parser.parse(TitleInput("Vexlorn - Dormund - Paper Lanterns", "Vexlorn", "Vexlorn, Dormund")).chunks
        assertEquals(listOf(ChunkRole.ACT, ChunkRole.ACT, ChunkRole.SONG), roles.map { it.role })
    }

    @Test fun `a second dash is part of the song when nothing vouches for an act`() {
        check("Vexlorn - Paper Lanterns - Part Two", "Vexlorn", null, "Vexlorn", "Paper Lanterns - Part Two")
        check("Vexlorn - Paper Lanterns - Part Two", "Vexlorn", "Vexlorn", "Vexlorn", "Paper Lanterns - Part Two")
    }

    @Test fun `the label in front of the act`() {
        check("Zzlabel - Vexlorn - Paper Lanterns", "Zzlabel", "Vexlorn", "Vexlorn", "Paper Lanterns")
        check("Zzlabel - Paper Lanterns - Reprise", "Zzlabel", "Zzlabel", "Zzlabel", "Paper Lanterns - Reprise")
    }

    @Test fun `the acts in a bracket behind the song`() {
        check("Paper Lanterns (Vexlorn & Dormund)", "Zzchan", "Vexlorn, Dormund", "Vexlorn & Dormund", "Paper Lanterns")
        check("Paper Lanterns (Vexlorn)", "Vexlorn", null, "Vexlorn", "Paper Lanterns")
    }

    @Test fun `a bracket nobody vouches for is the song's own`() {
        check("Paper Lanterns (Over The Bay)", "Vexlorn", "Vexlorn", "Vexlorn", "Paper Lanterns (Over The Bay)")
        check("Paper Lanterns (feat. Dormund)", "Vexlorn", "Vexlorn, Dormund", "Vexlorn & Dormund", "Paper Lanterns (feat. Dormund)")
    }

    @Test fun `an x is a letter of the name unless it stands between two`() {
        check("Paper Lanterns", "Lil Vex X", null, "Lil Vex X", "Paper Lanterns")
        check("Paper Lanterns", "X-Vexlorn", null, "X-Vexlorn", "Paper Lanterns")
        check("Vexlorn x Dormund - Paper Lanterns", "Vexlorn", null, "Vexlorn & Dormund", "Paper Lanterns")
    }

    @Test fun `the account under another spelling`() {
        check("Vexlorn - Paper Lanterns", "Vexlorn/Zzlabel", null, "Vexlorn", "Paper Lanterns")
        check("Paper Lanterns - Vexlorn", "Vexlorn(ヴェクスローン)", null, "Vexlorn", "Paper Lanterns")
        check("Paper Lanterns", "Vexlorn | EXTRAS", null, "Vexlorn", "Paper Lanterns")
    }

    @Test fun `packaging in front of the act`() {
        check("[Zzevent/Zzgame] Vexlorn - Paper Lanterns", "Vexlorn", "Vexlorn", "Vexlorn", "Paper Lanterns")
        check("ZZL012 Vexlorn - Paper Lanterns", "Zzlabel", "Vexlorn", "Vexlorn", "Paper Lanterns")
        check("【Free DL】Vexlorn - Paper Lanterns", "Vexlorn", null, "Vexlorn", "Paper Lanterns")
    }

    @Test fun `packaging behind the song`() {
        check("Vexlorn - Paper Lanterns.wav", "Vexlorn", null, "Vexlorn", "Paper Lanterns")
        check("Vexlorn - Paper Lanterns [Zz] **DOWNLOAD**", "Vexlorn", null, "Vexlorn", "Paper Lanterns [Zz]")
        check("Paper Lanterns by Vexlorn", "Vexlorn", null, "Vexlorn", "Paper Lanterns")
        check("Vexlorn - Paper Lanterns (Explicit)", "Vexlorn", null, "Vexlorn", "Paper Lanterns")
    }

    @Test fun `the maker of a version without the words that describe it`() {
        check("Paper Lanterns (Vexlorn's Zzcore Style Bootleg)", "Vexlorn", null, "Vexlorn", "Paper Lanterns (Vexlorn's Zzcore Style Bootleg)")
        check("Paper Lanterns (Vexlorn Remix)", "Zzlabel", "Vexlorn", "Vexlorn", "Paper Lanterns (Vexlorn Remix)")
    }

    @Test fun `a bracket signed by the account marks the song`() {
        check("Dormund - Paper Lanterns (Vexlorn)", "Vexlorn", null, "Dormund", "Paper Lanterns (Vexlorn)")
    }

    @Test fun `a recorded night is one title`() {
        check("Vexlorn @ Zzfest | Harbour | 06.04.2024", "Vexlorn", null, "Vexlorn", "Vexlorn @ Zzfest | Harbour | 06.04.2024")
    }

    @Test fun `the account's own dash with a speed behind it`() {
        check("Vexlorn - Paper Lanterns Slowed", "Vexlorn", "Vexlorn", "Vexlorn", "Paper Lanterns (Slowed)")
    }

    @Test fun `a genre word that belongs to a known name`() {
        val result = parser.parse(TitleInput("Panic At The Disco - High Hopes", "Zzuploader", null, genre = "Disco"))
        assertEquals("Panic At The Disco", result.artist)
    }
}
