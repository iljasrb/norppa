package app.norppa.ui.components

import app.norppa.ui.theme.Motion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerSheetMotionTest {
    @Test fun barAndPlayerNeverDrawOverEachOther() {
        val motion = PlayerSheetMotion(Motion.scheme)
        assertEquals(1f, motion.collapsedAlpha(0f), 0.001f)
        assertEquals(1f, motion.expandedAlpha(1f), 0.001f)
        for (step in 0..1000) {
            val progress = step / 1000f
            val bar = motion.collapsedAlpha(progress)
            val player = motion.expandedAlpha(progress)
            assertTrue("Both layouts visible at $progress", bar == 0f || player == 0f)
        }
    }
}
