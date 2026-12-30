package app.norppa.playback

import app.norppa.data.DjSettings
import kotlinx.serialization.Serializable
import kotlin.math.*

/** Quarter-second measurements in source time. A sustained, modulated mid band
 * suggests a vocal or lead, but is deliberately not treated as a separated stem. */
@Serializable
internal data class Section(
    val level: Float, val low: Float, val high: Float, val lead: Float,
    val change: Float, val impact: Boolean, val build: Boolean, val breakdown: Boolean = false,
)

@Serializable
internal data class Arrangement(val start: Long, val blocks: List<Section>) {
    fun at(ms: Long): Section? = if (ms < start) null else blocks.getOrNull(((ms - start) / 250).toInt())
}

internal fun arrangement(start: Long, size: Int, level: DoubleArray, bass: DoubleArray,
                         mid: DoubleArray, high: DoubleArray): Arrangement {
    val n = size / 50
    fun rms(a: DoubleArray) = DoubleArray(n) { i ->
        sqrt((i * 50 until i * 50 + 50).sumOf { a[it] * a[it] } / 50)
    }
    val energy = rms(level)
    val lows = rms(bass)
    val mids = rms(mid)
    val highs = rms(high)
    val ref = energy.sorted().getOrNull(n * 3 / 4)?.coerceAtLeast(.002) ?: .002
    fun mean(a: DoubleArray, at: Int, count: Int): Double {
        val range = max(0, at) until min(n, at + count)
        return if (range.isEmpty()) 0.0 else range.sumOf { a[it] } / range.count()
    }
    return Arrangement(start, List(n) { i ->
        val before = mean(energy, i - 4, 4)
        val after = mean(energy, i, 4)
        val kick = mean(lows, i, 3) - mean(lows, i - 4, 4)
        val change = (abs(after - before) + abs(kick) +
            abs(mean(highs, i, 4) - mean(highs, i - 4, 4))) / ref
        val sustain = (i * 50 until i * 50 + 50).count { mid[it] > .22 * ref } / 50.0
        val motion = abs(mids[i] - mids[max(0, i - 1)]) / ref
        val presence = mids[i] / (.24 * ref + lows[i] + highs[i])
        val lead = sustain * presence * (.65 + min(.55, 3 * motion))
        Section(energy[i].toFloat(), lows[i].toFloat(), highs[i].toFloat(),
            lead.coerceIn(0.0, 1.0).toFloat(), change.coerceAtMost(1.0).toFloat(),
            after > .7 * ref && kick > .22 * ref && after > 1.22 * before,
            i >= 8 && after > 1.25 * mean(energy, i - 8, 4) &&
                mean(highs, i, 4) > 1.35 * mean(highs, i - 8, 4),
            i >= 8 && after > .12 * ref && after < .70 * ref &&
                mean(lows, i, 4) < .45 * mean(lows, i - 8, 8))
    })
}

/** Compare legal phrases, short switches and a conservative native-speed fade.
 * Every candidate shares the same audible end and respects the listener's caps. */
internal fun musicalBlend(out: DjWindow?, into: DjWindow?, duration: Long, remaining: Long,
                          options: DjSettings): Blend? {
    val standard = standardBlend(out, into, duration, remaining, options) ?: return null
    if (!options.wild || options.bars != 0 || out == null || into == null) return standard
    return wildBlend(standard, out, into, duration, remaining, options)
}

