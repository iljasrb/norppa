package app.norppa.playback

import app.norppa.data.DjSettings
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*
import app.norppa.data.djJson
import org.junit.Assert.*
import org.junit.Test

class DjStyleTest {
    private val edge = AudioEdge(0, .1, .6, listOf(1600))
    private val options = DjSettings(enabled = true)
    private val duration = 180000L
    private val hz = 16000
    private fun choose(a: DjWindow, b: DjWindow) = musicalBlend(a, b, duration, duration, options)!!

    @Test fun oldPreferencesKeepOnlyEnabled() {
        val old = """{"enabled":true,"tempoPercent":0,"bars":16,"trimSeconds":0,"smartShuffle":true}"""
        assertEquals(options, djJson.decodeFromString<DjSettings>(old))
    }

    @Test fun gridlessHitsLandAtFullGainWithoutStretch() {
        val out = DjWindow(null, edge)
        val head = DjWindow(null, edge.copy(attacks = listOf(2035)))
        val plan = choose(out, head)
        assertEquals(DjStyle.EQ, plan.style)
        assertEquals(2035L, plan.pivotMs)
        assertEquals(duration, plan.startMs + plan.lengthMs)
        assertEquals(1f, plan.speed)
        val pcm = render(out, head, plan, { 0 }, { if (it == 2035 * 16) 15000 else 0 })
        assertEquals(15000.0, pcm[2035 * 16].toDouble(), 12.0)
    }

    @Test fun echoLetsTheNextTrackRiseThroughTheRepeats() {
        for (tempo in listOf(90.0, 120.0, 160.0)) {
            val beat = (60000 / tempo).roundToInt()
            val out = DjWindow(BeatGrid(tempo, 0.0, .9, .3, .1), edge)
            val head = DjWindow(null, edge)
            for (tail in listOf(beat, 4 * beat)) {
                val hand = 2200
                val length = (hand + tail).toLong()
                val plan = Blend(duration - length, 0, length, filtered = true,
                    pivotMs = hand.toLong(), swapMs = hand.toLong(), style = DjStyle.ECHO)
                for (freq in listOf(60, 900, 6000)) {
                    val pcm = render(out, head, plan, { 0 }, { (9000 * sin(2 * PI * it * freq / hz)).toInt() })
                    fun level(ms: Int): Double {
                        val end = ms * 16
                        return (end - 320 until end).maxOf { abs(pcm[it].toInt()) } / 9000.0
                    }
                    val onBeat = level(hand)
                    assertTrue(level(hand - beat) < .25)
                    assertTrue(onBeat in .25.. .75)
                    assertTrue(level(hand + beat / 2) > onBeat)
                    assertTrue(level(hand + tail) > .98)
                }
            }
        }
    }

    @Test fun delayedMidrangeSurvivesTheCutAndDecays() {
        val out = DjWindow(BeatGrid(120.0, 0.0, .9, .3, .1), edge)
        val head = DjWindow(null, edge.copy(attacks = listOf(2100)))
        val plan = choose(out, head)
        assertEquals(DjStyle.ECHO, plan.style)
        val pivot = requireNotNull(plan.pivotMs).toInt() * 16
        val pcm = render(out, head, plan, { if (it == pivot - 3200) 24000 else 0 }, { 0 })
        val first = pcm[pivot + 800].toInt()
        assertTrue(first > 2500)
        assertTrue(pcm[pivot + 4800].toInt() in 500 until first)
        assertEquals(0, pcm.last().toInt())
    }

    @Test fun sustainedTracksExchangeBandsAndFinishDry() {
        val blocks = List(48) { Section(.1f, .04f, .02f, .1f, .05f, false, false) }
        val pad = DjWindow(null, edge.copy(attacks = emptyList()), structure = Arrangement(0, blocks))
        val out = pad.copy(structure = Arrangement(duration - 12000, blocks))
        val plan = choose(out, pad)
        assertEquals(DjStyle.SWEEP, plan.style)
        fun energy(hz: Int): Double {
            val pcm = render(out, pad, plan, { 0 }, { (10000 * sin(2 * PI * it * hz / this.hz)).toInt() })
            val at = requireNotNull(plan.swapMs).toInt() * 16
            assertEquals((10000 * sin(2 * PI * pcm.lastIndex * hz / this.hz)), pcm.last().toDouble(), 5.0)
            return (at - 400 until at).sumOf { pcm[it].toDouble().pow(2) }
        }
        assertTrue(energy(100) > 4 * energy(6000))
    }

