package app.norppa.playback

import app.norppa.data.DjSettings
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class DjRhythmTest {
    private val options = DjSettings(enabled = true)
    private val duration = 180000L
    private val edge = AudioEdge(0, .2, .6, listOf(500, 1000, 1500, 2000, 3000, 3500, 4000))
    private val tail = DjWindow(BeatGrid(120.0, 0.0, .88, .2, .2, dense = true), edge)
    private val head = DjWindow(BeatGrid(160.0, 0.0, .9, .18, .2), edge.copy(attacks = (1..15).map { it * 375 }))
    private val plan = edgeBlend(tail, head, duration, duration, options)!!
    private val pair = DjTransition(tail, head, plan)
    private val handover = handoverPoint(plan, tail.grid, 0)
    private val left = DjEq(pair, plan, handover, false)
    private val right = DjEq(pair, plan, handover, true)

    @Test fun missingKickStillSupportsAShortMix() {
        val window = DjWindow(null, edge)
        val a = window.withLocalPulse(duration, true)
        val b = window.withLocalPulse(duration, false)
        assertEquals(120.0, a.grid!!.bpm, .1)
        assertFalse(a.grid.steady)
        assertTrue(edgeBlend(a, b, duration, duration, options)!!.pulse)
        val loose = window.copy(edge = edge.copy(attacks = listOf(40, 350, 1040, 1520, 1800, 2660, 3540)))
        assertNull(loose.withLocalPulse(duration, false).grid)
    }

    @Test fun incompatibleTemposMeetOnAnAttackAtNativeSpeed() {
        assertEquals(pair, Json.decodeFromString<DjTransition>(Json.encodeToString(pair)))
        val pivot = plan.pivotMs!!
        assertTrue(pivot.toInt() in head.edge!!.attacks)
        assertTrue((plan.lengthMs - pivot).toInt() in edge.attacks)
        assertEquals(duration, plan.startMs + plan.lengthMs)
        assertEquals(1f, plan.speed)
        assertFalse(plan.adaptive)
        assertEquals(1f, left.bass(handover, .5))
        assertEquals(0f, right.bass(handover, .5))
        assertEquals(250, left.echo(handover))
        assertEquals(0, right.echo(handover))
        assertNotNull(edgeBlend(tail, head.copy(grid = null), duration, duration, options)!!.pivotMs)
    }

    @Test fun distantAttackCannotTakeOverAnActiveEnding() {
        val distant = DjWindow(null, edge.copy(attacks = listOf(5700, 5960, 6510)))
        val blend = edgeBlend(distant, head, duration, duration, options)!!
        assertNull(blend.pivotMs)
        assertEquals(duration, blend.startMs + blend.lengthMs)
    }

    @Test fun oneForegroundPerBandWithNoDeepHoles() {
        val curve = BlendCurve(.2, .2, true)
        for (i in 0..1000) {
            val mix = i / 1000.0
            val angle = curve.angle(mix)
            fun checkBand(out: Float, into: Float) {
                val a = curve.outgoing(angle) * (1 - out)
                val b = curve.incoming(angle) * (1 - into)
                assertTrue("power at $mix", a*a + b*b in .35f..1.02f)
                assertTrue("double foreground at $mix", minOf(a, b) < .6f)
            }
            checkBand(left.highs(mix), right.highs(mix))
            checkBand(left.mids(mix), right.mids(mix))
        }
        assertTrue(left.highs(.5) > left.mids(.5))
        assertTrue(right.highs(.5) < right.mids(.5))
    }

}
