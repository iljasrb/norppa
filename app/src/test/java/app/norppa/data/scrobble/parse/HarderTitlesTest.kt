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
}
