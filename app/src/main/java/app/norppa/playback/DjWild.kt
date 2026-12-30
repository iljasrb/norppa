package app.norppa.playback

import app.norppa.data.DjSettings
import kotlin.math.abs
import kotlin.math.roundToLong

/** Keep the standard plan whenever the measured edges don't support a more abrupt exchange. */
internal fun wildBlend(
    standard: Blend, out: DjWindow, into: DjWindow, duration: Long, remaining: Long, options: DjSettings,
): Blend {
    val trim = options.trimSeconds * 1000L
    if (trim >= 15000) {
        val quiet = minOf(trim, out.edge?.quietMs ?: 0L)
        longBlend(out, into, duration, duration - quiet, remaining)?.let { return it }
        wildDrop(out, into, duration, duration - quiet, remaining)?.let { return it }
    }
    if (standard.style == DjStyle.VOCAL || standard.style == DjStyle.ROLL) return standard
    val tail = out.structure ?: return standard
    val head = into.structure ?: return standard
    val end = duration - minOf(trim, out.edge?.quietMs ?: 0L)

    val a = out.grid?.takeIf { it.steady } ?: return standard
    val b = into.grid?.takeIf { it.steady } ?: return standard
    val ratio = a.bpm / b.bpm
    // Large tempo changes share a single measured attack at native speed.
    val pivot = standard.pivotMs
    if (pivot != null && abs(tempoRatio(a, b) - 1) > .10 && standard.speed == 1f) {
        val landing = standard.cueMs + pivot
        val exit = standard.startMs + pivot
        val edge = into.edge ?: return standard
        if (edge.attacks.none { abs(edge.quietMs + it - landing) <= 25 }) return standard
        if ((exit - 500 until end step 125).any {
                val s = tail.at(it)
                s == null || s.lead > .45 || s.build || s.impact
            }) return standard
        if ((0L until landing + 250 step 125).any {
                val s = head.at(it)
                s == null || s.lead > .45 || (it < landing - 250 && s.impact)
            }) return standard
        if ((head.at(landing)?.level ?: 0f) >= edge.energy * .8) {
            return standard.copy(style = DjStyle.CUT, swapMs = pivot, filtered = false)
        }
    }

    // If the opening kick was flagged as an impact, the normal scorer may
    // have rejected a phrase to avoid skipping it. Try a zero-cue phrase
    // only when the opening is itself a downbeat on a steady drum bed.
    val phrase = if (standard.bars == 0 && !standard.pulse && b.activeStartMs == 0L &&
        abs(b.phraseMs - (b.phraseMs / b.barMs).roundToLong() * b.barMs) <= 20 &&
        head.at(0)?.impact == true && abs(ratio - 1) <= .08 &&
        (0L until 4000 step 250).all { (head.at(it)?.lead ?: 1f) < .45 }) {
        planBlend(a, b.copy(phraseMs = 0.0), duration, remaining,
            options.copy(bars = 8, trimSeconds = 0), end) ?: return standard
    } else standard
    if (phrase.bars < 4 || abs(ratio - phrase.speed) > .001) return standard
    val target = phrase.swapMs ?: (phrase.lengthMs * .6).roundToLong()
    // Find a shared bar before tempo recovery. Never move a bass swap across a lead.
    val first = ((phrase.startMs + target - a.phraseMs) / a.barMs).roundToLong()
    for (bar in listOf(first, first - 1, first + 1)) {
        val t = (a.phraseMs + bar * a.barMs).roundToLong() - phrase.startMs
        if (t < phrase.lengthMs * .4 || t > phrase.lengthMs * .75 || t < a.barMs * 1.5) continue
        val entry = phrase.cueMs + sourceElapsed(t, phrase.lengthMs, phrase.speed)
        val downbeat = b.phraseMs + ((entry - b.phraseMs) / b.barMs).roundToLong() * b.barMs
        if (abs(entry - downbeat) > 25) continue
        val beat = (a.barMs / 4).roundToLong()
        if ((t - beat * 3..t + beat * 3 step 125).any { ms ->
                !tail.clearForSwap(phrase.startMs + ms, a) ||
                    !head.clearForSwap(phrase.cueMs + sourceElapsed(ms, phrase.lengthMs, phrase.speed), b)
            }) continue
        if (phrase !== standard && (0L until phrase.lengthMs step 250).any { ms ->
                val x = tail.at(phrase.startMs + ms)
                val y = head.at(sourceElapsed(ms, phrase.lengthMs, phrase.speed))
                x == null || y == null || x.lead > .45 || y.lead > .45 || x.build || y.build
            }) continue
        val old = tail.at(phrase.startMs + t - a.barMs.roundToLong()) ?: continue
        val fresh = head.at(entry) ?: continue
        if (old.low < .025 || fresh.low < .025 || fresh.level / old.level !in .6f..1.65f) continue
        return phrase.copy(style = DjStyle.BASS_SWAP, swapMs = t)
    }
    return standard
}

private fun Arrangement.clearForSwap(time: Long, grid: BeatGrid): Boolean {
    val s = at(time) ?: return false
    if (s.lead >= .45 || s.build) return false
    if (!s.impact) return true
    // A repeated kick can trip the quarter-second impact detector.
    // Keep isolated changes protected, including a real drop.
    return listOf(-1, 1).all { n ->
        val nearby = at(time + (grid.barMs * n).roundToLong())
        nearby != null && nearby.impact && abs(nearby.low - s.low) < .015
    }
}
