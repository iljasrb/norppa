package app.norppa.playback

import app.norppa.data.DjSettings
import kotlin.math.abs
import kotlin.math.round
import org.junit.Assert.*
import org.junit.Test

class DjPhraseTest {
    @Test fun softIntroLandsOnTheBeatBeforeTheOutgoingRhythmDiesAway() {
        val grid = BeatGrid(112.59, 49618.8, .91, .175, .38)
        val next = BeatGrid(115.81, 568.1, .92, .226, .44, activeStartMs = 500)
        val full = Section(.55f, .32f, .09f, .15f, .1f, false, false)
        val soft = full.copy(level = .12f, low = .04f, high = .02f)
        val out = DjWindow(grid, null, structure = Arrangement(43189, List(256) {
            when {
                it == 241 -> soft.copy(lead = .84f)
                it >= 236 -> soft
                else -> full
            }
        }))
        val into = DjWindow(next, null, structure = Arrangement(0, List(256) {
            when (it) {
                in 0..33 -> soft
                in 34..37 -> full.copy(impact = true, change = 1f)
                else -> full
            }
        }))
        val plan = musicalBlend(out, into, 107166, 107166, DjSettings(enabled = true))!!
        assertEquals(8, plan.bars)
        val swap = requireNotNull(plan.swapMs)
        assertTrue(plan.startMs + swap < 102189)
        assertTrue(plan.cueMs + swap * plan.speed in 8500f..9500f)
        val beats = (plan.startMs + swap - grid.phraseMs) / (grid.barMs / 4)
        assertTrue(abs(beats - round(beats)) < .005)
        assertEquals(grid.bpm, next.bpm * plan.speed, .001)
        assertEquals(107166L, plan.startMs + plan.lengthMs)
    }
}
