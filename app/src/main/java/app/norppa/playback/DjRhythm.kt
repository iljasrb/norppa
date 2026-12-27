package app.norppa.playback

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * A breakdown can dominate the full analysis window. Look for an independent run
 * of kicks right at the boundary. Attack times run inward on both sides.
 * A local pulse supports a short mix, never a phrase cut or a long stretch.
 */
internal fun DjWindow.withLocalPulse(duration: Long, outro: Boolean): DjWindow {
    if (grid != null && grid.confidence >= .47) return this
    val audio = edge ?: return this
    val hits = audio.attacks.sorted()
    if (hits.size < 6) return this
    var best = 0.0
    var pulse: BeatGrid? = null
    for (i in hits.indices) {
        if (hits[i] > 1700) break
        for (j in i + 5 until hits.size) {
            val span = hits[j] - hits[i]
            if (span < 1650) continue
            for (steps in 5..minOf(26, span / 260)) {
                val period = span.toDouble() / steps
                if (period !in 260.0..800.0) continue
                val tolerance = minOf(30.0, period * .065)
                var matched = 0
                var residual = 0.0
                var last = -1
                var gap = false
                for (n in i..j) {
                    val beat = ((hits[n] - hits[i]) / period).roundToInt()
                    val error = abs(hits[n] - hits[i] - period * beat)
                    if (error > tolerance || beat == last) continue
                    if (beat - last > 2) gap = true
                    last = beat
                    matched++
                    residual += error
                }
                val coverage = matched.toDouble() / (steps + 1)
                if (gap || matched < 6 || coverage < .78 || matched * 2 < j - i + 1) continue
                val precision = 1 - residual / (matched * tolerance)
                if (precision < .55) continue
                val score = matched * coverage * precision / (1 + hits[i] / 4000.0)
                if (score <= best) continue
                best = score
                val inward = audio.quietMs + hits[i]
                val phase = if (outro) duration - inward else inward
                pulse = BeatGrid(60000 / period, phase.toDouble(), .49 + .08 * precision, 0.0,
                    audio.energy, dense = grid?.dense == true, key = grid?.key)
            }
        }
    }
    return pulse?.let { copy(grid = it) } ?: this
}

/** A single rhythmic handover for incompatible tempos. Align an actual attack on
 * one side with a measured beat on the other. Prefer accents that leave room for
 * an entrance and a tail. Never move the end or skip to a later vocal phrase. */
internal fun pivotBlend(
    out: DjWindow, into: DjWindow, end: Long, cue: Long, available: Long, duration: Long,
): Blend? {
    val tail = out.edge ?: return null
    val head = into.edge ?: return null
    val a = out.grid?.takeIf { it.confidence >= .47 }
    val b = into.grid?.takeIf { it.confidence >= .47 }
    val tailPadding = tail.quietMs - (duration - end)
    val headPadding = head.quietMs - cue
    val dense = a?.dense == true || b?.dense == true || minOf(tail.bassShare, head.bassShare) > .52
    val target = (((a ?: b)?.barMs ?: 1800.0) * if (dense) 2 else 3).coerceIn(3200.0, 7200.0)
    val echo = a?.steady == true && (dense || b == null)
    var best = Double.POSITIVE_INFINITY
    var result: Blend? = null

    fun consider(exit: Long, entry: Long, penalty: Double) {
        val length = exit + entry
        if (length !in 2400L..available || exit - tailPadding < 750 || entry - headPadding < 850) return
        // A distant transient must not pull the foreground away from a live ending.
        if (exit - tailPadding > out.exitLeadMs.coerceIn(2200L, 4000L)) return
        if (length - tailPadding - headPadding > 8000) return
        val fraction = entry.toDouble() / length
        if (fraction !in 0.36..0.79) return
        val score = abs(length - tailPadding - headPadding - target) / target +
            1.5 * abs(fraction - .61) + penalty
        if (score >= best) return
        best = score
        result = Blend(end - length, cue, length, filtered = echo, pivotMs = entry)
    }

    // Measured downbeats outrank subdivisions. Only project a grid over its
    // observed eight-second edge, and keep a real onset on at least one deck.
    fun beats(grid: BeatGrid, boundary: Long, backwards: Boolean, visit: (Long, Double) -> Unit) {
        val period = grid.barMs / 4
        val nearest = ((boundary - grid.phraseMs) / period).roundToInt()
        val edge = if (backwards) tail else head
        val padding = if (backwards) tailPadding else headPadding
        // Drums often disappear into a measured outro. Continue their pulse
        // only if at least three earlier hits confirm the predicted phase.
        val confirmedOutro = backwards && out.exitLeadMs > 0 && tail.attacks.count {
            val beats = (boundary - padding - it - grid.phraseMs) / period
            abs(beats - beats.roundToInt()) * period <= 35
        } >= 3
        for (i in 0..32) {
            val beat = nearest + if (backwards) -i else i
            val time = grid.phraseMs + beat * period
            val delta = (if (backwards) boundary - time else time - boundary).roundToLong()
            if (delta > 8000) break
            if (delta < 0) continue
            val hit = edge.attacks.minByOrNull { abs(it + padding - delta) }
                ?.takeIf { abs(it + padding - delta) <= 40 }
            val penalty = if (beat % 4 == 0 && grid.steady) 0.0 else .13
            if (hit != null) visit(padding + hit, penalty)
            else if (grid.confidence >= .58 || confirmedOutro) visit(delta, penalty + .28)
        }
    }

    if (a != null) beats(a, end, true) { exit, penalty ->
        head.attacks.forEachIndexed { rank, attack ->
            consider(exit, headPadding + attack, penalty + rank * .018)
        }
    }
    if (b != null) beats(b, cue, false) { entry, penalty ->
        tail.attacks.forEachIndexed { rank, attack ->
            consider(tailPadding + attack, entry, penalty + rank * .018)
        }
    }
    // A real pair of attacks can anchor a cut even when neither tempo holds.
    // Rank by onset strength and timing, without projecting an invented grid.
    if (result == null) {
        for ((i, entry) in head.attacks.withIndex()) {
            for ((j, exit) in tail.attacks.withIndex()) {
                consider(tailPadding + exit, headPadding + entry, (i + j) * .035)
            }
        }
    }
    // A drumless ending can still leave a pocket for a strong incoming hit.
    if (result == null && out.structure != null) {
        for ((rank, entry) in head.attacks.take(8).withIndex()) {
            for (exit in 850L..2100L step 125L) {
                val section = out.structure.at(end - tailPadding - exit) ?: continue
                if (section.build || section.impact || section.lead > .6f) continue
                consider(tailPadding + exit, headPadding + entry, rank * .04 + section.lead + section.low)
            }
        }
    }
    return result
}

