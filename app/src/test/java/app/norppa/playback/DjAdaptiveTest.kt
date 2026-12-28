package app.norppa.playback

import app.norppa.data.DjSettings
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class DjAdaptiveTest {
    private val duration = 180000L
    private val options = DjSettings(enabled = true)
    private val bed = Section(.2f, .04f, .06f, .1f, 0f, false, false)
    private val kick = bed.copy(level = .5f, low = .36f)
    private val grid = BeatGrid(120.0, 0.0, .9, .25, .2)
    private val edge = AudioEdge(0, .2, .4, listOf(1250))
    private val tail = DjWindow(null, edge, structure = Arrangement(duration - 40000, List(160) { bed }))
    private fun intro(drop: Int, lead: Int = -1) = DjWindow(grid, edge, structure = Arrangement(0, List(180) {
        when {
            it == lead -> bed.copy(lead = .9f)
            it == drop -> kick.copy(impact = true)
            it > drop -> kick
            else -> bed
        }
    }))

    @Test fun longInstrumentalPickupLandsAtFullLevelOnTheOutgoingAttack() {
        val head = intro(96)
        val p = musicalBlend(tail, head, duration, duration, options)!!
        assertEquals(DjStyle.DROP, p.style)
        assertEquals(20000L, p.cueMs)
        assertEquals(24000L, p.cueMs + p.swapMs!!)
        assertEquals(duration - 1250, p.startMs + p.swapMs)
        assertEquals(1f, p.speed)
        val frames = p.lengthMs.toInt() * 8
        val samples = ShortArray(frames)
        val hit = p.swapMs.toInt() * 8
        samples[hit] = 15000
        val mixer = DjMixer(DjTransition(tail, head, p), p, DjIntro(samples, 8000, 1, 0), .5)
        val input = ByteBuffer.allocate(frames * 2).order(ByteOrder.LITTLE_ENDIAN)
        val rendered = mixer.render(input, 8000, 1, p.startMs * 1000)
        assertEquals(15000.0, rendered.getShort(hit * 2).toDouble(), 2.0)
    }

    @Test fun weakEvidenceEarlierLeadAndLateSeeksProtectTheIntro() {
        val head = intro(96)
        fun drop(b: DjWindow, available: Long = 32000) =
            dropBlend(tail, b, duration, available, 15000, duration)
        assertNull(drop(intro(96, 8)))
        assertNull(drop(head.copy(grid = grid.copy(confidence = .57))))
        assertNull(drop(head, 3000))
        assertNull(drop(intro(144)))
        assertNull(drop(head.copy(structure = Arrangement(0, List(180) {
            if (it == 96) kick.copy(impact = true) else bed
        }))))
        val busy = tail.copy(structure = Arrangement(duration - 4000, List(16) { bed.copy(lead = .85f) }))
        assertNull(dropBlend(busy, head, duration, 32000, 15000, duration))
    }

    @Test fun rejectedBaseCannotSkipTheFirstLine() {
        val head = intro(100, 1).copy(grid = grid.copy(phraseMs = 1500.0), edge = null)
        val out = tail.copy(grid = grid, edge = null)
        assertEquals(1500L, planBlend(grid, head.grid, duration, duration, options)!!.cueMs)
        assertEquals(0L, musicalBlend(out, head, duration, duration, options)!!.cueMs)
    }

    @Test fun downbeatsLineUpWhenTheFileEndsBetweenBars() {
        val end = duration - 900
        val out = tail.copy(grid = grid, edge = null)
        val head = intro(160).copy(edge = null)
        val p = musicalBlend(out, head, end, end, options)!!
        assertTrue(p.bars >= 4)
        assertEquals(0L, (p.startMs - p.cueMs) % 2000)
        assertEquals(end, p.startMs + p.lengthMs)
    }

    @Test fun midrangeFollowsTheLeadWithoutMovingTheBass() {
        val plan = Blend(duration - 4000, 0, 4000, swapMs = 2000, style = DjStyle.EQ)
        fun exchange(left: Float, right: Float): Double {
            val a = tail.copy(structure = Arrangement(plan.startMs, List(16) { bed.copy(lead = left) }))
            val b = intro(96).copy(structure = Arrangement(0, List(16) { bed.copy(lead = right) }))
            return leadExchange(DjTransition(a, b, plan), plan, 2000.0, 500.0)
        }
        assertEquals(2000.0, exchange(.1f, .1f), .01)
        assertTrue(exchange(.9f, .1f) > 2000)
        assertTrue(exchange(.1f, .9f) < 2000)
        assertEquals(2000L, plan.swapMs)
    }

    @Test fun shortEditsPlayFromTheBeginningOnEitherSideOfTheMix() {
        for (length in listOf(45000L, 59209L, 59999L)) {
            for ((from, to) in listOf(length to duration, duration to length)) {
                assertNull(djDurationReason(from, incoming = false))
                assertNull(djDurationReason(to, incoming = true))
                val settings = options.forPair(from, to)
                val p = musicalBlend(tail.copy(grid = grid, structure = null),
                    intro(96), from, from, settings)!!
                assertEquals(0L, p.cueMs)
                assertEquals(2, p.bars)
                assertTrue(p.lengthMs <= 4000)
            }
        }
        assertSame(options, options.forPair(60000, 60000))
    }

    @Test fun excludedDurationsExplainWhichTrackCannotMix() {
        assertEquals("Track is under 45 seconds", djDurationReason(44999, incoming = false))
        assertEquals("Next track is under 45 seconds", djDurationReason(44999, incoming = true))
        assertNull(planBlend(grid, grid, 44999, 44999, options))
        assertNull(djDurationReason(0, incoming = true))
        assertNull(djDurationReason(1200000, incoming = false))
        assertEquals("Track is over 20 minutes", djDurationReason(1200001, incoming = false))
    }

    @Test fun previewLeavesPreparationTimeAndRejectsChangedTracks() {
        val cue = DjPreview("a", "b", 90000)
        assertEquals(84000L, cue.target("a", "b"))
        assertNull(cue.target("a", "c"))
        assertNull(cue.target("b", "a"))
        assertEquals(0L, cue.copy(startMs = 4000).target("a", "b"))
    }

    @Test fun sourceClockTracksTheRampAndContinuation() {
        for (speed in listOf(.9f, 1f, 1.1f)) for (length in listOf(4000L, 16000L, 32000L)) {
            val atEnd = sourceElapsed(length, length, speed)
            assertEquals(length.toDouble(), overlapForSource(atEnd, speed).toDouble(), 1.0)
            assertEquals(atEnd + 500, sourceElapsed(length + 500, length, speed))
            val p = Blend(0, 0, length, speed)
            val intro = stretchIntro(ShortArray(300000), 8000, 1, 0, p, length)!!
            assertEquals(atEnd.toDouble(), intro.resumeUs / 1000.0, 1.0)
        }
    }
}
