package app.norppa.playback

import app.norppa.data.DjSettings
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class DjMixerTest {
    private val hz = 48000
    private val plan = Blend(96000, 0, 4000, pivotMs = 2400)
    private fun tone(i: Int, frequency: Int = 440) =
        (sin(2 * PI * i * frequency / hz) * 12000).roundToInt().toShort()
    private fun buffer(frames: Int, value: (Int) -> Short): ByteBuffer =
        ByteBuffer.allocate(frames * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            repeat(frames) { putShort(value(it)) }
            flip()
        }

    @Test fun stretchPreservesPitchAndEndsAtExactNextSourceSample() {
        val raw = ShortArray(hz * 6) { tone(it) }
        for (rate in listOf(.86f, 1f, 1.14f)) {
            val intro = stretchIntro(raw, hz, 1, 0, plan.copy(speed = rate), 4000)!!
            val crossings = (1 until hz * 2).count { intro.data[it - 1] <= 0 && intro.data[it] > 0 }
            assertEquals(880.0, crossings.toDouble(), 4.0)
            val end = (intro.resumeUs * hz / 1000000.0).roundToInt()
            assertEquals(raw[end - 1], intro.data.last())
            assertEquals(4000000.0 + 3500000 * (rate - 1), intro.resumeUs.toDouble(), 25.0)
        }
    }

    @Test fun arbitraryBufferBoundariesAndOneShotResume() {
        val data = ShortArray(hz * 4) { tone(it) }
        val mixer = DjMixer(DjTransition(null, null, plan), plan, DjIntro(data, hz, 1, 4000000), .6)
        val bus = DjBus().apply { this.mixer = mixer }
        val dry = buffer(480) { 123 }
        assertSame(dry, mixer.render(dry, hz, 1, 90000000))
        val first = mixer.render(dry, hz, 1, 95995000)
        repeat(240) { assertEquals(123, first.short.toInt()) }
        assertEquals(0, dry.position())
        val last = mixer.render(buffer(480) { 0 }, hz, 1, 99990000)
        assertEquals(data.last().toDouble(), last.getShort(958).toDouble(), 2.0)
        bus.nextStream()
        assertNull(bus.mixer)
        assertEquals(480, bus.skipFrames(0, hz, 480))
        assertEquals(240, bus.skipFrames(3995000, hz, 480))
        assertEquals(0, bus.skipFrames(0, hz, 480))
        bus.reset()
        assertFalse(bus.discontinuity)
    }

    @Test fun linkedLimiterBoundsCorrelatedStereoPeaks() {
        val data = ShortArray(4 * hz) { 32767 }
        val mixer = DjMixer(DjTransition(null, null, plan), plan, DjIntro(data, hz, 1, 4000000), .6)
        val block = buffer(4096) { 32767 }
        val output = mixer.render(block, hz, 2, 98000000)
        while (output.hasRemaining()) {
            val l = output.short.toInt()
            assertEquals(l, output.short.toInt())
            assertTrue(l in 0..32000)
        }
    }

    @Test fun vocalsAndAnEndingImpactShortenAnOtherwiseLongMix() {
        val grid = BeatGrid(120.0, 0.0, .95, .25, .15)
        val busy = Section(.2f, .08f, .06f, .95f, .1f, false, false)
        val blocks = List(160) { busy.copy(impact = it == 154) }
        val a = DjWindow(grid, null, structure = Arrangement(152000, blocks))
        val b = DjWindow(grid, null, structure = Arrangement(0, blocks))
        val settings = DjSettings(enabled = true)
        val initial = edgeBlend(a, b, 192000, 192000, settings)!!
        val scored = musicalBlend(a, b, 192000, 192000, settings)!!
        assertTrue(scored.lengthMs < initial.lengthMs)
        assertEquals(192000L, scored.startMs + scored.lengthMs)
        assertNotNull(scored.swapMs)
    }

    @Test fun suppressedBackgroundAndFlatSoloAtTheEnd() {
        for (freq in listOf(1000, 9000)) {
            val data = ShortArray(4 * hz) { tone(it, freq) }
            val mixer = DjMixer(DjTransition(null, null, plan), plan, DjIntro(data, hz, 1, 4000000), .6)
            fun rms(time: Long): Double {
                val result = mixer.render(buffer(2400) { 0 }, hz, 1, time)
                return sqrt((0 until 2400).sumOf { val v = result.short.toDouble(); v*v } / 2400)
            }
            assertTrue(rms(96600000) < 1100)
            assertTrue(rms(99950000) > 8100)
        }
    }

    @Test fun breakdownAndReturningKickAreDistinct() {
        val level = DoubleArray(2400) { if (it in 1000..1599) .08 else .25 }
        val low = DoubleArray(2400) { if (it in 1000..1599) .01 else .18 }
        val scan = arrangement(13000, level.size, level, low, DoubleArray(2400) { .03 }, DoubleArray(2400))
        assertTrue(scan.at(18000)!!.breakdown)
        assertTrue(scan.at(21000)!!.impact)
        assertFalse(scan.at(22000)!!.breakdown)
        assertNull(scan.at(12999))
    }

    @Test fun resampledStereoStaysLinkedAndOnlyTheRightTrackSkips() {
        val rate = 44100
        val intro = DjIntro(ShortArray(4 * rate * 2) { if (it % 2 == 0) 5000 else -5000 }, rate, 2, 4000000)
        val mixer = DjMixer(DjTransition(null, null, plan), plan, intro, .6, "next")
        var resume = 0L
        val bus = DjBus { _, ms -> resume = ms }.apply { this.mixer = mixer }
        assertEquals(0, bus.preroll("next"))
        val result = mixer.render(buffer(960) { 0 }, hz, 2, 99990000)
        assertEquals(3750000, bus.preroll("next"))
        assertEquals(0, bus.preroll("other"))
        assertEquals(5000.0, result.short.toDouble(), 5.0)
        assertEquals(-5000.0, result.short.toDouble(), 5.0)
        bus.nextStream()
        assertEquals(4000, resume)
        bus.reset()
        assertEquals(0, bus.skipFrames(0, hz, 480))
    }
}
