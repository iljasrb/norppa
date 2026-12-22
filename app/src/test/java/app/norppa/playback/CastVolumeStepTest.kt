package app.norppa.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class CastVolumeStepTest {
    @Test
    fun `every step survives the trip to the receiver and back`() {
        for (step in 0..CAST_VOLUME_STEPS) {
            assertEquals(step, castVolumeStep(step.toFloat() / CAST_VOLUME_STEPS))
        }
    }

    @Test
    fun `a level between steps rounds to the nearest and stays in range`() {
        assertEquals(7, castVolumeStep(0.37f))
        assertEquals(0, castVolumeStep(-1f))
        assertEquals(CAST_VOLUME_STEPS, castVolumeStep(2f))
    }
}
