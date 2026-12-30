package app.norppa.playback

import app.norppa.data.DjSettings
import app.norppa.data.djJson
import kotlinx.serialization.encodeToString
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class DjWildTest {
    private val regular = DjSettings(enabled = true)
    private val wild = regular.copy(wild = true)
    private val duration = 192000L
    private val bed = Section(.15f, .09f, .02f, .1f, 0f, false, false)

    private fun deck(bpm: Int, tail: Boolean, dropBars: Int = 0, lead: Boolean = false): DjWindow {
        val beat = 60000.0 / bpm
        val origin = if (tail) duration else 0L
        val grid = BeatGrid(bpm.toDouble(), origin.toDouble(), .92, .3, .15)
        val attacks = (1..16).map { (it * beat).roundToInt() }.filter { it <= 8000 }
        val drop = (dropBars * 4 * beat / 250).roundToInt()
        return DjWindow(grid, AudioEdge(0, .15, .55, attacks), structure =
            Arrangement(if (tail) duration - 49000 else 0, List(196) { i ->
                when {
                    lead -> bed.copy(lead = .9f)
                    i < drop -> bed.copy(low = .009f, level = .07f)
                    i == drop && drop > 0 -> bed.copy(impact = true)
                    else -> bed
                }
            }))
    }

    /** Tail marks sit on every eight bars from the end, head marks on the drop. */
    private fun DjWindow.marked(drop: Double? = null, tail: Boolean = false, loudness: Double = -7.0): DjWindow {
        val beat = grid!!.barMs / 4
        val marks = if (tail) (1..3).map { Landing(duration - it * 16 * beat, Mark.PHRASE, if (it % 2 == 0) 32 else 16) } +
            listOfNotNull(drop?.let { Landing(it, Mark.DROP, 32) })
        else listOfNotNull(drop?.let { Landing(it, Mark.DROP, 32) })
        return copy(phrases = Phrases(beat, marks.sortedBy { it.atMs }), loudness = loudness, sourceDurationMs = duration)
    }

    private fun plan(a: DjWindow, b: DjWindow, options: DjSettings = wild) =
        requireNotNull(musicalBlend(a, b, duration, duration, options))

    @Test fun oldSettingsAndCachedPairsRemainStandard() {
        assertEquals(regular, djJson.decodeFromString<DjSettings>("""{"enabled":true}"""))
        assertEquals(wild, djJson.decodeFromString<DjSettings>(djJson.encodeToString(wild)))
        assertNotEquals(transitionKey("a", "b", duration, regular), transitionKey("a", "b", duration, wild))
        assertEquals("a>b:192000:0:15:10", transitionKey("a", "b", duration, regular))
    }

    @Test fun compatibleHouseGridsTradeBassAtASharedDownbeat() {
        val a = deck(120, true)
        val b = deck(125, false)
        val p = plan(a, b)
        assertEquals(DjStyle.BASS_SWAP, p.style)
        val hand = requireNotNull(p.swapMs)
        assertEquals(0L, (p.startMs + hand) % 2000)
        assertTrue(abs((p.cueMs + sourceElapsed(hand, p.lengthMs, p.speed)) / 1920.0 -
            round((p.cueMs + sourceElapsed(hand, p.lengthMs, p.speed)) / 1920.0)) < .01)
        assertEquals(DjStyle.BLEND, plan(a, b, regular).style)
    }

    @Test fun cleanImpactCanBeatASynchronizedBlendButLeadsAndWeakGridsStayProtected() {
        val a = deck(120, true)
        val b = deck(120, false, 8)
        assertEquals(DjStyle.SURPRISE, plan(a.marked(tail = true), b.marked(16000.0)).style)
        assertEquals(DjStyle.BLEND, plan(a.marked(tail = true), b.marked(16000.0), regular).style)
        val busy = deck(120, true, lead = true)
        assertEquals(plan(busy, b, regular), plan(busy, b))
        val weak = a.copy(grid = a.grid!!.copy(confidence = .3))
        assertEquals(plan(weak, b, regular), plan(weak, b))
        val short = wild.forPair(duration, 45000)
        assertEquals(plan(a, b, short.copy(wild = false)), plan(a, b, short))
    }

    @Test fun dropsMeetOnOneDownbeatWithAndWithoutTempoChange() {
        val drop = duration - 24000.0
        val a = deck(120, true).marked(drop, tail = true)
        for (tempo in listOf(120, 125, 150)) {
            val entry = 128 * 60000.0 / tempo
            val b = deck(tempo, false).marked(entry)
            val p = plan(a, b)
            assertEquals(DjStyle.DROP_SWAP, p.style)
            val hand = requireNotNull(p.swapMs)
            assertEquals(drop, (p.startMs + hand).toDouble(), 1.0)
            assertEquals(entry, p.sourceAt(hand).toDouble(), 2.0)
            assertEquals(if (tempo == 150) 0 else 8, p.bars)
            // Back at the song's own tempo shortly after the drop.
            p.syncMs?.let { assertTrue(it in hand + 1000..hand + 8000) }
            assertNotEquals(DjStyle.DROP_SWAP, plan(a, b, regular).style)
            val late = DjTransition(a, b, p).forPosition(duration, duration - 6200, wild)
            assertNotEquals(DjStyle.DROP_SWAP, late?.style)
        }
        assertNotEquals(DjStyle.DROP_SWAP, plan(a, deck(120, false).marked(64000.0).copy(sourceDurationMs = 90000)).style)
    }

    @Test fun waveformLightsTheSongThatIsHeard() {
        val a = deck(128, true).marked(tail = true)
        val b = deck(128, false).marked(drop = 30000.0)
        val p = plan(a, b)
        val switch = (handoverPoint(p, a.grid, 0) * p.lengthMs).toLong()
        val wave = djWave(DjTransition(a, b, p), p, switch)
        assertEquals(wave.out.size, wave.into.size)
        assertEquals(0f, wave.into.first().heard, .001f)
        assertEquals(0f, wave.out.last().heard, .001f)
        assertEquals(wave.out.first().level, wave.out.first().heard, .001f)
        assertEquals(wave.into.last().level, wave.into.last().heard, .001f)
        assertTrue((wave.out + wave.into).all { it.heard <= it.level + .001f && it.level in 0f..1f })
    }

    @Test fun calmHousePairsGetALongBlendOnPhraseLines() {
        val a = deck(124, true).marked(tail = true, loudness = -9.0)
        val beat = 60000.0 / 126
        val b = deck(126, false).copy(phrases = Phrases(beat, (0..4).map { Landing(it * 32 * beat, if (it == 0) Mark.ENTRY else Mark.PHRASE, 32) }),
            loudness = -8.5, sourceDurationMs = duration)
        val p = plan(a, b)
        assertEquals(DjStyle.LONG, p.style)
        assertEquals(16, p.bars)
        val hand = requireNotNull(p.swapMs)
        assertEquals(0.0, (p.sourceAt(hand) / beat + .5).mod(32.0) - .5, .02)
        assertTrue(a.phrases!!.marks.any { abs(it.atMs - p.startMs - hand) <= 1 })
        assertTrue(p.startMs + p.lengthMs <= duration)
        assertEquals(DjStyle.SURPRISE, plan(a.copy(loudness = -6.0), b).style)
    }

    /** Kick with a sharp click and a slow low end, over 48 bars with a breakdown and a fill. */
    @Test fun findsTheDropAfterTheBreakdownOnItsAudibleClick() {
        val beat = 60000.0 / 128 / FRAME_MS
        val size = (184 * beat).toInt()
        val lows = DoubleArray(size) { .002 }
        val tops = DoubleArray(size) { .01 }
        for (i in 0 until 184) {
            val playing = i in 32 until 96 || i in 124 until 127 || i >= 128
            val at = (20 + i * beat).roundToInt()
            for (j in 0..40) {
                if (at + j < size && playing) lows[at + j] += .2 * min(1.0, j / 10.0) * (1 - j / 41.0)
                if (at + j < size && playing && j < 8) tops[at + j] += .2
            }
        }
        val level = DoubleArray(size) { lows[it] + tops[it] }
        val found = requireNotNull(findPhrases(level, lows, tops, tops, lows, level, size, 0, 128.2))
        assertEquals(beat * FRAME_MS, found.beatMs, .1)
        val drop = found.marks.first { it.kind == Mark.DROP }
        assertEquals((20 + 128 * beat) * FRAME_MS, drop.atMs, 5.0)
        val first = found.marks.first { it.kind == Mark.ENTRY }
        assertEquals((20 + 32 * beat) * FRAME_MS, first.atMs, 5.0)
        assertTrue(found.marks.none { it.atMs in (20 + 97 * beat) * FRAME_MS..(20 + 127 * beat) * FRAME_MS })
        assertNull(findPhrases(level, DoubleArray(size) { .1 }, tops, tops, DoubleArray(size) { .1 }, level, size, 0, 128.0))
    }

    @Test fun matchedVolumeStaysWithTheTrackAcrossSeeksOnly() {
        val a = deck(120, true).marked(tail = true, loudness = -6.0)
        val b = deck(120, false).marked(64000.0, loudness = -9.0)
        val p = plan(a, b)
        assertEquals(10.0.pow(3 / 20.0), matchedGain(1.0, a, b, p.landingMs), .001)
        val eased = easedGain(1.0, p, a, b)
        assertEquals(1.0, matchedGain(eased, a, b, p.landingMs), .001)
        assertEquals(10.0.pow(-3 / 20.0), matchedGain(1.0, b, a, p.landingMs), .001)

        val bus = DjBus()
        bus.ease(eased, 30.0)
        assertEquals(eased, bus.gain, 0.0)
        val intro = DjIntro(ShortArray(480000), 8000, 1, 60_000_000L)
        bus.mixer = DjMixer(DjTransition(b, a, p), p, intro, .5, "next", 1.0)
        bus.mixer!!.render(ByteBuffer.allocateDirect(1600).order(ByteOrder.LITTLE_ENDIAN), 8000, 1, p.startMs * 1000)
        bus.nextStream()
        val level = bus.gain
        assertEquals(.708, level, .01)
        bus.itemChanged("next", false)
        bus.reset()
        assertEquals(level, bus.gain, 0.0)
        bus.itemChanged("other", true)
        assertEquals(1.0, bus.gain, 0.0)

        val input = ByteBuffer.allocateDirect(1600).order(ByteOrder.LITTLE_ENDIAN)
        repeat(800) { input.putShort(30000) }
        input.flip()
        val deck = DeckGain()
        assertSame(input, deck.apply(input, 8000, 1, 1.0, true))
        assertEquals(15000, deck.apply(input, 8000, 1, .5, true).order(ByteOrder.LITTLE_ENDIAN).getShort(800).toInt())
        val loud = deck.apply(input, 8000, 1, 1.5, true).order(ByteOrder.LITTLE_ENDIAN)
        assertTrue((0 until 800).all { loud.getShort(it * 2) in 31000..32000 })
    }

    @Test fun deepHandoffNeedsBufferedIncomingAudioBeyondTheOutgoingTail() {
        val resume = 70_000_000L
        assertTrue(needsDjBuffer(-10_000_000, 50_000_000, resume))
        assertTrue(needsDjBuffer(-10_000_000, 80_000_000, resume))
        assertFalse(needsDjBuffer(-10_000_000, 83_000_000, resume))
        assertFalse(needsDjBuffer(1_000_000, 0, resume))
        assertFalse(needsDjBuffer(-10_000_000, 0, 0))
    }

    @Test fun outgoingSongEndsWithTheMix() {
        val a = deck(120, true)
        val b = deck(120, false, 8)
        for ((style, end) in listOf(DjStyle.DROP_SWAP to 4000000L, DjStyle.CUT to null)) {
            val p = Blend(1000, 0, 3000, swapMs = 2000, style = style)
            val bus = DjBus()
            val mixer = DjMixer(DjTransition(a, b, p), p, DjIntro(ShortArray(3500 * 8), 8000, 1, 33_500_000L), .6, "b", 1.0, "a")
            bus.mixer = mixer
            assertNull(bus.endUs("a"))
            mixer.render(ByteBuffer.allocateDirect(3020 * 16).order(ByteOrder.LITTLE_ENDIAN), 8000, 1, 1000000)
            assertEquals(end, bus.endUs("a"))
            assertNull(bus.endUs("b"))
            assertEquals(if (end != null) 33_000_000L else 33_500_000L, mixer.plannedResumeUs)
            bus.nextStream()
            assertEquals(((33_020_000L - 32_000_000L) * 8 / 1000).toInt(), bus.skipFrames(32_000_000L, 8000, 80000))
        }
    }

    @Test fun oppositeBassSignalsExchangeCleanlyAcrossChunkAndRateChanges() {
        val a = deck(120, true)
        val b = deck(120, false, 8)
        for (style in listOf(DjStyle.LONG, DjStyle.BASS_SWAP, DjStyle.DROP_SWAP, DjStyle.SURPRISE, DjStyle.CUT)) {
            val p = Blend(1000, 0, 5000, swapMs = 3000, style = style)
            for (hz in listOf(8000, 44100, 48000)) for (channels in 1..2) {
                val intro = DjIntro(ShortArray(5 * 48000) { -12000 }, 48000, 1, 5000000L)
                val mixer = DjMixer(DjTransition(a, b, p), p, intro, .6)
                var frame = 0
                val chunk = ByteBuffer.allocateDirect(997 * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
                while (frame < 5 * hz) {
                    val count = minOf(997, 5 * hz - frame)
                    chunk.clear()
                    repeat(count * channels) { chunk.putShort(12000) }
                    chunk.flip()
                    val pcm = mixer.render(chunk, hz, channels, 1000000L + frame * 1000000L / hz)
                    assertEquals(count * channels * 2, pcm.remaining())
                    repeat(count) {
                        val value = pcm.short.toInt()
                        if (channels == 2) check(value == pcm.short.toInt())
                        if (frame in hz..2 * hz) check(value >= 11990)
                        if (frame in 3 * hz..4 * hz) check(value <= -11990)
                        frame++
                    }
                }
                assertTrue(abs(mixer.resumeUs - 5000000L) <= 2L)
            }
        }
    }

    @Test fun electronicPairMatrixKeepsCuesAndLateSeeksInBounds() {
        val tempos = listOf(85, 100, 110, 115, 118, 120, 122, 124, 125, 126, 128, 130, 132, 135, 140, 150, 160, 170)
        for (settings in listOf(regular, wild)) {
            val styles = mutableMapOf<DjStyle, Int>()
            for (x in tempos) for (y in tempos) for (drop in listOf(0, 4, 8, 16)) {
                val a = deck(x, true).marked(tail = true)
                val b = deck(y, false, drop).let { if (drop == 8) it.marked(8 * 240000.0 / y) else it }
                val full = plan(a, b, settings)
                styles[full.style] = (styles[full.style] ?: 0) + 1
                val pair = DjTransition(a, b, full)
                for (left in listOf(duration, 9500L, 5000L, 4999L)) {
                    val p = pair.forPosition(duration, duration - left, settings)
                    if (left < 5000L && duration - full.startMs + 1500 > left) { assertNull(p); continue }
                    requireNotNull(p)
                    assertTrue("$x $y $left $p", p.startMs >= duration - left + 1500)
                    if (p.endsEarly) assertTrue(p.startMs + p.lengthMs <= duration && p.lengthMs - p.swapMs!! >= 1000)
                    else assertEquals(duration, p.startMs + p.lengthMs)
                    assertTrue(p.speed in .9f..1.1f)
                    assertTrue(p.cueMs in 0..(if (settings.wild) 80000L else 30000L))
                    assertTrue(p.cueMs - p.decodeOffsetMs() + (p.lengthMs + 500) * max(1f, p.speed) + 400 <= DJ_PCM_MS)
                    p.swapMs?.let { assertTrue(it in 1..p.lengthMs) }
                }
            }
            if (settings.wild) {
                for (style in listOf(DjStyle.BASS_SWAP, DjStyle.CUT, DjStyle.SURPRISE)) assertTrue(style in styles)
            } else {
                assertFalse(DjStyle.BASS_SWAP in styles || DjStyle.CUT in styles || DjStyle.DROP_SWAP in styles)
            }
            println("Wild=${settings.wild} $styles")
        }
    }
}
