package app.norppa.playback

import app.norppa.data.DjSettings
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.serialization.Serializable

@Serializable
internal data class DjWindow(
    val grid: BeatGrid?,
    val edge: AudioEdge?,
    val exitLeadMs: Long = 0,
    val structure: Arrangement? = null,
    val sourceDurationMs: Long = 0L,
    val phrases: Phrases? = null,
    val loudness: Double? = null,
)

/** The outer eight audible seconds. Times run inward from the file boundary. */
@Serializable
internal data class AudioEdge(
    val quietMs: Long,
    val energy: Double,
    val bassShare: Double,
    val attacks: List<Int>,
)

internal fun audioEdge(level: DoubleArray, bass: DoubleArray, outro: Boolean): AudioEdge? {
    if (level.size < 1600 || level.size != bass.size) return null
    val gate = .0005
    fun at(i: Int) = if (outro) level.lastIndex - i else i
    val first = level.indices.firstOrNull { level[at(it)] > gate } ?: return null
    // Leave a margin around the first audible sample, including decoder padding.
    val quiet = (first - 20).coerceAtLeast(0)
    val size = minOf(1600, level.size - quiet)
    if (size < 400) return null
    var energy = 0.0
    var low = 0.0
    val envelope = DoubleArray(size)
    for (i in 0 until size) {
        val j = at(quiet + i)
        energy += level[j]
        low += bass[j]
        envelope[i] = level[j] + bass[j]
    }
    if (energy / size < .001) return null
    // Keep only separated transients, never samples. Measure rises in playback order.
    val rises = DoubleArray(size)
    for (i in 4 until size - 4) {
        val direction = if (outro) -1 else 1
        for (k in 1..4) rises[i] += envelope[i + direction * k] - envelope[i - direction * k]
    }
    val attacks = mutableListOf<Int>()
    val threshold = maxOf(rises.max() * .38, (energy + low) / size)
    for (i in rises.indices.filter { rises[it] > threshold }.sortedByDescending { rises[it] }) {
        val ms = i * FRAME_MS
        if (attacks.none { abs(it - ms) < 180 }) attacks.add(ms)
        if (attacks.size == 24) break
    }
    return AudioEdge(quiet * FRAME_MS.toLong(), energy / size, low / energy, attacks)
}

/** The decks can agree on pulse without agreeing on a downbeat. Keep the audible
 * boundaries intact and move the overlap start to align the two pulse trains. */
internal fun edgeBlend(
    out: DjWindow?, into: DjWindow?, duration: Long, remaining: Long, options: DjSettings,
): Blend? {
    val trim = options.trimSeconds * 1000L
    val paddingAtEnd = minOf(trim, out?.edge?.quietMs ?: 0L)
    val end = duration - paddingAtEnd
    val plan = planBlend(out?.grid, into?.grid, duration, remaining, options, end) ?: return null
    if (plan.bars > 0) return plan
    val tail = out?.edge ?: return plan
    val head = into?.edge ?: return plan
    val cue = minOf(trim, head.quietMs)
    val available = minOf(32000L, duration / 3, remaining - (duration - end) - 1500)
    if (available < 2200) return plan
    val a = out.grid
    val b = into.grid
    if (a != null && b != null && minOf(a.confidence, b.confidence) >= .47) {
        val ratio = tempoRatio(a, b)
        // A reliable pulse on one side permits a little more adjustment, but
        // never exceed the listener’s cap or stretch a weak pair aggressively.
        val limit = if (a.steady || b.steady) .085 else .06
        if (abs(ratio - 1) <= minOf(limit, options.tempoPercent / 100.0) + 1e-6) {
            val speed = if (abs(ratio - 1) < .001) 1.0 else ratio
            val beat = a.barMs / 4
            val origin = a.phraseMs - (b.phraseMs - cue) / speed
            val bars = if (options.bars == 2 || a.dense && b.dense || minOf(a.confidence, b.confidence) < .5) 2 else 4
            val target = minOf(available.toDouble(), bars * a.barMs)
            val start = (origin + kotlin.math.ceil((end - target - origin) / beat) * beat).roundToLong()
            if (end - start in 2200..available) {
                return Blend(start, cue, end - start, speed.toFloat(), pulse = true)
            }
        }
    }

    pivotBlend(out, into, end, cue, available, duration)?.let { return it }

    // Match prominent attacks near the handover even if the global tempo wanders.
    // Keep competing bass lines together briefly, let quieter tails ring out.
    val bassHeavy = minOf(tail.bassShare, head.bassShare) > .42
    val preferred = if (bassHeavy) 3200L else 5000L
    val target = minOf(available, preferred)
    val padding = tail.quietMs + head.quietMs - (duration - end) - cue
    var length = minOf(available, target + padding)
    var best = Double.MAX_VALUE
    for (exit in tail.attacks) for (entry in head.attacks) {
        val overlap = exit + entry + padding
        if (overlap !in 2200..available || abs(overlap - target - padding) > 900) continue
        val score = abs(exit - entry) * .75 + abs(overlap - target - padding)
        if (score < best) {
            length = overlap
            best = score
        }
    }
    return Blend(end - length, cue, length, filtered = true, adaptive = true)
}

