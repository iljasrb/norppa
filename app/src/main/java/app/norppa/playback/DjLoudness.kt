package app.norppa.playback

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

/** ITU-R BS.1770 K-weighting, with the published 48 kHz filters redesigned for the source rate.
 * A separate 35 to 110 Hz band isolates the kick from bass notes and percussion. */
internal class DeckFilters(val rate: Int) {
    private val shelf: DoubleArray
    private val pass: DoubleArray
    private val top: DoubleArray
    private val bottom: DoubleArray
    private val state = DoubleArray(16)

    init {
        var k = tan(PI * 1681.974450955533 / rate)
        var q = .7071752369554196
        val high = 10.0.pow(3.999843853973347 / 20)
        val band = high.pow(.4996667741545416)
        var scale = 1 + k / q + k * k
        shelf = doubleArrayOf((high + band * k / q + k * k) / scale, 2 * (k * k - high) / scale,
            (high - band * k / q + k * k) / scale, 2 * (k * k - 1) / scale, (1 - k / q + k * k) / scale)
        k = tan(PI * 38.13547087602444 / rate)
        q = .5003270373238773
        scale = 1 + k / q + k * k
        pass = doubleArrayOf(1.0, -2.0, 1.0, 2 * (k * k - 1) / scale, (1 - k / q + k * k) / scale)
        k = tan(PI * 110 / rate)
        q = sqrt(.5)
        scale = 1 + k / q + k * k
        top = doubleArrayOf(k * k / scale, 2 * k * k / scale, k * k / scale,
            2 * (k * k - 1) / scale, (1 - k / q + k * k) / scale)
        k = tan(PI * 35 / rate)
        scale = 1 + k / q + k * k
        bottom = doubleArrayOf(1 / scale, -2 / scale, 1 / scale,
            2 * (k * k - 1) / scale, (1 - k / q + k * k) / scale)
    }

    private fun filter(c: DoubleArray, at: Int, x: Double): Double {
        val y = c[0] * x + state[at]
        state[at] = c[1] * x - c[3] * y + state[at + 1]
        state[at + 1] = c[2] * x - c[4] * y
        return y
    }

    fun kick(x: Double) = filter(top, 10, filter(top, 8, filter(bottom, 12, x)))

    fun power(left: Double, right: Double): Double {
        val l = filter(pass, 2, filter(shelf, 0, left))
        val r = filter(pass, 6, filter(shelf, 4, right))
        return l * l + r * r
    }
}

/** Three-second loudness in dB, ranked so that the full sections decide and breakdowns do not. */
internal fun sectionLoudness(power: DoubleArray, size: Int): Double? {
    val span = 3000 / FRAME_MS
    val windows = (0..size - span step 100).map { at ->
        var sum = 0.0
        for (i in at until at + span) sum += power[i]
        sum / span
    }.sorted()
    val typical = windows.getOrNull(windows.size * 4 / 5)?.takeIf { it > 1e-7 } ?: return null
    return -.691 + 10 * log10(typical)
}

internal fun meanLoudness(power: DoubleArray, from: Int, to: Int): Double? {
    if (from < 0 || to - from < 1000 / FRAME_MS) return null
    var sum = 0.0
    for (i in from until to) sum += power[i]
    return (sum / (to - from)).takeIf { it > 1e-7 }?.let { -.691 + 10 * log10(it) }
}

/** Finished masters have almost no headroom. Ease a louder song down ahead of the mix
 * instead of pushing the quieter one into the limiter. */
internal fun easedGain(current: Double, plan: Blend, out: DjWindow?, into: DjWindow?): Double {
    val next = matchedGain(current, out, into, plan.landingMs)
    return if (next <= 1.0) current else current * (1.0 / next).coerceAtLeast(.63)
}

internal val Blend.landingMs get() = sourceAt(swapMs ?: pivotMs ?: lengthMs)

/** Match the next track to what is audible now. Cuts are free, boosts run into the limiter. */
internal fun matchedGain(current: Double, out: DjWindow?, into: DjWindow?, landingMs: Long): Double {
    val from = out?.loudness ?: return current
    val whole = into?.loudness ?: return current
    // Weigh the section that follows the swap as much as the loudest part of the song.
    val section = into.phrases?.marks?.firstOrNull { abs(it.atMs - landingMs) < 60 }?.loudness
    val to = if (section == null) whole else (whole + section.coerceAtLeast(whole - 4)) / 2
    return (current * 10.0.pow((from - to) / 20)).coerceIn(.3, 1.6)
}

/** Holds the matched volume after the mix, with the same limiter behaviour as the mixer. */
internal class DeckGain {
    private var level = 1.0
    private var limit = 1.0
    private var output = ByteBuffer.allocateDirect(0)

    fun apply(input: ByteBuffer, hz: Int, channels: Int, target: Double, jump: Boolean, slope: Double = 0.0): ByteBuffer {
        if (jump) level = target
        if (target == 1.0 && abs(level - 1) < .0005 && limit > .9995) {
            level = 1.0
            limit = 1.0
            return input
        }
        val size = input.remaining()
        if (output.capacity() < size) output = ByteBuffer.allocateDirect(size)
        output.clear()
        output.order(ByteOrder.LITTLE_ENDIAN)
        val follow = 1 - exp(-1.0 / (.03 * hz))
        val release = 1 - exp(-1.0 / (.085 * hz))
        val step = 10.0.pow(-slope / 20 / hz)
        var pos = input.position()
        repeat(size / (2 * channels)) {
            level = if (slope > 0) max(target, level * step) else level + follow * (target - level)
            var peak = 0
            for (c in 0 until channels) peak = max(peak, abs(input.getShort(pos + 2 * c).toInt()))
            limit = min(32000.0 / max(peak * level, 1.0), limit + (1 - limit) * release)
            repeat(channels) {
                output.putShort((input.getShort(pos) * level * limit).roundToInt().toShort())
                pos += 2
            }
        }
        output.flip()
        return output
    }
}
