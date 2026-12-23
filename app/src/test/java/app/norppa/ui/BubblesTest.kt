package app.norppa.ui

import app.norppa.ui.components.packBubbles
import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BubblesTest {
    @Test fun `none overlap, none leave the strip, and little room is wasted`() {
        val radii = listOf(68f, 60f, 52f, 51f, 44f, 40f, 40f, 38f, 36f, 36f, 33f, 30f, 30f, 28f, 28f, 28f, 28f, 28f, 28f, 28f)
        val all = packBubbles(radii, width = 360f, gap = 5f)
        assertEquals(radii, all.map { it.r })
        all.forEachIndexed { i, a ->
            assertTrue(abs(a.x) + a.r <= 180.01f)
            all.drop(i + 1).forEach { b -> assertTrue(hypot(a.x - b.x, a.y - b.y) >= a.r + b.r + 4.9f) }
        }
        val height = all.maxOf { it.y + it.r } - all.minOf { it.y - it.r }
        val filled = radii.sumOf { Math.PI * it * it } / (360 * height)
        assertTrue("$filled", filled > 0.55)
    }

    @Test fun `one alone, and one wider than the strip`() {
        assertEquals(1, packBubbles(listOf(30f), 360f, 5f).size)
        assertEquals(40f, packBubbles(listOf(90f), 80f, 5f).single().r)
        assertEquals(3, packBubbles(listOf(40f, 40f, 40f), 80f, 5f).size)
    }
}
