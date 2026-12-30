package app.norppa.playback

import kotlin.math.*
import kotlinx.serialization.Serializable

internal enum class Mark { DROP, ENTRY, PHRASE }

/** A bar line where one deck can take over. [leadBeats] counts the thin beats before it. */
@Serializable
internal data class Landing(val atMs: Double, val kind: Mark, val leadBeats: Int = 0, val rise: Double = 0.0, val clarity: Double = 1.0,
    val loudness: Double? = null)

@Serializable
internal data class Phrases(val beatMs: Double, val marks: List<Landing>)

/** Kick onsets on 5 ms frames. Clipping keeps a loud fill from outvoting the steady kicks. */
private fun kickOnsets(kick: DoubleArray): DoubleArray {
    val rise = DoubleArray(kick.size)
    for (i in 4 until kick.size - 3) {
        var sum = 0.0
        for (j in 0..3) sum += kick[i + j] - kick[i - 1 - j]
        rise[i] = max(0.0, sum)
    }
    val peaks = rise.indices.filter { it in 1 until rise.lastIndex && rise[it] > rise[it - 1] && rise[it] >= rise[it + 1] }
        .map { rise[it] }.sorted()
    if (peaks.isEmpty()) return rise
    val cap = peaks[(peaks.size * .9).toInt().coerceAtMost(peaks.lastIndex)] * .5
    // Bass notes between the kicks carry no useful timing.
    for (i in rise.indices) rise[i] = if (rise[i] < cap * .5) 0.0 else min(rise[i], cap)
    return rise
}

private fun DoubleArray.near(at: Double): Double {
    val i = floor(at).toInt()
    if (i < 0 || i + 1 >= size) return 0.0
    return this[i] + (at - i) * (this[i + 1] - this[i])
}

/** Refit the tempo over the whole window. The coarse grid can drift by a
 * noticeable part of a beat before it reaches a drop a minute away. */
private fun fitBeats(onsets: DoubleArray, bpm: Double): Pair<Double, Double>? {
    val total = onsets.sum()
    if (total <= 0) return null
    var best = 0.0
    var period = 0.0
    var phase = 0.0
    val coarse = 12000 / bpm
    for (step in -150..150) {
        val p = coarse * (1 + step * .00003)
        val turn = 2 * PI / p
        val cr = cos(turn)
        val ci = sin(turn)
        var re = 1.0
        var im = 0.0
        var x = 0.0
        var y = 0.0
        for (value in onsets) {
            x += value * re
            y += value * im
            val next = re * cr - im * ci
            im = re * ci + im * cr
            re = next
        }
        val size = hypot(x, y)
        if (size > best) {
            best = size
            period = p
            phase = (atan2(y, x) / turn).mod(p)
        }
    }
    return if (best / total < .1) null else period to phase
}

private fun median(values: List<Double>) = values.sorted().let { if (it.isEmpty()) 0.0 else it[it.size / 2] }

/** Dance music changes on 32-beat lines. Find them from every change in the
 * window, then classify the lines where the kick and bass return or run out. */
