package app.norppa.data.scrobble

import app.norppa.data.scrobble.parse.DashHabit
import app.norppa.data.scrobble.parse.TitleInput
import app.norppa.data.scrobble.parse.TitleParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class AccountLessonsTest {

    private val parser = TitleParser(ScrobbleRules.fromBundled(File("src/main/assets/scrobble_model.json").readText()))

    private fun learn(vararg corrections: Correction) = AccountLessons.from(corrections.toList(), parser::analyseWithResults)

    private fun fix(title: String, artist: String, song: String, uploader: String = "Zzchan") =
        Correction(TitleInput(title, uploader), artist, song)

    @Test fun `one correction turns the dash of the account's other uploads`() {
        val lessons = learn(fix("Quiet Harbour - Vexlorn", "Vexlorn", "Quiet Harbour"))
        assertEquals(DashHabit.ACT_LAST, lessons.habitOf("zzchan"))
        val next = TitleInput("Paper Lanterns - Dormund", "Zzchan")
        assertEquals("Paper Lanterns", parser.parse(next).artist)
        val taught = parser.parse(next.copy(habit = lessons.habitOf("Zzchan")))
        assertEquals("Dormund", taught.artist)
        assertEquals("Paper Lanterns", taught.title)
    }

    @Test fun `other accounts are not affected`() {
        assertNull(learn(fix("Quiet Harbour - Vexlorn", "Vexlorn", "Quiet Harbour")).habitOf("Somebody else"))
    }

    @Test fun `corrections that disagree teach nothing`() {
        assertNull(learn(
            fix("Quiet Harbour - Vexlorn", "Vexlorn", "Quiet Harbour"),
            fix("Dormund - Paper Lanterns", "Dormund", "Paper Lanterns"),
        ).habitOf("Zzchan"))
    }

    @Test fun `a dash that belongs to the song`() {
        val lessons = learn(fix("Harbour - Reprise", "Zzchan", "Harbour - Reprise"))
        assertEquals(DashHabit.NO_ACT, lessons.habitOf("Zzchan"))
    }

    @Test fun `the release info still outranks a habit`() {
        val result = parser.parse(
            TitleInput("Dormund - Paper Lanterns", "Zzchan", "Dormund", releaseTitle = "Paper Lanterns", habit = DashHabit.ACT_LAST),
        )
        assertEquals("Dormund", result.artist)
    }

    @Test fun `an account's decorations come off after one correction, a new name after two`() {
        assertEquals("Vexlorn", learn(fix("Harbour", "Vexlorn", "Harbour", "Vexlorn Zone")).nameOf("Vexlorn Zone"))
        assertNull(learn(fix("Harbour", "Dormund", "Harbour")).nameOf("Zzchan"))
        assertEquals("Dormund", learn(fix("Harbour", "Dormund", "Harbour"), fix("Lantern", "Dormund", "Lantern")).nameOf("Zzchan"))
    }
}
