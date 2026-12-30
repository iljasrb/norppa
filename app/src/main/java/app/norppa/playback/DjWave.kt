package app.norppa.playback

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Loudness of one slice of a song, and how much of it the mixer lets through. Both 0 to 1. */
internal data class DjSlice(val level: Float, val heard: Float)

/** Both songs around the mix, on the clock of the outgoing one. Times count from the start of the mix. */
internal data class DjWave(
    val fromMs: Long,
    val toMs: Long,
    val out: List<DjSlice>,
    val into: List<DjSlice>,
    val barMs: Double?,
)

private const val SLICES = 72

internal fun djWave(pair: DjTransition, plan: Blend, switchMs: Long): DjWave {
    // A cut is over at the switch, even though the old song keeps running silently.
    val cut = plan.style == DjStyle.DROP_SWAP || plan.style == DjStyle.SURPRISE || plan.style == DjStyle.CUT
    val end = if (cut) switchMs else plan.lengthMs
    // Quarter-second measurements fill the shortest view one to one.
    val span = max(SLICES * 250L, end + 8000)
    val from = (end - span) / 2
    val step = span.toDouble() / SLICES
    val bands = bandHandoff(pair, plan)
    val hard = plan.style == DjStyle.ROLL || plan.style == DjStyle.BRAKE
    val a = DoubleArray(3)
    val b = DoubleArray(3)

    fun fade(ms: Double) {
        val t = (ms / plan.lengthMs).coerceIn(0.0, 1.0)
        when {
            ms <= 0 || ms >= plan.lengthMs || hard -> {
                val next = if (hard) ms >= switchMs else ms > 0
                a.fill(if (next) 0.0 else 1.0)
                b.fill(if (next) 1.0 else 0.0)
            }
            bands != null -> bands.weights(ms, a, b)
            else -> {
                a.fill(cos(t * PI / 2))
                b.fill(sin(t * PI / 2))
            }
        }
    }

    fun slice(window: DjWindow?, start: Double, end: Double, gains: DoubleArray): DjSlice {
        val structure = window?.structure ?: return DjSlice(.6f, .6f * gains.average().toFloat())
        var at = start
        var level = 0.0
        var heard = 0.0
        var count = 0
        while (at < end) {
            structure.at(at.toLong())?.let {
                val mid = max(.2 * it.level, (it.level - it.low - it.high).toDouble())
                val share = (it.low * gains[0] + mid * gains[1] + it.high * gains[2]) / max(1e-6, it.low + mid + it.high)
                level += it.level
                heard += it.level * share
            }
            count++
            at += 250
        }
        return DjSlice((level / count).toFloat(), (heard / count).toFloat())
    }

    fun source(ms: Double) = if (ms < 0) plan.cueMs + ms * plan.speed else plan.sourceAt(ms.toLong()).toDouble()

    val out = ArrayList<DjSlice>(SLICES)
    val into = ArrayList<DjSlice>(SLICES)
    repeat(SLICES) { i ->
        val start = from + i * step
        fade(start + step / 2)
        out += slice(pair.tail, plan.startMs + start, plan.startMs + start + step, a)
        into += slice(pair.head, source(start), source(start + step), b)
    }
    return DjWave(from, from + span, out.scaled(), into.scaled(), pair.tail?.grid?.barMs)
}

/** The songs play at a matched volume, so each one fills its own lane. */
private fun List<DjSlice>.scaled(): List<DjSlice> {
    val top = max(1e-6f, maxOf { it.level })
    return map { DjSlice(min(1f, it.level / top), min(1f, it.heard / top)) }
}
