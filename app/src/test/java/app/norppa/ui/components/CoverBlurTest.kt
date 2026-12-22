package app.norppa.ui.components

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverBlurTest {

    private fun argb(rgb: Int) = 0xff000000.toInt() or rgb

    @Test fun `one colour stays that colour`() {
        val flat = IntArray(64) { argb(0x336699) }
        assertArrayEquals(flat, blur(flat, side = 8, radius = 2, passes = 3))
    }

    @Test fun `a cover keeps its colours where they were`() {
        // Red on the left, blue on the right.
        val halves = IntArray(256) { argb(if (it % 16 < 8) 0xff0000 else 0x0000ff) }
        val result = blur(halves, side = 16, radius = 2, passes = 3)
        assertEquals(argb(0xff0000), result[8 * 16])
        assertEquals(argb(0x0000ff), result[8 * 16 + 15])
        val middle = result[8 * 16 + 7]
        assertTrue((middle shr 16 and 0xff) in 100..200 && (middle and 0xff) in 60..150)
    }
}