    @Test fun pickupKeepsTheOutgoingBassAndFavorsCenteredMidsUntilTheDrop() {
        val grid = BeatGrid(120.0, 0.0, .92, .23, .2)
        val bed = Section(.4f, .3f, .04f, .1f, 0f, false, false)
        val pickup = bed.copy(level = .2f, low = .06f, lead = .55f)
        val a = DjWindow(grid, null, structure = Arrangement(duration - 40000, List(160) {
            if (it >= 144) bed.copy(level = .08f, low = .03f) else bed
        }))
        val b = DjWindow(grid, null, structure = Arrangement(0, List(160) {
            when {
                it < 32 -> pickup
                it == 32 -> bed.copy(impact = true)
                else -> bed
            }
        }))
        val plan = choose(a, b)
        assertEquals(DjStyle.VOCAL, plan.style)
        assertEquals(4, plan.bars)
        assertEquals(8000L, plan.swapMs)
        assertEquals(duration, plan.startMs + plan.swapMs!!)
        fun tone(i: Int, f: Int) = (8000 * sin(2 * PI * i * f / hz)).toInt()
        fun rms(f: Int, incoming: Boolean): Double {
            val pcm = render(a, b, plan, { if (incoming) 0 else tone(it, f) },
                { if (incoming) tone(it, f) else 0 })
            return sqrt((hz * 3 until hz * 4).sumOf { pcm[it].toDouble().pow(2) } / hz)
        }
        assertTrue(rms(900, true) > 3 * rms(50, true))
        assertTrue(rms(50, false) > 5300)
        val clash = a.copy(structure = Arrangement(duration - 40000, List(160) { bed.copy(lead = .85f) }))
        assertNotEquals(DjStyle.VOCAL, choose(clash, b).style)
    }

    @Test fun fourBarDropLandsAtFileBoundaryWithTempoRecoveryAndPickup() {
        val out = BeatGrid(112.57036, 64537.0, .91, .22, .39)
        val next = BeatGrid(115.80776, 568.1, .90, .26, .41, activeStartMs = 500)
        val bed = Section(.5f, .4f, .06f, .15f, .1f, false, false)
        val tail = DjWindow(out, edge, structure = Arrangement(58189, List(195) { i ->
            when (i) {
                179, 181 -> bed.copy(low = .1f, lead = .86f)
                in 176..194 -> bed.copy(level = .12f, low = .04f)
                else -> bed
            }
        }))
        val head = DjWindow(next, edge.copy(quietMs = 205), structure = Arrangement(0, List(180) { i ->
            when (i) {
                in 0..33 -> bed.copy(low = .09f, lead = .54f)
                in 34..36 -> bed.copy(impact = true)
                else -> bed
            }
        }))
        val plan = musicalBlend(tail, head, 107166, 107166, options)!!
        assertEquals(DjStyle.VOCAL, plan.style)
        assertEquals(205L, plan.cueMs)
        assertEquals(107166L, plan.startMs + plan.swapMs!!)
        val intro = stretchIntro(ShortArray(10 * hz), hz, 1, 0, plan, plan.lengthMs)!!
        assertEquals(8858000.0, intro.resumeUs.toDouble(), 1000.0)
        val beeps = render(tail, head, plan, { 9000 }, { 0 })
        assertTrue(beeps[(103000 - plan.startMs).toInt() * 16] > 8500)
        val pickup = render(tail, head, plan, { 0 }, { (8000 * sin(2 * PI * it * 900 / hz)).toInt() })
        assertTrue((4 * hz until 5 * hz).maxOf { abs(pickup[it].toInt()) } > 4000)
        assertNull(musicalBlend(tail, head, 107166, 2400, options))
    }

