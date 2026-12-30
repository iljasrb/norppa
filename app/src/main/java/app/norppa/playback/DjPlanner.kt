package app.norppa.playback

import app.norppa.data.DjSettings
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.serialization.Serializable

/** Times are source milliseconds, including the offset of the analyzed window. */
@Serializable
internal data class BeatGrid(
    val bpm: Double,
    val phraseMs: Double,
    val confidence: Double,
    val accent: Double,
    val energy: Double,
    val activeStartMs: Long = 0,
    val activeEndMs: Long = Long.MAX_VALUE,
    val dense: Boolean = false,
    val key: Int? = null,
) {
    val barMs get() = 240000.0 / bpm
    val steady get() = confidence >= .58 && accent >= .08
}

internal enum class DjStyle { BLEND, EQ, ECHO, SWEEP, VOCAL, DROP, ROLL, BRAKE, BASS_SWAP, CUT, DROP_SWAP, SURPRISE, LONG }

@Serializable
internal data class Blend(
    val startMs: Long,
    val cueMs: Long,
    val lengthMs: Long,
    val speed: Float = 1f,
    val bars: Int = 0,
    val filtered: Boolean = false,
    val pulse: Boolean = false,
    val adaptive: Boolean = false,
    val pivotMs: Long? = null,
    val swapMs: Long? = null,
    val style: DjStyle = DjStyle.BLEND,
    val rollBeatMs: Long? = null,
    /** Where the pitch-preserving tempo change ends, when it is earlier than the overlap. */
    val syncMs: Long? = null,
    val clash: Boolean = false,
) {
    /** The next song takes over as soon as the overlap is done, whatever is left of the old one. */
    val endsEarly get() = style == DjStyle.DROP_SWAP || style == DjStyle.SURPRISE || style == DjStyle.LONG
}

internal const val FRAME_MS = 5
internal const val DJ_MIN_MS = 45_000L
internal const val DJ_MAX_MS = 20 * 60_000L

internal fun djDurationReason(duration: Long, incoming: Boolean): String? {
    val subject = if (incoming) "Next track" else "Track"
    return when {
        duration in 1 until DJ_MIN_MS -> "$subject is under ${DJ_MIN_MS / 1000} seconds"
        duration > DJ_MAX_MS -> "$subject is over ${DJ_MAX_MS / 60000} minutes"
        else -> null
    }
}

// Short edits keep their openings and use at most two bars of phrase mixing.
internal fun DjSettings.forPair(duration: Long, incoming: Long): DjSettings =
    if (duration in DJ_MIN_MS until 60000 || incoming in DJ_MIN_MS until 60000)
        copy(bars = 2, trimSeconds = 0)
    else this

/** Find a repeating onset train first, then test whether the same pulse survives across the window. */
internal fun analyzeBeats(energy: DoubleArray, bass: DoubleArray, offsetMs: Long, hint: Int? = null): BeatGrid? {
    if (energy.size < 12000 / FRAME_MS || energy.size != bass.size) return null
    val onset = DoubleArray(energy.size)
    var total = 0.0
    // Compare adjacent 20 ms windows. A single 5 ms sample follows the phase of
    // low notes, which can obscure the actual attack of a kick in a busy mix.
    val envelope = DoubleArray(energy.size + 1)
    for (i in energy.indices) envelope[i + 1] = envelope[i] + energy[i] + 1.5 * bass[i]
    for (i in 4..energy.size - 4) {
        val rise = (envelope[i + 4] - 2 * envelope[i] + envelope[i - 4]) / 4
        onset[i] = rise.coerceAtLeast(0.0)
        total += onset[i] * onset[i]
    }
    if (total < 1e-6) return null
    val baseline = onset.average()
    val variance = total - onset.size * baseline * baseline
    if (variance < 1e-6) return null
    fun correlation(lag: Int): Double {
        var sum = 0.0
        for (i in lag until onset.size) sum += (onset[i] - baseline) * (onset[i - lag] - baseline)
        return sum / variance
    }
    // Multiple lags resolve fractional frame periods and discourage half-beat errors.
    val correlations = DoubleArray(651) { correlation(it) }
    var score = 0.0
    var period = 0.0
    for (tenth in 580..1600) {
        val p = tenth / 10.0
        val bpm = 12000 / p
        val prior = when {
            hint != null && abs(hint - bpm) < 1 -> 1.12
            bpm in 105.0..180.0 -> 1.04
            else -> 1.0
        }
        val value = prior * (correlations[p.roundToInt()] * .45 +
            correlations[(2 * p).roundToInt()] * .3 + correlations[(4 * p).roundToInt()] * .25)
        if (value > score) {
            score = value
            period = p
        }
    }
    if (score < .25) return null
    var best = 0.0
    var phase = 0
    var fitted = period
    for (step in -25..25) {
        val p = period + step * .02
        for (start in 0 until p.roundToInt()) {
            var strength = 0.0
            var at = start.toDouble()
            while (at < onset.size - 2) {
                val i = at.roundToInt()
                strength += onset[i] + .5 * (onset.getOrElse(i - 1) { 0.0 } + onset[i + 1])
                at += p
            }
            if (strength > best) {
                best = strength
                phase = start
                fitted = p
            }
        }
    }
    val beats = ((onset.size - phase - 4) / fitted).toInt()
    if (beats < 16) return null
    val mean = sqrt(total / onset.size)
    val accents = DoubleArray(16)
    var hits = 0
    for (beat in 0 until beats) {
        val i = (phase + beat * fitted).roundToInt()
        var peak = 0.0
        for (j in maxOf(0, i - 3)..i + 3) peak = maxOf(peak, onset[j])
        if (peak > mean) hits++
        // Prefer section changes with a strong kick on the first beat.
        val before = (i - fitted.toInt()).coerceAtLeast(0)
        accents[beat % 16] += (peak + abs(bass[i + 3] - bass[before])) /
            (1 + (beats - 1 - beat % 16) / 16)
    }
    val first = accents.indices.maxBy { accents[it] }
    val accent = 1 - accents.average() / accents[first].coerceAtLeast(1e-9)
    // A strong middle section can hide a loose intro or outro. Check both ends of
    // the detected pulse train before allowing any cuts.
    val firstPulse = onset.indexOfFirst { it > mean }
    val lastPulse = onset.indexOfLast { it > mean }
    val firstBeat = ((firstPulse - phase) / fitted).roundToInt().coerceIn(0, beats - 1)
    val lastBeat = ((lastPulse - phase) / fitted).roundToInt().coerceIn(firstBeat, beats - 1)
    val edge = minOf(16, (lastBeat - firstBeat + 1) / 3)
    fun edgeHits(firstBeat: Int) = (firstBeat until firstBeat + edge).count { beat ->
        val i = (phase + beat * fitted).roundToInt()
        (maxOf(0, i - 3)..i + 3).any { onset[it] > mean }
    }
    val stable = edge >= 4 && minOf(edgeHits(firstBeat), edgeHits(lastBeat + 1 - edge)) * 2 >= edge
    val confidence = minOf(if (stable) 1.0 else .57, score * .5 + .5 * hits / beats)
    if (confidence < .42) return null
    // A phrase of silence is not a useful cue. Compare half-second blocks to the track itself.
    val levels = DoubleArray(energy.size / 100) { block ->
        var sum = 0.0
        for (i in block * 100 until (block + 1) * 100) sum += energy[i]
        sum / 100
    }
    val reference = levels.sorted()[levels.size * 3 / 4]
    val start = levels.indexOfFirst { it > reference * .25 }.coerceAtLeast(0)
    val end = levels.indexOfLast { it > reference * .25 }.coerceAtLeast(start)
    val sustained = energy.count { it > reference * .65 } > energy.size * .75
    return BeatGrid(12000 / fitted, offsetMs + (phase + first * fitted) * FRAME_MS,
        confidence, accent, energy.average(), offsetMs + start * 500, offsetMs + (end + 1) * 500,
        sustained && bass.average() < energy.average() * .45)
}

