package app.norppa.playback

import app.norppa.data.DjSettings
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class DjTransitionTest {
    private val options = DjSettings(enabled = true)
    private val duration = 107166L
    private val out = DjWindow(BeatGrid(112.57, 64537.0, .91, .22, .39), null)
    private val into = DjWindow(BeatGrid(115.81, 568.0, .90, .26, .41), null)
    private val full = edgeBlend(out, into, duration, duration, options)!!

    @Test fun cachedMixSurvivesRestartAndLateSeeks() {
        val transition = DjTransition(out, into, full)
        val restored = Json.decodeFromString<DjTransition>(Json.encodeToString(transition))
        assertEquals(transition, restored)
        assertEquals(8, full.bars)
        assertEquals(.972f, full.speed, .001f)
        assertEquals(full, restored.forPosition(duration, 3000, options))
        val shorter = restored.forPosition(duration, duration - 9000, options)!!
        assertTrue(shorter.lengthMs < full.lengthMs)
        assertTrue(shorter.startMs >= duration - 7500)
        assertEquals(duration, shorter.startMs + shorter.lengthMs)
        assertNull(restored.forPosition(duration, duration - 2400, options))
        assertEquals(full, restored.forPosition(duration, 0, options))
    }

    @Test fun identityIncludesOrderVariantsDurationAndMixControls() {
        fun key(settings: DjSettings) = transitionKey("a:mp3", "b:hls", duration, settings)
        val expected = key(options)
        assertNotEquals(expected, transitionKey("b:hls", "a:mp3", duration, options))
        assertNotEquals(expected, transitionKey("a:hls", "b:hls", duration, options))
        assertNotEquals(expected, transitionKey("a:mp3", "b:hls", duration + 500, options))
        assertNotEquals(expected, key(options.copy(bars = 4)))
        assertNotEquals(expected, key(options.copy(trimSeconds = 0)))
        assertNotEquals(expected, key(options.copy(tempoPercent = 0)))
    }

    @Test fun competingArrangementsReceiveMoreEqThanSparseSections() {
        val light = DjTransition(out, into, full)
        val dense = light.copy(tail = out.copy(grid = out.grid!!.copy(dense = true)),
            head = into.copy(grid = into.grid!!.copy(dense = true)))
        assertTrue(dense.midDepth > light.midDepth)
        assertTrue(dense.highDepth > light.highDepth)
        assertTrue(dense.midDepth <= 1f && dense.highDepth <= 1f)
    }

    @Test fun eqUsesEachDeckSourceClockAndLeavesIncomingAudioFlat() {
        val transition = DjTransition(out, into, full)
        val left = DjEq(transition, full, .6, incoming = false)
        val right = DjEq(transition, full, .6, incoming = true)
        for (elapsed in 0L..full.lengthMs step 20) {
            val a = left.progress(full.startMs + elapsed)
            val b = right.progress(full.cueMs + (elapsed * full.speed).toLong())
            assertEquals(a, b, .0001)
            assertEquals(1f, left.bass(a, left.mix(a)) + right.bass(b, right.mix(b)), .003f)
        }
        assertEquals(0f, left.mids(0.0))
        assertEquals(0f, left.highs(0.0))
        assertTrue(right.highs(.48) < right.mids(.48))
        assertEquals(0f, right.bass(1.0, 1.0))
        assertEquals(0f, right.mids(1.0))
        assertEquals(0f, right.highs(1.0))
        assertEquals(0, right.echo(1.0))
    }
}
