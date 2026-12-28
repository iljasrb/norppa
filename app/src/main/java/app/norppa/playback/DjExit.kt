package app.norppa.playback

import kotlin.math.*

/** A roll needs a repeatable drum hit. A brake needs a strong landing and
 * room for the pitch dive. Never decorate a stretched phrase or a quiet fade. */
internal fun Blend.chooseExit(out: DjWindow, into: DjWindow, duration: Long): Blend {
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
    fun clear(span: Long, roll: Boolean = false): Boolean {
        if (hand < span + 100) return false
        for (t in hit - span until startMs + lengthMs step 125) {
            val x = a.at(t) ?: return false
            if (x.lead > .5 || x.build || (x.impact && !(roll && t < hit - span + 250))) return false
        }
        return true
    }
    // Anchor the slice just before a measured attack, even if the outgoing
    // grid has drifted. Either deck can supply the two-beat reference.
    val periods = listOfNotNull(grid, into.grid).filter { it.confidence >= .47 }.map { it.barMs / 4 }
    val rollBeat = tail.attacks.map { (hit - (duration - tail.quietMs - it) + 6) / 2 }
        .filter { it in 300L..700L && periods.any { p -> abs(it - p) <= p * .10 } }
        .minByOrNull { n -> periods.minOf { abs(it - n) } }
    if (rollBeat != null && clear(2 * rollBeat, roll = true) &&
        (a.at(hit - 2 * rollBeat + 10)?.level ?: 0f) > tail.energy * .55 &&
        (entry - 2 * rollBeat until entry step 125).all { (b.at(it)?.lead ?: 1f) < .5 }) {
        return copy(style = DjStyle.ROLL, filtered = false, rollBeatMs = rollBeat)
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
internal class DjExit(private val roll: Boolean, private val handMs: Long, private val beatMs: Long) {
    private val history = ShortArray((beatMs * 48 + 2).toInt() * 2)
    private var written = 0
    private var rate = 0
    private var beat = 0
    private var start = 0
    private var fade = 0
    private var bypass = false

    fun configure(hz: Int) {
        if (rate == hz) return
        if (rate != 0 || hz !in 8000..48000) bypass = true
        rate = hz
        beat = (beatMs * hz / 1000.0).roundToInt()
        start = (handMs * hz / 1000.0).roundToInt() - if (roll) 2 * beat else beat
        fade = hz / 250
    }

    fun sample(frame: Int, channel: Int, dry: Double): Double {
        val t = frame - start
        if (bypass || t < 0) return dry
        if (t >= (if (roll) 2 * beat else beat)) return 0.0
        // A discontinuity inside the recording window invalidates the effect.
        if (t > written && written < beat) {
            bypass = true
            return dry
        }
        if (t < beat) {
            history[t * 2 + channel] = dry.toInt().toShort()
            written = max(written, t + 1)
        }
        if (!roll) {
            // Integrate speed 1 - u². Interpolate behind the live write head.
            val u = t.toDouble() / beat
            val read = t * (1 - u * u / 3)
            val i = read.toInt()
            val x = history[2 * i + channel].toDouble()
            val y = history[2 * min(i + 1, t) + channel].toDouble()
            return (x + (y - x) * (read - i)) * (1 - smoothStep(u, .65, 1.0))
        }
        // Two half beats, two quarters, four eighths. Divide the complete
        // span so rounding at odd tempos never accumulates across repeats.
        val section = when {
            t < beat -> 0
            t < beat + beat / 2 -> beat
            else -> beat + beat / 2
        }
        val count = if (section > beat) 4 else 2
        val span = if (section == 0) beat else if (section == beat) beat / 2 else beat - beat / 2
        val local = t - section
        val repeat = local * count / span
        val offset = local - (repeat * span + count - 1) / count
        val remaining = ((repeat + 1) * span + count - 1) / count - local
        val edge = if (t < fade) remaining else min(offset, remaining)
        val gain = min(1.0, edge.toDouble() / fade)
        return history[offset * 2 + channel] * gain
    }
}
