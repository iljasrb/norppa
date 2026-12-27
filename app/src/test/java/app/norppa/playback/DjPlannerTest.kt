package app.norppa.playback

import app.norppa.data.DjSettings
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class DjPlannerTest {
    private val dj = DjSettings(enabled = true)
    private fun grid(bpm: Int) = BeatGrid(bpm.toDouble(), 0.0, .92, .23, .1)
    private fun plan(a: Int, b: Int, settings: DjSettings = dj) =
        planBlend(grid(a), grid(b), 192000, 70000, settings)!!

    @Test fun defaultsAndDeadlines() {
        assertFalse(DjSettings().enabled)
        assertNull(planBlend(grid(150), grid(160), 192000, 50000, DjSettings()))
        assertNull(planBlend(grid(150), grid(160), 192000, 4000, dj))
        assertNull(planBlend(grid(150), grid(160), 24000, 20000, dj))
    }

    @Test fun longHardstyleTransition() {
        val blend = plan(150, 160)
        assertEquals(16, blend.bars)
        assertEquals(25600L, blend.lengthMs)
        assertEquals(.9375f, blend.speed, .00001f)
        assertEquals(0L, blend.cueMs)
        assertEquals(8, plan(150, 160, dj.copy(bars = 8)).bars)
    }

    @Test fun safetyLimitsAndHalfTime() {
        assertTrue(plan(150, 160, dj.copy(tempoPercent = 4)).filtered)
        assertEquals(1f, plan(174, 87).speed)
        assertTrue(plan(174, 128).filtered)
        val full = planBlend(grid(150).copy(phraseMs = 900.0), grid(150).copy(phraseMs = 1200.0),
            190000, 50000, dj.copy(trimSeconds = 0))!!
        assertEquals(0, full.cueMs)
        assertEquals(190000, full.startMs + full.lengthMs)
    }

    @Test fun detectsPulseAndRejectsNoise() {
        for (bpm in listOf(128, 150, 160, 174)) {
            val energy = DoubleArray(8000)
            for (beat in 0..79) {
                val at = 30 + (beat * 12000.0 / bpm).toInt()
                for (i in at..at + 4) energy[i] = if (beat % 16 == 0) 1.0 else .5
            }
            val result = analyzeBeats(energy, energy, 12000)!!
            assertEquals(bpm.toDouble(), result.bpm, .18)
            assertTrue(result.steady)
            assertEquals(12150.0, result.phraseMs, 20.0)
        }
        val random = Random(42)
        val noise = DoubleArray(6000) { random.nextDouble() }
        assertNull(analyzeBeats(noise, noise, 0))
        assertNull(analyzeBeats(DoubleArray(4000), DoubleArray(4000), 0))
    }

    @Test fun avoidsCompetingDenseSectionsAndDistantKeys() {
        val dense = grid(150).copy(dense = true)
        assertEquals(2, planBlend(dense, dense, 192000, 70000, dj)!!.bars)
        assertEquals(2, planBlend(grid(150).copy(key = 1), grid(155).copy(key = 6), 192000, 70000, dj)!!.bars)
        val silent = grid(150).copy(activeStartMs = 5500)
        val mix = planBlend(grid(150), silent, 192000, 70000, dj)!!
        assertEquals(6400L, mix.cueMs)
        assertNull(TonalSample().key(44100))
    }

    @Test fun weakEvidenceNeverCutsOrStretches() {
        val weak = grid(150).copy(confidence = .56, phraseMs = 900.0)
        val late = grid(150).copy(activeStartMs = 15500)
        for ((out, into) in listOf(weak to grid(155), grid(155) to weak, grid(155) to late, null to null)) {
            val blend = planBlend(out, into, 190000, 50000, dj)!!
            assertEquals(Blend(186500, 0, 3500), blend)
        }
    }

    @Test fun curvesStayBoundedAndMeetBothEndpoints() {
        for (energy in listOf(.001, .1, 1.0)) {
            val curve = BlendCurve(.1, energy)
            var left = 1f
            var right = 0f
            for (step in 0..1000) {
                val angle = curve.angle(step / 1000.0)
                val a = curve.outgoing(angle)
                val b = curve.incoming(angle)
                assertTrue(a in 0f..left && b in right..1f)
                assertTrue(a + b <= 1.25f)
                left = a
                right = b
            }
            assertEquals(0f, left, .00001f)
            assertEquals(1f, right, .00001f)
        }
    }

    @Test fun neverShortensAnAudibleEndingToFitTheGrid() {
        for (phase in 0..6000 step 127) {
            val out = grid(150).copy(phraseMs = phase.toDouble(), activeEndMs = 180000)
            val blend = planBlend(out, grid(155), 192000, 70000, dj)!!
            assertTrue(blend.bars > 0)
            assertEquals(192000L, blend.startMs + blend.lengthMs)
            assertTrue(blend.lengthMs <= 32000)
        }
    }

    @Test fun uncertainPhrasesCanStillShareAPulse() {
        val edge = AudioEdge(0, .2, .5, emptyList())
        val a = DjWindow(grid(128).copy(phraseMs = 191339.2, confidence = .636), edge)
        val b = DjWindow(grid(128).copy(phraseMs = 4788.0, confidence = .513), edge)
        val plan = edgeBlend(a, b, 235906, 24000, dj)!!
        assertTrue(plan.pulse)
        assertEquals(1f, plan.speed)
        assertEquals(235906, plan.startMs + plan.lengthMs)
        assertEquals(0, plan.cueMs)
        val beats = (plan.startMs + b.grid!!.phraseMs - a.grid!!.phraseMs) / (60000.0 / 128)
        assertEquals(kotlin.math.round(beats), beats, .002)
    }

    @Test fun missingTempoUsesActualAttacksWithoutChangingSpeed() {
        val a = DjWindow(null, AudioEdge(0, .1, .6, listOf(1600)))
        val b = DjWindow(null, AudioEdge(0, .2, .5, listOf(1650)))
        val blend = edgeBlend(a, b, 190000, 20000, dj)!!
        assertFalse(blend.adaptive)
        assertEquals(1650L, blend.pivotMs)
        assertEquals(3250, blend.lengthMs)
        assertEquals(1f, blend.speed)
        assertEquals(190000, blend.startMs + blend.lengthMs)
        assertNull(audioEdge(DoubleArray(2000), DoubleArray(2000), true))
    }

    @Test fun endingDetectorRejectsComebacksAndChangesOverRepeatedKicks() {
        val bar = 320
        val kicks = DoubleArray(6 * bar) { if (it % 80 < 10) .9 else .1 }
        val steady = DoubleArray(kicks.size) { .3 }
        val stripped = DoubleArray(kicks.size) { if (it >= bar * 3) .12 else .4 }
        val returning = stripped.copyOf().apply { fill(.5, 5 * bar) }
        val melody = steady.copyOf().apply { fill(.6, 5 * bar + 150, 5 * bar + 200) }
        fun lead(full: DoubleArray, bass: DoubleArray, high: DoubleArray) =
            exitLead(full, bass, high, full.size, grid(150))
        assertTrue(lead(stripped, stripped, stripped) > 0L)
        assertTrue(lead(steady, kicks, steady) > 0L)
        assertEquals(0L, lead(steady, kicks, melody))
        assertEquals(0L, lead(returning, stripped, stripped))
        assertEquals(0L, lead(steady, steady, steady))
    }
}
