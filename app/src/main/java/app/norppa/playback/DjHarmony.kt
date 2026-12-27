package app.norppa.playback

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sqrt

/** Sparse chroma analysis. Capture half a second every two seconds at about 4 kHz. */
internal class TonalSample {
    private val values = DoubleArray(32 * 2048)
    private var sum = 0.0
    private var written = 0
    private var stride = 1

    fun add(value: Double, sample: Long, rate: Int) {
        if (sample == 0L) stride = (rate / 4096).coerceAtLeast(1)
        if ((sample / stride) % 8192 >= 2048 || written >= values.size) return
        sum += value
        if ((sample + 1) % stride == 0L) {
            values[written++] = sum / stride
            sum = 0.0
        }
    }

    /** Return a pitch class in the circle of fifths, mapping relative minors to their major. */
    fun key(rate: Int): Int? {
        if (written < 8192) return null
        val chroma = DoubleArray(12)
        val window = DoubleArray(2048) { .5 - .5 * cos(2 * PI * it / 2048) }
        val coefficients = DoubleArray(36) {
            val hz = 440 * 2.0.pow((it + 48 - 69) / 12.0)
            2 * cos(2 * PI * hz * stride / rate)
        }
        for (start in 0..written - 2048 step 2048) {
            for (note in coefficients.indices) {
                val coefficient = coefficients[note]
                var prev = 0.0
                var prev2 = 0.0
                for (i in window.indices) {
                    val y = values[start + i] * window[i] + coefficient * prev - prev2
                    prev2 = prev
                    prev = y
                }
                chroma[note % 12] += sqrt((prev * prev + prev2 * prev2 - coefficient * prev * prev2).coerceAtLeast(0.0))
            }
        }
        val total = chroma.sum()
        if (total < 1e-4 || chroma.max() > .58 * total) return null
        val scale = intArrayOf(0, 2, 4, 5, 7, 9, 11)
        val scores = DoubleArray(12) { root -> scale.sumOf { chroma[(root + it) % 12] } / total }
        val winner = scores.indices.maxBy { scores[it] }
        val runnerUp = scores.indices.filter { it != winner }.maxOf { scores[it] }
        return (winner * 7 % 12).takeIf { scores[winner] >= .72 && scores[winner] - runnerUp >= .035 }
    }
}

internal fun keyLabel(fifth: Int): String =
    listOf("C / Am", "G / Em", "D / Bm", "A / F♯m", "E / C♯m", "B / G♯m",
        "F♯ / D♯m", "D♭ / B♭m", "A♭ / Fm", "E♭ / Cm", "B♭ / Gm", "F / Dm")[fifth]
