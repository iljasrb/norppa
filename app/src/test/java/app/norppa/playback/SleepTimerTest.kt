package app.norppa.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepTimerTest {
    private val now = 1_000_000L
    private val minute = 60_000L

    @Test fun `minutes run out`() {
        val plan = SleepPlan.of(SleepOptions(minutes = 5), now)
        assertEquals(5 * minute, plan.leftMs(now, trackLeftMs = minute))
        assertEquals(plan, plan.at(now + 5 * minute - 1))
        assertNull(plan.at(now + 5 * minute))
        assertEquals("a track ending changes nothing", plan, plan.afterTrack())
    }

    @Test fun `the last track may finish`() {
        val plan = SleepPlan.of(SleepOptions(minutes = 5, finishTrack = true), now)
        val over = plan.at(now + 5 * minute)!!
        assertEquals(1, over.tracksLeft)
        assertEquals(3 * minute, over.leftMs(now, 3 * minute))
        assertNull(over.afterTrack())
    }

    @Test fun `tracks are counted, the one playing included`() {
        val plan = SleepPlan.of(SleepOptions(byTracks = true, tracks = 2), now)
        assertNull("nobody knows yet how long the last one is", plan.leftMs(now, minute))
        val last = plan.afterTrack()!!
        assertEquals(minute, last.leftMs(now, minute))
        assertNull(last.afterTrack())
    }

    @Test fun `a shake adds to whatever is counted`() {
        assertEquals(now + 15 * minute, SleepPlan.of(SleepOptions(minutes = 5), now).extended(now).endsAtMs)
        val finishing = SleepPlan.of(SleepOptions(minutes = 5, finishTrack = true), now).at(now + 5 * minute)!!
        assertEquals(now + 16 * minute, finishing.extended(now + 6 * minute).endsAtMs)
        assertEquals(2, SleepPlan.of(SleepOptions(byTracks = true), now).extended(now).tracksLeft)
    }

    @Test fun `the volume sinks to nothing and only at the end`() {
        assertEquals(1f, fadedVolume(null))
        assertEquals(1f, fadedVolume(FADE_MS))
        assertEquals(0f, fadedVolume(0))
        assertEquals(0f, fadedVolume(-500))
        assertTrue(fadedVolume(20_000) > fadedVolume(10_000))
    }
}
