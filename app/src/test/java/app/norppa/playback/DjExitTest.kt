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
        val roll = plan.chooseExit(tail, head.copy(grid = grid.copy(phraseMs = 1000.0)), 100000, 5000)
        assertEquals(DjStyle.ROLL, roll.style)
        assertEquals(500L, roll.rollBeatMs)
        val plain = tail.copy(edge = edge.copy(attacks = emptyList()))
        assertEquals(DjStyle.BRAKE, plan.chooseExit(plain, head, 100000, 5000).style)
        assertEquals(plan, plan.chooseExit(plain, head.copy(grid = grid), 100000, 5000))
        val lead = List(16) { bed.copy(lead = .85f) }
        assertEquals(plan, plan.chooseExit(tail.copy(structure = Arrangement(96000, lead)), head, 100000, 5000))
        assertEquals(plan, plan.chooseExit(tail, head.copy(structure = Arrangement(0, lead)), 100000, 5000))
        assertEquals(plan, plan.chooseExit(tail.copy(structure = null), head, 100000, 5000))
    }

    @Test fun rollStartsOnTheOutgoingGridAndFinishesOnTheIncomingDownbeat() {
        val out = tail.copy(grid = grid.copy(bpm = 60000.0 / 649, phraseMs = 94175.0),
            edge = edge.copy(quietMs = 505, attacks = listOf(4665)),
            structure = Arrangement(90000, List(40) { bed }))
        val into = head.copy(grid = grid.copy(bpm = 150.0, phraseMs = 1670.0),
            edge = edge.copy(attacks = listOf(4870)), structure = Arrangement(0, List(32) { bed }))
        val base = Blend(90470, 0, 8370, pivotMs = 4870, swapMs = 4870, style = DjStyle.EQ)
        val roll = base.chooseExit(out, into, 99345, 32000)
        assertEquals(DjStyle.ROLL, roll.style)
        assertEquals(95224L, roll.startMs + roll.swapMs!!)
        assertEquals(98840L, roll.startMs + roll.lengthMs)
        assertNotEquals(DjStyle.ROLL, base.chooseExit(out, into, 99345, 8370).style)
        assertNotEquals(DjStyle.ROLL, base.chooseExit(out, into.copy(grid = grid), 99345, 32000).style)
        val exit = DjExit(true, 1200, 649, 400)
        exit.configure(48000)
        val hits = mutableListOf<Int>()
        for (frame in 0..57600) {
            val dry = if (frame == 151 * 48) 12000.0 else 0.0
            if (exit.sample(frame, 0, dry, 0.0) > 11000) hits += frame
        }
        assertEquals(8, hits.size)
        assertEquals(324.5, (hits[1] - hits[0]) / 48.0, .01)
        assertEquals(listOf(48000, 50400, 52800, 55200), hits.takeLast(4))
    }

    @Test fun rollRepeatsTheSameStereoHitInShrinkingSubdivisions() {
        val exit = DjExit(true, 1000, 500)
        exit.configure(8000)
        val hits = mutableListOf<Int>()
        for (frame in 0..8000) {
            val dry = if (frame == 64) 12000.0 else 0.0
            val left = exit.sample(frame, 0, dry, 0.0)
            val right = exit.sample(frame, 1, -dry, 0.0)
            assertEquals(-left, right, .001)
            if (left > 10000) hits += frame
        }
        assertEquals(listOf(0, 2000, 4000, 5000, 6000, 6500, 7000, 7500).map { it + 64 }, hits)
    }

    @Test fun brakeSlowsProgressivelyAndBothEffectsReleaseWithoutAStep() {
        val brake = DjExit(false, 500, 500)
        brake.configure(8000)
        val ramp = DoubleArray(4001) { brake.sample(it, 0, it.toDouble(), 0.0) }
        assertEquals(875.0, ramp[1000], .01)
        assertTrue(ramp[2000] - ramp[1000] < ramp[1000])
        for (roll in listOf(true, false)) {
            val exit = DjExit(roll, 1200, 473)
            exit.configure(44100)
            var last = 10000.0
            for (i in 0..52920) {
                val value = exit.sample(i, 0, 10000.0, 0.0)
                if (i <= 52920 - 88) assertEquals(10000.0, value, .001)
                assertTrue(abs(value - last) < 175)
                last = value
            }
            assertEquals(0.0, last, .001)
        }
    }

    @Test fun brakeDropsAnOctaveAtHalfSpeedWithoutLosingLevel() {
        val brake = DjExit(false, 500, 500)
        brake.configure(48000)
        val signal = DoubleArray(24000) { i ->
            val x = round(12000 * sin(2 * PI * 1000 * i / 48000))
            brake.sample(i, 0, x, 0.0)
        }
        fun crossings(range: IntRange) = range.count { signal[it] <= 0 && signal[it + 1] > 0 }
        // 100 ms around the midpoint and 50 ms close to the stop.
        assertTrue(crossings(9600 until 14400) in 49..51)
        assertTrue(crossings(20400 until 22800) in 4..6)
        val rms = sqrt((20400 until 22800).sumOf { signal[it] * signal[it] } / 2400)
        assertTrue(rms in 8000.0..9000.0)
    }

    @Test fun fragmentedBuffersKeepIncomingHitAndDecoderClock() {
        val rate = 8000
        for (style in listOf(DjStyle.ROLL, DjStyle.BRAKE)) {
            val p = plan.copy(style = style)
            val pcm = ShortArray(32000) { if (it == 24000) 14000 else -9000 }
            val mixer = DjMixer(DjTransition(tail, head, p), p, DjIntro(pcm, rate, 1, 4000000), .75)
            for (start in pcm.indices step 317) {
                val size = min(317, pcm.size - start)
                val input = ByteBuffer.allocate(size * 2).order(ByteOrder.LITTLE_ENDIAN)
                repeat(size) { input.putShort(6000) }
                input.flip()
                val output = mixer.render(input, rate, 1, p.startMs * 1000 + start * 125L)
                repeat(size) {
                    val value = output.short.toInt()
                    if (start + it <= 24000 - 16) assertEquals(6000, value)
                    if (start + it >= 24000) assertEquals(pcm[start + it].toDouble(), value.toDouble(), 2.0)
                }
            }
            assertEquals(4000000L, mixer.resumeUs)
        }
    }
}