private fun standardBlend(out: DjWindow?, into: DjWindow?, duration: Long, remaining: Long,
                          options: DjSettings): Blend? {
    val base = edgeBlend(out, into, duration, remaining, options) ?: return null
    val a = out?.structure ?: return base.styled(out, into)
    val b = into?.structure ?: return base.styled(out, into)
    val end = base.startMs + base.lengthMs
    val candidates = linkedSetOf(base)
    if (base.bars > 0) {
        for (bars in listOf(2, 4, 8).filter { it < base.bars }) {
            val shorter = planBlend(out.grid, into.grid, duration, remaining, options.copy(bars = bars), end)
            if (shorter != null && shorter.bars > 0) candidates += shorter
        }
    }
    // Beat alignment alone can enter a bar on the wrong kick. Compare the
    // next true downbeat without moving the audible end or cutting the intro.
    val downbeats = mutableSetOf<Blend>()
    val grid = out.grid
    val next = into.grid
    if (grid != null && next != null && grid.steady && next.steady) {
        for (p in candidates.toList()) {
            if (p.bars < 4 || abs(grid.bpm / next.bpm - p.speed) > .001) continue
            val offset = (p.cueMs - next.phraseMs) / p.speed
            val shift = (grid.phraseMs + offset - p.startMs).mod(grid.barMs).roundToLong()
            val aligned = if (shift <= 2 || grid.barMs - shift <= 2) p
                else p.copy(startMs = p.startMs + shift, lengthMs = p.lengthMs - shift)
            downbeats += aligned
            candidates += aligned
        }
    }
    val available = minOf(duration / 3, remaining - (duration - end) - 1500)
    val cue = minOf(options.trimSeconds * 1000L, into.edge?.quietMs ?: 0L)
    if (available >= 3500 && out.edge != null && into.edge != null) {
        pivotBlend(out, into, end, cue, available, duration)?.let { candidates += it }
        if (base.pivotMs == null && !base.adaptive) {
            candidates += Blend(end - 3500, cue, 3500, adaptive = true)
        }
    }
    val lead = minOf(out.exitLeadMs, options.trimSeconds * 1000L)
    // An active final phrase should stay in front. Repetitions and stripped
    // endings already have their own measured exit lead.
    // A single midrange spike in a decaying tail isn't a sustained lead.
    fun hasLead(ms: Long) = (a.at(ms)?.lead ?: 0f) > .6f
    fun active(ms: Long, section: Section) = section.build || section.impact ||
        (hasLead(ms) && (hasLead(ms - 250) || hasLead(ms + 250)))
    val protectedTail = lead == 0L && (end - 4000 until end step 250).any { ms ->
        a.at(ms)?.let { active(ms, it) } == true
    }
    // A soft intro can take several bars to arrive. Compare both decks with
    // their own typical level so two equally quiet sections don't win on gap.
    fun Arrangement.reference() = blocks.map { it.level }.sorted().let {
        it.getOrNull(it.size * 3 / 4)?.coerceAtLeast(.002f) ?: .002f
    }
    val outRef = a.reference()
    val inRef = b.reference()
    var winner: Blend? = null
    var best = Double.NEGATIVE_INFINITY
    for (p in candidates) {
        // Do not advance to a phrase past an opening vocal or impact.
        if (p.cueMs > cue + 250 && (cue until p.cueMs step 250).any {
            val opening = b.at(it)
            opening != null && (opening.lead > .6 || opening.impact)
        }) continue
        val hand = handoverPoint(p, out.grid, lead)
        val switches = mutableSetOf((p.lengthMs * hand).roundToLong())
        if (p.pivotMs == null) {
            val step = out.grid?.barMs?.div(if (p.bars >= 4) 1 else 4) ?: 250.0
            for (shift in -2..2) switches += (p.lengthMs * hand + step * shift).roundToLong()
        }
        for (t in switches) {
            if (t.toDouble() !in p.lengthMs * .34..p.lengthMs * .82) continue
            val left = a.at(p.startMs + t) ?: continue
            val right = b.at(p.cueMs + sourceElapsed(t, p.lengthMs, p.speed)) ?: continue
            val early = if (protectedTail) (p.lengthMs - t - 1700).coerceAtLeast(0L) / 1000.0 else 0.0
            var clashes = 0.0
            var weightSum = 0.0
            var protected = 0.0
            var vocalClash = 0.0
            var leadRun = 0
            var longestRun = 0
            for (ms in 0L until p.lengthMs step 250) {
                val x = a.at(p.startMs + ms) ?: continue
                val y = b.at(p.cueMs + sourceElapsed(ms, p.lengthMs, p.speed)) ?: continue
                // Only simultaneous foreground bands compete. Distant beats
                // have already been suppressed by the deck EQ.
                val distance = (ms - t) / 750.0
                val weight = 1.0 / (1 + distance * distance)
                weightSum += weight
                if (x.lead > .55 && y.lead > .55) {
                    vocalClash += weight
                    if (abs(ms - t) <= 1500) longestRun = max(longestRun, ++leadRun)
                } else leadRun = 0
                clashes += weight * (x.lead * y.lead + min(x.high, y.high) + min(x.low, y.low))
                if (ms >= t && active(p.startMs + ms, x)) protected += .23
                if (ms < t && y.impact) clashes += weight
            }
            val overlap = clashes / weightSum.coerceAtLeast(1.0)
            val outgoing = left.level / outRef
            val incoming = right.level / inRef
            val dip = (.75 - max(outgoing, incoming)).coerceAtLeast(0.0)
            val levelGap = abs(ln((left.level + .004) / (right.level + .004)))
            val score = when {
                p.bars > 0 -> 3.2 + ln(p.bars.toDouble()) * .45
                p.pulse -> 2.85
                p.pivotMs != null -> 2.4
                else -> .0
            } + (if (left.breakdown && left.lead < .45) .55 else 0.0) + right.change * .6 + left.change * .3 + (if (right.impact) .85 else 0.0) -
                min(1.6, vocalClash * .55) - overlap * 1.5 - dip * 3 - early - protected - levelGap * .48 - abs(p.speed - 1) * 4 -
                abs(hand - t.toDouble() / p.lengthMs) * 1.6
            val musicalScore = score + (if (p in downbeats) .65 else 0.0) -
                (longestRun - 2).coerceAtLeast(0) * .55
            if (musicalScore > best) {
                best = musicalScore
                winner = p.copy(swapMs = t, filtered = p.filtered && left.lead < .6)
            }
        }
    }
    if (base.bars > 0 && options.bars == 0) {
        val vocal = vocalOverlay(base, out, into, end, available, options.trimSeconds * 1000L)
        if (vocal != null && vocal.score > best) return vocal.plan
    }
    // Keep an established phrase or vocal mix. A single shared downbeat can
    // otherwise bridge a tempo change without stretching either track.
    if (options.bars == 0 && (winner?.bars ?: 0) == 0 && winner?.pulse != true) {
        dropBlend(out, into, end, available, options.trimSeconds * 1000L, duration)?.let { return it.chooseExit(out, into, duration, available) }
    }
    // A rejected phrase must never become the fallback when no switch scored.
    return winner?.styled(out, into, available)?.chooseExit(out, into, duration, available) ?: if (base.cueMs <= cue) base.styled(out, into, available)
        else Blend(duration - 3500, 0, 3500)
}

