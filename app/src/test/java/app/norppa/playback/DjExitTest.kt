package app.norppa.playback

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class DjExitTest {
    private val grid = BeatGrid(120.0, 0.0, .8, .2, .2)
    private val bed = Section(.2f, .08f, .03f, .1f, 0f, false, false)
    private val edge = AudioEdge(0, .2, .4, listOf(1994))
    private val tail = DjWindow(grid, edge, structure = Arrangement(96000, List(16) { bed }))
    private val head = DjWindow(grid.copy(bpm = 155.0), edge.copy(attacks = listOf(3000)),
        structure = Arrangement(0, List(16) { bed }))
    private val plan = Blend(96000, 0, 4000, pivotMs = 3000, swapMs = 3000, style = DjStyle.EQ)

    @Test fun onlyClearPercussiveExitsGetAnEffect() {
        val roll = plan.chooseExit(tail, head, 100000)
        assertEquals(DjStyle.ROLL, roll.style)
        assertEquals(500L, roll.rollBeatMs)
        val plain = tail.copy(edge = edge.copy(attacks = emptyList()))
        assertEquals(DjStyle.BRAKE, plan.chooseExit(plain, head, 100000).style)
        assertEquals(plan, plan.chooseExit(plain, head.copy(grid = grid), 100000))
        val lead = List(16) { bed.copy(lead = .85f) }
        assertEquals(plan, plan.chooseExit(tail.copy(structure = Arrangement(96000, lead)), head, 100000))
        assertEquals(plan, plan.chooseExit(tail, head.copy(structure = Arrangement(0, lead)), 100000))
        assertEquals(plan, plan.chooseExit(tail.copy(structure = null), head, 100000))
    }

    @Test fun rollRepeatsTheSameStereoHitInShrinkingSubdivisions() {
        val exit = DjExit(true, 1000, 500)
        exit.configure(8000)
        val hits = mutableListOf<Int>()
        for (frame in 0..8000) {
            val dry = if (frame == 64) 12000.0 else 0.0
            val left = exit.sample(frame, 0, dry)
            val right = exit.sample(frame, 1, -dry)
            assertEquals(-left, right, .001)
            if (left > 10000) hits += frame
        }
        assertEquals(listOf(0, 2000, 4000, 5000, 6000, 6500, 7000, 7500).map { it + 64 }, hits)
    }

    @Test fun brakeSlowsProgressivelyAndBothEffectsReleaseWithoutAStep() {
        val brake = DjExit(false, 500, 500)
        brake.configure(8000)
        val ramp = DoubleArray(4001) { brake.sample(it, 0, it.toDouble()) }
        assertEquals(1000.0 * (1 - .25 * .25 / 3), ramp[1000], .01)
        assertTrue(ramp[2000] - ramp[1000] < ramp[1000])
        for (roll in listOf(true, false)) {
            val exit = DjExit(roll, 1200, 473)
            exit.configure(44100)
            var last = 10000.0
            for (i in 0..52920) {
                val value = exit.sample(i, 0, 10000.0)
                assertTrue(abs(value - last) < 70)
                last = value
            }
            assertEquals(0.0, last, .001)
        }
    }

    @Test fun fragmentedBuffersKeepIncomingHitAndDecoderClock() {
        val rate = 8000
        for (style in listOf(DjStyle.ROLL, DjStyle.BRAKE)) {
            val p = plan.copy(style = style)
            val pcm = ShortArray(32000) { if (it == 24000) 14000 else 0 }
            val mixer = DjMixer(DjTransition(tail, head, p), p, DjIntro(pcm, rate, 1, 4000000), .75)
            for (start in pcm.indices step 317) {
                val size = min(317, pcm.size - start)
                val input = ByteBuffer.allocate(size * 2).order(ByteOrder.LITTLE_ENDIAN)
                repeat(size) { input.putShort(6000) }
                input.flip()
                val output = mixer.render(input, rate, 1, p.startMs * 1000 + start * 125L)
                repeat(size) {
                    val value = output.short.toInt()
                    if (start + it >= 24000) assertEquals(pcm[start + it].toDouble(), value.toDouble(), 2.0)
                }
            }
            assertEquals(4000000L, mixer.resumeUs)
        }
    }
}