internal fun tempoRatio(out: BeatGrid, incoming: BeatGrid) =
    listOf(1.0, .5, 2.0).map { out.bpm / incoming.bpm * it }.minBy { abs(it - 1) }

internal fun planBlend(
    out: BeatGrid?, incoming: BeatGrid?, duration: Long, remaining: Long, options: DjSettings, end: Long = duration,
): Blend? {
    if (!options.enabled || duration < DJ_MIN_MS || remaining < 5000) return null
    val fade = Blend(duration - 3500, 0, 3500)
    val fallback = fade.copy(filtered = out?.steady == true)
    if (out == null || incoming == null || !out.steady || !incoming.steady) return fade
    val ratio = tempoRatio(out, incoming)
    if (abs(ratio - 1) > options.tempoPercent / 100.0 + 1e-6) return fallback
    val trim = options.trimSeconds * 1000L
    val harmonicClash = out.key != null && incoming.key != null && abs(out.key - incoming.key) in 2..10
    val clash = harmonicClash || (out.dense && incoming.dense) || maxOf(out.energy, incoming.energy) > 3 * minOf(out.energy, incoming.energy)
    val preferred = when {
        clash -> 2
        options.bars > 0 -> options.bars
        minOf(out.confidence, incoming.confidence) >= .78 && abs(ratio - 1) <= .08 -> 16
        abs(ratio - 1) <= .1 -> 8
        else -> 4
    }

    if (incoming.activeStartMs > trim) return fade
    val earliest = incoming.activeStartMs
    val cue = listOf(4, 2, 1).firstNotNullOfOrNull { unit ->
        (earliest + (incoming.phraseMs - earliest).mod(incoming.barMs * unit)).takeIf { it <= trim + 20 }
    } ?: return fade
    for (bars in listOf(16, 8, 4, 2)) {
        if (bars > preferred) continue
        val length = (bars * out.barMs).toLong()
        if (length > minOf(32000L, duration / 3)) continue
        // Move the start forward to the next beat. Never move the end backward
        // just to finish a whole number of bars.
        val earliestStart = end - length
        val shift = (out.phraseMs - earliestStart).mod(out.barMs / 4).roundToInt()
        val start = earliestStart + shift
        if (duration - start + 1500 > remaining) continue
        return Blend(start, minOf(trim, cue.toLong()), end - start, ratio.toFloat(), bars)
    }
    return fade
}

/** Ease the quieter side in earlier without boosting either deck above its original level. */
internal class BlendCurve(out: Double?, incoming: Double?, private val bandMix: Boolean = false) {
    private val bias = if (out != null && incoming != null && out > 0 && incoming > 0) {
        ((out - incoming) / (out + incoming)).coerceIn(-.5, .5)
    } else 0.0

    fun angle(progress: Double): Double {
        val t = progress.coerceIn(0.0, 1.0)
        return (t + bias * t * (1 - t)) * PI / 2
    }

    fun outgoing(angle: Double) = gain(cos(angle), angle)
    fun incoming(angle: Double) = gain(sin(angle), angle)
    // The EQ already removes competing bands. Applying the full crossfade on
    // top of that would attenuate the foreground twice around the handoff.
    private fun gain(level: Double, angle: Double): Float {
        val gain = level * headroom(angle)
        return (if (bandMix) sqrt(gain) else gain).toFloat()
    }
    private fun headroom(angle: Double) = 1 - .12 * sin(2 * angle)
}
