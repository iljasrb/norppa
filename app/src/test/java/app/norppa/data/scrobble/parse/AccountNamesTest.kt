package app.norppa.data.scrobble.parse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountNamesTest {

    private fun names(account: String, name: String) = name in AccountNames.of(account)

    @Test fun `an account answers to each name in it`() {
        assertTrue(names("Vexlorn/Zzlabel", "VEXLORN"))
        assertTrue(names("Vexlorn(ヴェクスローン)", "Vexlorn"))
        assertTrue(names("officialvexlorn", "Vexlorn"))
        assertTrue(names("VexlornDormund", "Vexlorn Dormund"))
        assertFalse(names("Vexlorn", "Vex"))
        assertFalse(names("AC/DC", "AC"))
    }

    @Test fun `only a note is cut off the name`() {
        assertEquals("Vexlorn", AccountNames.of("Vexlorn | EXTRAS").main)
        assertEquals("Vexlorn", AccountNames.of("Vexlorn [ALT]").main)
        assertEquals("Vexlorn", AccountNames.of("Vexlorn (@vexlorn_)").main)
        assertEquals("Vexlorn (UK)", AccountNames.of("Vexlorn (UK)").main)
        assertEquals("Vexlorn | Dormund", AccountNames.of("Vexlorn | Dormund").main)
    }
}
