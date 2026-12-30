package app.norppa.playback

import kotlin.math.*

// Use the same integrated speed curve for analysis (milliseconds) and PCM (frames).
private fun tempoOffset(at: Int, length: Int, rate: Int, speed: Float): Int {
    val ramp = min(rate * 4, length / 4)
    if (speed == 1f || ramp == 0) return 0
    val rampAt = length - ramp
    val elapsed = (at - rampAt).coerceIn(0, ramp)
    val effective = min(at, rampAt) + elapsed * .5 + ramp * sin(PI * elapsed / ramp) / (2 * PI)
    return ((speed.toDouble() - 1) * effective).roundToInt()
}

internal fun Blend.sourceAt(elapsed: Long) = cueMs + sourceElapsed(elapsed, syncMs ?: lengthMs, speed)

internal fun sourceElapsed(elapsed: Long, length: Long, speed: Float) =
    elapsed + tempoOffset(elapsed.toInt(), length.toInt(), 1000, speed)

// The cosine ramp in stretchIntro averages half the initial speed offset
// over the last quarter of overlaps up to 16 seconds long.
internal fun overlapForSource(sourceMs: Long, speed: Float): Long {
    val delta = speed.toDouble() - 1
    val short = sourceMs / (1 + delta * .875)
    return (if (short <= 16000) short else (sourceMs + delta * 2000) / speed).roundToLong()
}

/** Stereo-linked waveform similarity overlap-add. Work off the playback thread.
 * Source frames stay at their native pitch inside each grain. The tempo returns
 * to unity over the final portion of the blend, before the decoder takes over. */
internal class DjIntro(val data: ShortArray, val rate: Int, val channels: Int, val resumeUs: Long)

internal fun stretchIntro(input: ShortArray, rate: Int, channels: Int, originMs: Long,
                          plan: Blend, span: Long): DjIntro? {
    val start = ((plan.cueMs - originMs) * rate / 1000).toInt().coerceAtLeast(0)
    val frames = (span * rate / 1000).toInt()
    if (frames <= 0 || channels !in 1..2 || rate !in 8000..48000) return null
    val output = ShortArray(frames * channels)
    val available = input.size / channels
    val hop = rate / 50
    val overlap = rate / 100
    val radius = rate / 125
    val length = ((plan.syncMs ?: plan.lengthMs) * rate / 1000).toInt()
    val delta = plan.speed.toDouble() - 1
    fun offset(at: Int) = tempoOffset(at, length, rate, plan.speed)
    val finish = start + frames + offset(frames)
    if (finish > available || finish <= start) return null
    if (delta == 0.0) {
        input.copyInto(output, 0, start * channels, finish * channels)
    } else {
        for (at in 0 until frames step hop) {
            val size = min(hop + overlap, frames - at)
            val target = start + at + offset(at)
            var source = target
            if (at > 0 && at < length && at + hop < frames) {
                var best = Double.NEGATIVE_INFINITY
                fun compare(pos: Int) {
                    if (pos < 0 || pos + size > available) return
                    var xy = 0.0
                    var xx = 1.0
                    var yy = 1.0
                    for (i in 0 until overlap step 4) {
                        val x = output[(at + i) * channels].toDouble()
                        val y = input[(pos + i) * channels].toDouble()
                        xy += x * y
                        xx += x * x
                        yy += y * y
                    }
                    val score = xy / sqrt(xx * yy) - .07 * abs(pos - target) / radius
                    if (score > best) { best = score; source = pos }
                }
                for (pos in target - radius..target + radius step 4) compare(pos)
                val coarse = source
                for (pos in coarse - 3..coarse + 3) compare(pos)
            }
            if (source < 0 || source + size > available) return null
            for (i in 0 until size) {
                val weight = if (at == 0 || i >= overlap) 1.0 else .5 - .5 * cos(PI * i / overlap)
                for (c in 0 until channels) {
                    val j = (at + i) * channels + c
                    val value = input[(source + i) * channels + c]
                    output[j] = (output[j] + weight * (value - output[j])).roundToInt().toShort()
                }
            }
        }
    }
    return DjIntro(output, rate, channels, originMs * 1000 + finish * 1000000L / rate)
}