internal fun findPhrases(
    level: DoubleArray, bass: DoubleArray, mid: DoubleArray, high: DoubleArray, kick: DoubleArray, power: DoubleArray, size: Int, startMs: Long, bpm: Double,
): Phrases? {
    val onsets = kickOnsets(kick.copyOf(size))
    val (period, phase) = fitBeats(onsets, bpm) ?: return null
    val count = ((size - phase) / period).toInt()
    if (count < 48) return null
    fun beats(values: DoubleArray) = DoubleArray(count) { i ->
        val from = (phase + i * period - 2).roundToInt().coerceAtLeast(0)
        val to = (phase + (i + 1) * period - 2).roundToInt().coerceAtMost(size)
        var sum = 0.0
        for (j in from until to) sum += values[j] * values[j]
        sqrt(sum / (to - from).coerceAtLeast(1))
    }
    val low = beats(bass)
    val full = low.sorted()[count * 4 / 5]
    val whole = beats(level)
    val loud = whole.sorted()[count * 4 / 5]
    val bands = listOf(low, whole, beats(high))
    val typical = listOf(full, loud, bands[2].sorted()[count * 4 / 5]).map { it + 1e-6 }
    fun mean(values: DoubleArray, from: Int, to: Int): Double {
        var sum = 0.0
        for (i in max(0, from) until min(count, to)) sum += values[i]
        return sum / (min(count, to) - max(0, from)).coerceAtLeast(1)
    }
    val novelty = DoubleArray(count) { i ->
        if (i < 4 || i > count - 4) 0.0 else bands.indices.sumOf { b ->
            abs(mean(bands[b], i, i + 8) - mean(bands[b], i - 8, i)) / typical[b]
        }
    }
    // Sixteen-beat lines share the same section changes at half the weight.
    val votes = DoubleArray(32)
    for (i in novelty.indices) votes[i % 32] += novelty[i]
    val line = (0 until 32).maxBy { votes[it] + .5 * votes[(it + 16) % 32] + .25 * (votes[(it + 8) % 32] + votes[(it + 24) % 32]) }

    // A soft pickup note blurs the averages by a beat. The kick itself settles which one it is.
    val origin = listOf(line, line + 1, line - 1).maxBy { o ->
        // Compare with the same beat one bar earlier, so the kick pattern itself cancels out.
        fun changed(i: Int) = if (i < 4) 0.0 else abs(low[i] - low[i - 4]) / typical[0]
        (o.mod(16) until count step 16).sumOf { i ->
            if (i < 1) 0.0 else novelty[i] * (changed(i) - changed(i - 1)).coerceAtLeast(0.0)
        }
    }.mod(32)

    fun strong(i: Int) = low[i] > full * .62
    // Correct small tempo drift around the landing from the nearby kicks.
    fun kickAt(beat: Int, forward: Boolean): Double {
        val range = if (forward) beat until beat + 16 else beat - 16 until beat
        val shift = (-8..8).maxBy { s -> range.sumOf { onsets.near(phase + it * period + s) } - abs(s) * 1e-9 }
        fun score(s: Int) = range.sumOf { onsets.near(phase + it * period + s) }
        val a = score(shift - 1)
        val b = score(shift)
        val c = score(shift + 1)
        val curve = a - 2 * b + c
        val fine = if (curve < 0) (.5 * (a - c) / curve).coerceIn(-.5, .5) else 0.0
        return phase + beat * period + shift + fine
    }

    // The share of kick energy that falls on the beat. Breaks and edits score low.
    fun clarity(first: Double, beat: Int, forward: Boolean): Double {
        val range = if (forward) 0 until min(16, count - beat) else -min(16, beat) until 0
        val hits = range.sumOf { n -> (-3..3).sumOf { onsets.near(first + n * period + it) } }
        val from = (first + range.first * period).toInt().coerceAtLeast(0)
        val to = (first + (range.last + 1) * period).toInt().coerceAtMost(size)
        var total = 0.0
        for (i in from until to) total += onsets[i]
        return if (total > 0) hits / total else 0.0
    }
    // The low end of a kick swells tens of milliseconds after its audible click, and by a
    // different amount in every song. Average the beats and land on the click.
    val clickMid = mid.sorted()[mid.size * 4 / 5] + 1e-6
    val clickHigh = high.sorted()[high.size * 4 / 5] + 1e-6
    fun attack(first: Double, beat: Int, forward: Boolean): Double {
        val range = if (forward) 0 until min(16, count - beat) else -min(16, beat) until 0
        val fold = DoubleArray(28) { j ->
            range.sumOf { n ->
                val at = first + n * period + j - 22
                min(2.0, mid.near(at) / clickMid) + min(2.0, high.near(at) / clickHigh)
            }
        }
        fun rise(j: Int) = fold[j] + fold[j + 1] - fold[j - 1] - fold[j - 2]
        val peak = (3..25).maxBy(::rise)
        val curve = rise(peak - 1) - 2 * rise(peak) + rise(peak + 1)
        val fine = if (curve < 0) (.5 * (rise(peak - 1) - rise(peak + 1)) / curve).coerceIn(-.5, .5) else 0.0
        return peak - 22 + fine
    }
    fun mark(beat: Int, kind: Mark, lead: Int, rise: Double = 0.0): Landing {
        val forward = kind != Mark.PHRASE
        val at = kickAt(beat, forward)
        return Landing(startMs + (at + attack(at, beat, forward)) * FRAME_MS, kind, lead, rise, clarity(at, beat, forward),
            meanLoudness(power, at.roundToInt(), min(size, (at + 32 * period).roundToInt())))
    }

    val marks = mutableListOf<Landing>()
    fun arrives(i: Int) = i < count - 12 && (strong(i) || strong(i + 1)) &&
        (i until i + 16).count { it >= count || strong(it) } >= 12 && mean(whole, i, i + 8) >= loud * .72
    // Drum fills often lead into the drop. Prefer the bar with the clean step on a phrase line.
    fun step(i: Int) = (mean(low, i, i + 16) - .5 * mean(low, i - 16, i)) / full +
        when ((i - origin).mod(32)) { 0 -> .3; 16 -> .1; else -> 0.0 }
    var next = 0
    for (at in origin % 4 until count - 12 step 4) {
        if (at < next || !arrives(at)) continue
        var i = at
        while (true) {
            val better = (i..i + 16 step 4).filter(::arrives).maxBy(::step)
            if (better == i) break
            i = better
        }
        var lead = 0
        // A drum roll into the drop is still quieter than the groove it announces.
        val groove = max(full * .62, mean(low, i, i + 16) * .82)
        var thin = 0
        var run = 0
        for (j in i - 1 downTo 0) {
            if (low[j] < (if (i - j <= 12) groove else full * .62)) {
                run = 0
                thin++
                if (thin * 2 >= i - j) lead = i - j
            } else if (++run >= 8) break
        }
        val opening = startMs == 0L && next == 0
        // One silent bar is enough on a phrase line, elsewhere it is only a fill.
        if (lead < (if ((i - origin).mod(32) == 0) 3 else 8) && !opening) continue
        // A drop answers a breakdown. The first groove of a song has nothing before it to break down.
        val played = (0 until i - lead).count { strong(it) } >= 16
        marks += mark(i, if (lead >= 12 && (played || startMs > 0)) Mark.DROP else Mark.ENTRY, lead,
            20 * log10(mean(whole, i, i + 16) / max(loud * .01, mean(whole, i - min(16, lead.coerceAtLeast(4)), i))))
        next = i + 16
    }
    for (i in origin until count step 16) {
        if (i < 16 || marks.any { abs(it.atMs - (startMs + (phase + i * period) * FRAME_MS)) < 8 * period * FRAME_MS }) continue
        // Leave a groove when its phrase is complete, never from inside a breakdown.
        if ((i - 16 until i).count { strong(it) } >= 13) marks += mark(i, Mark.PHRASE, if ((i - origin) % 32 == 0) 32 else 16)
    }
    return Phrases(period * FRAME_MS, marks.filter { it.clarity >= .13 }.sortedBy { it.atMs })
}
