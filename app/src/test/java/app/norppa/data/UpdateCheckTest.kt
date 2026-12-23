package app.norppa.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {
    @Test fun `versions are numbers, not text`() {
        assertTrue(isNewer("0.10.0", than = "0.9.3"))
        assertTrue(isNewer("v1.0", than = "0.9.9"))
        assertTrue(isNewer("0.2.2.1", than = "0.2.2"))
        assertFalse(isNewer("0.2.2", than = "0.2.2"))
        assertFalse(isNewer("0.2", than = "0.2.0"))
        assertFalse(isNewer("0.2.1", than = "0.2.2-debug"))
        assertFalse(isNewer("", than = "0.2.2"))
    }
}