/** When the last sustained sound dies before the chosen transient, move
 * the overlap forward in the incoming track by starting it earlier. Keep
 * the outgoing endpoint, cue and decoder continuation on the same clock. */
private fun Blend.styled(out: DjWindow?, into: DjWindow?, available: Long = lengthMs): Blend {
    if (pivotMs == null && !adaptive) return this
    val tail = out?.edge ?: return this
    if (into?.edge == null) return this
    val t = pivotMs ?: swapMs ?: (lengthMs * .65).roundToLong()
    val end = startMs + lengthMs
    val sections = out.structure
    if (sections != null) {
        val ending = sections.window(end - 8000, end)
        val levels = ending.map { it.level }.sorted()
        val ref = max(tail.energy, levels.getOrNull(levels.size * 3 / 4)?.toDouble() ?: 0.0)
        // Search backwards so a quiet break followed by a final hit or
        // vocal never counts as a fade. Keep a little of the decay audible.
        val last = ending.indexOfLast { it.level > ref * .65 || it.impact || it.build || it.lead > .6 }
        if (last >= 0 && ending.size - last >= 4) {
            val release = end - 8000 + (last + 1) * 250L
            val advance = (startMs + t - release).coerceIn(0L, (available - lengthMs).coerceAtLeast(0L))
            if (advance > 0) {
                val hand = (release - startMs + advance).coerceIn(500L, t.coerceAtLeast(500L))
                // Recheck the new passage. The original effect was chosen
                // against an ending that may already be silent.
                return copy(startMs = startMs - advance, lengthMs = lengthMs + advance,
                    pivotMs = null, swapMs = hand).effectAt(out, into, hand, shifted = true)
            }
        }
    }
    return effectAt(out, into, t, shifted = false)
}

private fun Blend.effectAt(out: DjWindow, into: DjWindow, t: Long, shifted: Boolean): Blend {
    val tail = requireNotNull(out.edge)
    val head = requireNotNull(into.edge)
    val left = out.structure?.at(startMs + t)
    val right = into.structure?.at(cueMs + t)
    // Evaluate the material the delay will actually repeat and what it
    // would cover, including vocals that begin just after the cut.
    val beat = ((out.grid?.barMs ?: 2000.0) / 4).roundToLong()
    val send = out.structure?.window(startMs + t - beat, startMs + t).orEmpty()
    val landing = into.structure?.window(cueMs + t, cueMs + t + beat).orEmpty()
    val busy = send.any { it.lead > .55 || it.build } || landing.any { it.lead > .55 || it.impact }
    val space = !busy && (left?.lead ?: 0f) < .55 && (right?.lead ?: 0f) < .55
    val style = when {
        (pivotMs != null || shifted) && space && right?.impact != true && head.energy <= tail.energy * 1.6 &&
            (out.grid?.confidence ?: 0.0) >= .47 && lengthMs - t >= beat &&
            (left == null || left.level > tail.energy * .35) -> DjStyle.ECHO
        shifted && space && left != null && right != null && left.level > .001 &&
            left.low < left.level * .45 && right.low > right.level * .6 -> DjStyle.SWEEP
        shifted || pivotMs != null || busy -> DjStyle.EQ
        space && left != null && right != null && left.level > .001 && right.level > .001 -> DjStyle.SWEEP
        else -> return this
    }
    return copy(style = style, filtered = style == DjStyle.ECHO, adaptive = false, swapMs = t,
        pivotMs = if (style == DjStyle.ECHO) t else pivotMs)
}

