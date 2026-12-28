package app.norppa.playback

import kotlin.math.*

/** A roll needs a repeatable drum hit. A brake needs a strong landing and
 * room for the pitch dive. Never decorate a stretched phrase or a quiet fade. */
internal fun Blend.chooseExit(out: DjWindow, into: DjWindow, duration: Long, available: Long): Blend {
    val hand = swapMs ?: return this
    if (style != DjStyle.DROP && (pivotMs == null || style != DjStyle.EQ && style != DjStyle.ECHO)) return this
    val a = out.structure ?: return this
    val b = into.structure ?: return this
    val tail = out.edge ?: return this
    val head = into.edge ?: return this
    val grid = out.grid
    val beat = exitBeat(grid, into.grid)
    val hit = startMs + hand
    val entry = cueMs + hand
    val approach = (entry - beat until entry + 501 step 125).map { b.at(it) ?: return this }
    if (approach.any { it.lead > .5 }) return this
    val attack = head.attacks.take(6).any { abs(head.quietMs + it - entry) <= 35 }
    val landing = approach.takeLast(5)
    val impact = style == DjStyle.DROP || landing.any { it.impact }
    if (!impact && !attack || landing.maxOf { it.level } < head.energy * .7) return this
    fun clear(span: Long, roll: Boolean = false, landingMs: Long = hit): Boolean {
        if (hand < span + 100) return false
        for (t in landingMs - span until startMs + lengthMs step 125) {
            val x = a.at(t) ?: return false
            if (x.lead > .5 || x.build || (x.impact && !(roll && t < landingMs - span + 250))) return false
        }
        return true
    }
    // Start on a real outgoing beat and land on a measured incoming downbeat.
    // Move the overlap, never stretch the roll to fill an arbitrary gap.
    val next = into.grid
    if (grid != null && next != null && min(grid.confidence, next.confidence) >= .5 && attack) {
        fun error(ms: Long, g: BeatGrid, unit: Double): Double {
            val phase = (ms - g.phraseMs) / unit
            return abs(phase - round(phase)) * unit
        }
        val target = exitBeat(next, null)
        val span = beat + target
        val capture = tail.attacks.map { duration - tail.quietMs - it }
            .filter { error(it, grid, grid.barMs / 4) <= 25 }
            .minByOrNull { abs(it + span - hit) }
        if (capture != null && target <= beat + 10 && error(entry, next, next.barMs) <= 20 &&
            head.attacks.any { abs(head.quietMs + it - entry) <= 10 }) {
            val shift = capture + span - hit
            if (abs(shift) <= 200 && lengthMs - shift in (hand + 750)..available &&
                clear(span, roll = true, landingMs = hit + shift) &&
                (a.at(capture)?.level ?: 0f) > tail.energy * .55 &&
                (entry - span until entry step 125).all { (b.at(it)?.lead ?: 1f) < .5 }) {
                return copy(startMs = startMs + shift, lengthMs = lengthMs - shift,
                    style = DjStyle.ROLL, filtered = false, rollBeatMs = beat)
            }
        }
    }
    val mismatch = grid != null && into.grid != null && abs(tempoRatio(grid, into.grid) - 1) > .10
    if (grid != null && (impact || mismatch && attack) && clear(beat) &&
        (a.at(hit - beat)?.level ?: 0f) > tail.energy * .7) {
        return copy(style = DjStyle.BRAKE, filtered = false)
    }
    return this
}

internal fun exitBeat(out: BeatGrid?, into: BeatGrid?) =
    (((out ?: into)?.barMs ?: 2000.0) / 4).roundToLong().coerceIn(300L, 700L)

/** Only the outgoing deck changes. Index by output time so buffer boundaries
 * cannot move the cut. History is allocated once, before the audio callback. */
internal class DjExit(private val roll: Boolean, private val handMs: Long, private val beatMs: Long,
                      private val targetMs: Long = beatMs) {
    private val boundaries = IntArray(9)
    // Keep a short piece before the attack to join the end of each loop
    // directly to the next start, without attenuating the attack itself.
    private val history = ShortArray(((beatMs + 2) * 48 + 2).toInt() * 2)
    private var written = 0
    private var rate = 0
    private var beat = 0
    private var start = 0
    private var cut = 0
    private var splice = 0
    private var pre = 0
    private var bypass = false

    fun configure(hz: Int) {
        if (rate == hz) return
        if (rate != 0 || hz !in 8000..48000) bypass = true
        rate = hz
        beat = (beatMs * hz / 1000.0).roundToInt()
        cut = (handMs * hz / 1000.0).roundToInt()
        // Integrate a linear change in beat length across the middle beat.
        // The first half beat and final four eighths stay on their own grids.
        if (roll) {
            for (i in boundaries.indices) {
                val pos = when {
                    i <= 2 -> i * .5
                    i <= 4 -> 1 + (i - 2) * .25
                    else -> 1.5 + (i - 4) * .125
                }
                val ramp = (pos - .5).coerceIn(0.0, 1.0)
                val ms = pos * beatMs + (targetMs - beatMs) * (.5 * ramp * ramp + max(0.0, pos - 1.5))
                boundaries[i] = (ms * hz / 1000).roundToInt()
            }
        }
        start = cut - if (roll) boundaries.last() else beat
        splice = hz / 500
        pre = if (roll) min(splice, start.coerceAtLeast(0)) else 0
    }

    fun sample(frame: Int, channel: Int, dry: Double, incoming: Double): Double {
        if (frame >= cut) return incoming
        val t = frame - start
        if (t < -pre) return dry
        val at = t + pre
        if (at > written && written < beat + pre) bypass = true
        if (!bypass && t < beat) {
            history[at * 2 + channel] = dry.toInt().toShort()
            written = max(written, at + 1)
        }
        if (t < 0) return dry
        val outgoing = when {
            bypass -> dry
            roll -> repeatSlice(t, channel)
            else -> brake(t, channel)
        }
        val remaining = cut - frame
        return if (remaining >= splice) outgoing else join(outgoing, incoming, remaining)
    }

    private fun join(a: Double, b: Double, remaining: Int): Double {
        val u = 1.0 - remaining.toDouble() / splice
        return a + (b - a) * u * u * (3 - 2 * u)
    }

    private fun brake(t: Int, channel: Int): Double {
        // Constant platter deceleration. Integrating speed 1 - t/beat
        // lowers pitch by an octave at halfway and reaches zero at the cut.
        val read = t * (1.0 - .5 * t / beat)
        val i = read.toInt()
        val x = history[2 * i + channel].toDouble()
        val y = history[2 * min(i + 1, t) + channel].toDouble()
        return x + (y - x) * (read - i)
    }

    private fun repeatSlice(t: Int, channel: Int): Double {
        var i = 1
        while (t >= boundaries[i]) i++
        val offset = t - boundaries[i - 1]
        val remaining = boundaries[i] - t
        val x = history[(pre + offset) * 2 + channel].toDouble()
        if (remaining > pre || i == boundaries.lastIndex) return x
        val next = history[(pre - remaining) * 2 + channel].toDouble()
        return join(x, next, remaining)
    }
}