/**
 * How far before the final audible frame can the incoming bass take over?
 * This changes the faders, never the end position. Compare the last bars with
 * their predecessors in three bands. A fill, a new lead or a returning kick
 * should keep the outgoing track in front.
 */
internal fun exitLead(
    level: DoubleArray, bass: DoubleArray, treble: DoubleArray, audibleFrames: Int, grid: BeatGrid?,
): Long {
    val bar = ((grid?.barMs ?: 2000.0) / FRAME_MS).roundToInt()
    if (audibleFrames < 6 * bar || bar < 32) return 0
    fun profile(values: DoubleArray, barsBack: Int): DoubleArray {
        val start = audibleFrames - (barsBack + 1) * bar
        return DoubleArray(32) { bin ->
            val from = start + bin * bar / 32
            val to = start + (bin + 1) * bar / 32
            var sum = 0.0
            for (i in from until to) sum += values[i]
            sum / (to - from)
        }
    }
    val bands = listOf(level, bass, treble).map { values -> List(6) { profile(values, it) } }
    // A sustained reduction across all bands with no later resurgence. A quiet
    // bridge followed by a final chorus fails the suffix check.
    for (count in 4 downTo 2) {
        val stripped = bands.all { bars ->
            val reference = (bars[count].average() + bars[count + 1].average()) / 2
            val tail = bars.take(count)
            reference > .0005 && tail.all { it.average() < reference * .66 } &&
                tail.zipWithNext().all { (later, earlier) -> later.average() <= earlier.average() * 1.12 } &&
                tail.all { it.max() < maxOf(bars[count].max(), bars[count + 1].max()) * .9 }
        }
        if (stripped) return (count - 1L) * bar * FRAME_MS
    }
    if (grid?.steady != true || grid.dense) return 0
    // Require three matching bars with actual rhythmic contrast. Steady sustained
    // notes, or a new sound over the same kick pattern, are insufficient.
    val low = bands[1][0]
    if (low.max() < low.average() * 1.55 || low.average() < .001) return 0
    val repeating = bands.all { bars ->
        (1..2).all { n ->
            val previous = bars[n]
            val difference = previous.indices.sumOf { abs(previous[it] - bars[0][it]) }
            difference < previous.sum() * .14 && previous.indices.all {
                bars[0][it] <= previous[it] * 1.35 + previous.average() * .12
            }
        }
    }
    return if (repeating) bar * FRAME_MS.toLong() else 0
}

internal fun handoverPoint(plan: Blend, out: BeatGrid?, leadMs: Long): Double {
    plan.swapMs?.let { return it.toDouble() / plan.lengthMs }
    plan.pivotMs?.let { return it.toDouble() / plan.lengthMs }
    val target = if (leadMs > 0) (1.0 - leadMs.toDouble() / plan.lengthMs).coerceIn(.4, .65) else .68
    if (out == null || (!plan.pulse && plan.bars == 0)) return target
    val time = plan.startMs + plan.lengthMs * target
    val unit = if (plan.bars >= 4) out.barMs else out.barMs / 4
    val nearest = out.phraseMs + ((time - out.phraseMs) / unit).roundToLong() * unit
    return ((nearest - plan.startMs) / plan.lengthMs).takeIf { it in 0.35..0.78 } ?: target
}