    @Test fun picksTheConnectedLeadPhraseAcrossDifferentIntroLengths() {
        val grid = BeatGrid(120.0, 0.0, .92, .23, .2)
        val bed = Section(.4f, .3f, .04f, .1f, 0f, false, false)
        val tail = DjWindow(grid, null, structure = Arrangement(duration - 40000, List(160) {
            if (it >= 152) bed.copy(level = .08f, low = .03f) else bed
        }))
        for (bars in listOf(1, 2, 4, 8)) {
            val cue = 4 * 1000L
            val drop = cue + bars * 2000L
            val head = DjWindow(grid, null, structure = Arrangement(0, List(160) { i ->
                val time = i * 250L
                when {
                    time < 750 -> bed.copy(low = .08f, lead = .8f)
                    time < cue -> bed.copy(low = .04f, lead = .05f)
                    time < drop -> bed.copy(low = .07f, lead = .65f)
                    time == drop -> bed.copy(impact = true)
                    else -> bed
                }
            }))
            val plan = choose(tail, head)
            assertEquals(DjStyle.VOCAL, plan.style)
            assertEquals(bars, plan.bars)
            assertEquals(cue, plan.cueMs)
            assertEquals(duration, plan.startMs + plan.lengthMs)
            val source = ShortArray((drop.toInt() + 100) * 16) { if (it < cue * 16) 12000 else 0 }
            val intro = stretchIntro(source, hz, 1, 0, plan, plan.lengthMs)!!
            assertTrue(intro.data.all { it.toInt() == 0 })
            assertEquals(drop * 1000, intro.resumeUs)
        }
    }

    @Test fun echoAvoidsAnIncomingLeadAfterTheHit() {
        val out = DjWindow(BeatGrid(120.0, 0.0, .95, .2, .1), edge)
        val first = Section(.2f, .05f, .02f, .1f, 0f, false, false)
        val head = DjWindow(null, edge.copy(attacks = listOf(2100)),
            structure = Arrangement(0, List(20) { if (it == 9) first.copy(lead = .9f) else first }))
        assertEquals(DjStyle.EQ, choose(out, head).style)
    }

    @Test fun fadingEndingHandsOverBeforeSilenceWithGradualMidrange() {
        val full = Section(.3f, .15f, .08f, .15f, .1f, false, false)
        val quiet = full.copy(level = .002f, low = .001f)
        val tail = DjWindow(null, edge, structure = Arrangement(duration - 8000, List(32) {
            if (it >= 20) quiet else full
        }))
        val head = DjWindow(null, edge.copy(attacks = listOf(1900)),
            structure = Arrangement(0, List(32) { full }))
        val plan = choose(tail, head)
        assertEquals(DjStyle.EQ, plan.style)
        assertEquals(duration, plan.startMs + plan.lengthMs)
        assertEquals(duration - 3000, plan.startMs + plan.swapMs!!)
        val signal = render(tail, head, plan, { 0 }, { (9000 * sin(2 * PI * it * 1000 / hz)).toInt() })
        fun peak(offset: Int): Int {
            val at = (plan.swapMs.toInt() + offset) * 16
            return (at until at + 160).maxOf { abs(signal[it].toInt()) }
        }
        assertTrue(peak(-500) > 800)
        assertTrue(peak(-200) > peak(-500))
        assertTrue(peak(0) > peak(-200))
        assertTrue(peak(700) > 8900)
        val late = musicalBlend(tail, head, duration, 5200, options)!!
        assertTrue(late.startMs >= duration - 3700)
    }

    private fun render(a: DjWindow, b: DjWindow, plan: Blend, x: (Int) -> Int, y: (Int) -> Int): ShortArray {
        val size = plan.lengthMs.toInt() * 16
        val intro = DjIntro(ShortArray(size) { y(it).toShort() }, hz, 1, plan.lengthMs * 1000)
        val mixer = DjMixer(DjTransition(a, b, plan), plan, intro, handoverPoint(plan, a.grid, 0))
        val buffer = ByteBuffer.allocate(size * 2).order(ByteOrder.LITTLE_ENDIAN)
        repeat(size) { buffer.putShort(x(it).toShort()) }
        buffer.flip()
        val result = mixer.render(buffer, hz, 1, plan.startMs * 1000)
        return ShortArray(size) { result.short }
    }
}