private fun Arrangement.window(from: Long, until: Long) =
    (from until until step 250).mapNotNull { at(it) }

private data class ScoredOverlay(val plan: Blend, val score: Double)

/** Find a sustained bass entrance and work backwards by whole bars. A
 * detached opening call should not outweigh the phrase leading to the drop. */
private fun vocalOverlay(
    base: Blend, out: DjWindow, into: DjWindow, end: Long, available: Long, trim: Long,
): ScoredOverlay? {
    val grid = out.grid ?: return null
    val next = into.grid ?: return null
    val a = out.structure ?: return null
    val b = into.structure ?: return null
    if (abs(grid.bpm / next.bpm - base.speed) > .001) return null
    val origin = base.cueMs
    val bar = next.barMs
    val earliest = minOf(origin, into.edge?.quietMs ?: 0L)
    val dropBar = (1..16).firstOrNull { n ->
        val at = origin + (n * bar).roundToLong()
        val attack = b.window(at - 250, at + 251)
        if (attack.none { it.impact }) return@firstOrNull false
        val before = b.window(at - bar.roundToLong(), at - 350)
        val after = b.window(at, at + (bar / 2).roundToLong())
        after.size >= 2 && after.map { it.low }.average() > 1.8 * before.map { it.low }.average()
    } ?: return null
    val drop = origin + (dropBar * bar).roundToLong()
    if (b.window(earliest, drop - 400).any { it.impact }) return null
    var best: ScoredOverlay? = null
    for (bars in listOf(1, 2, 4, 8, 16)) {
        if (bars > dropBar || bars > base.bars) break
        val downbeat = origin + ((dropBar - bars) * bar).roundToLong()
        val cue = if (bars == dropBar) earliest else downbeat
        val length = overlapForSource(drop - cue, base.speed)
        if (cue > trim || length !in 1500L..minOf(32000L, available)) continue
        val phrase = b.window(downbeat, drop - 350)
        val leads = phrase.count { it.lead > .45f }
        if (leads < 3 || phrase.take(3).none { it.lead > .45f }) continue
        // Avoid cutting into an uninterrupted line. Reward a fresh onset
        // after a quieter interval, especially when an isolated tag precedes it.
        val preceding = b.window(cue - (bar / 2).roundToLong(), cue)
        if (bars < dropBar && preceding.takeLast(2).any { it.lead > .45f }) continue
        val fresh = bars < dropBar && preceding.none { it.lead > .4f }
        val start = end - length
        val bed = a.window(start, end)
        if (bed.size < 5 || bed.takeLast(5).any { it.build || it.impact }) continue
        val before = a.window(start - grid.barMs.roundToLong(), start + length / 2)
            .map { it.low }.average()
        val after = bed.takeLast(minOf(6, bed.size / 2)).map { it.low }.average()
        if (!before.isFinite() || before < .03 || after >= before * .5) continue
        if (bed.count { it.lead > .6f } > bed.size / 5) continue
        var clashes = 0
        var run = 0
        for (elapsed in 0L until length step 125) {
            val x = a.at(start + elapsed)
            val y = b.at(cue + sourceElapsed(elapsed, length, base.speed))
            if (x != null && y != null && x.lead > .5f && y.lead > .5f) {
                clashes++
                run++
                if (run >= 5) break
            } else run = 0
        }
        if (run >= 5 || clashes * 750 > length) continue
        val density = leads.toDouble() / phrase.size
        val score = 4.2 + density * 2 + (if (fresh) .95 else 0.0) +
            .16 * ln(bars.toDouble()) - .07 * clashes - abs(base.speed - 1) * 4
        if (score > (best?.score ?: Double.NEGATIVE_INFINITY)) {
            val plan = base.copy(startMs = start, cueMs = cue, lengthMs = length,
                bars = bars, swapMs = length, style = DjStyle.VOCAL)
            best = ScoredOverlay(plan, score)
        }
    }
    return best
}
