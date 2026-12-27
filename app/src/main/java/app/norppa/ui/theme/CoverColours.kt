package app.norppa.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import app.norppa.ui.components.rememberBlurredCover
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What a cover is coloured like: a hue in radians, and how colourful it is, from 0 (grey) to 1. */
internal data class CoverSeed(val hue: Float, val strength: Float)

private const val HUES = 24

/** The colour that most of the picture's colourfulness points to, which is not the average: that is mud. */
internal fun seedOf(pixels: IntArray): CoverSeed {
    val weight = FloatArray(HUES)
    val x = FloatArray(HUES)
    val y = FloatArray(HUES)
    pixels.forEach { pixel ->
        val (light, a, b) = oklab(pixel)
        // Near black and near white have a hue on paper only.
        if (light !in 0.2f..0.95f) return@forEach
        val chroma = hypot(a, b)
        val bin = ((atan2(b, a) / (2 * PI) + 1) * HUES).toInt() % HUES
        weight[bin] += chroma
        x[bin] += a
        y[bin] += b
    }
    fun around(values: FloatArray, bin: Int) =
        values[bin] + values[(bin + 1) % HUES] + values[(bin + HUES - 1) % HUES]
    val best = (0 until HUES).maxBy { around(weight, it) }
    val chroma = around(weight, best) / pixels.size.coerceAtLeast(1)
    return CoverSeed(atan2(around(y, best), around(x, best)), (chroma / 0.05f).coerceIn(0f, 1f))
}

private fun linear(channel: Int): Float {
    val c = channel / 255f
    return if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
}

private fun oklab(pixel: Int): Triple<Float, Float, Float> {
    val r = linear(pixel shr 16 and 0xff)
    val g = linear(pixel shr 8 and 0xff)
    val b = linear(pixel and 0xff)
    val l = cbrt(0.41222146f * r + 0.53633255f * g + 0.051445995f * b)
    val m = cbrt(0.2119035f * r + 0.6806995f * g + 0.10739696f * b)
    val s = cbrt(0.08830246f * r + 0.28171885f * g + 0.6299787f * b)
    return Triple(
        0.21045426f * l + 0.7936178f * m - 0.004072047f * s,
        1.9779985f * l - 2.4285922f * m + 0.4505937f * s,
        0.025904037f * l + 0.78277177f * m - 0.80867577f * s,
    )
}

/** A colour of [light] and [chroma] in this hue, with as much of the chroma as a screen can show. */
internal fun tone(light: Float, chroma: Float, hue: Float): Color {
    var c = chroma
    while (true) {
        val a = c * cos(hue)
        val b = c * sin(hue)
        val l = (light + 0.39633778f * a + 0.21580376f * b).pow3()
        val m = (light - 0.105561346f * a - 0.06385417f * b).pow3()
        val s = (light - 0.08948418f * a - 1.2914855f * b).pow3()
        val rgb = floatArrayOf(
            4.0767417f * l - 3.3077116f * m + 0.23096994f * s,
            -1.268438f * l + 2.6097574f * m - 0.34131938f * s,
            -0.0041960863f * l - 0.7034186f * m + 1.7076147f * s,
        )
        if (c <= 0f || rgb.all { it in -0.0005f..1.0005f }) {
            val (r, g, blue) = rgb.map { v ->
                val x = v.coerceIn(0f, 1f)
                (if (x <= 0.0031308f) x * 12.92f else 1.055f * x.pow(1 / 2.4f) - 0.055f).coerceIn(0f, 1f)
            }
            return Color(r, g, blue)
        }
        c -= 0.005f
    }
}

private fun Float.pow3() = this * this * this

/** This scheme with its accents in the cover's colour. The surfaces and the words on them stay. */
internal fun ColorScheme.tinted(seed: CoverSeed, dark: Boolean): ColorScheme {
    // Even a grey cover keeps a breath of colour, or the buttons would look switched off.
    val much = 0.15f + 0.85f * seed.strength
    fun at(light: Float, chroma: Float) = tone(light, chroma * much, seed.hue)
    return if (dark) copy(
        primary = at(0.82f, 0.13f), onPrimary = at(0.26f, 0.07f),
        primaryContainer = at(0.38f, 0.10f), onPrimaryContainer = at(0.93f, 0.05f),
        secondary = at(0.82f, 0.05f), onSecondary = at(0.28f, 0.03f),
        secondaryContainer = at(0.36f, 0.05f), onSecondaryContainer = at(0.92f, 0.03f),
    ) else copy(
        primary = at(0.47f, 0.14f), onPrimary = Color.White,
        primaryContainer = at(0.90f, 0.07f), onPrimaryContainer = at(0.29f, 0.08f),
        secondary = at(0.46f, 0.05f), onSecondary = Color.White,
        secondaryContainer = at(0.91f, 0.035f), onSecondaryContainer = at(0.30f, 0.04f),
    )
}

/** Publish the theme once per cover. The controls animate their own accent colours locally. */
@Composable
fun CoverTheme(url: String?, enabled: Boolean, content: @Composable () -> Unit) {
    val base = MaterialTheme.colorScheme
    val cover = rememberBlurredCover(url.takeIf { enabled })
    val seed by produceState<CoverSeed?>(null, cover) {
        value = cover?.let { image ->
            withContext(Dispatchers.Default) {
                val pixels = IntArray(image.width * image.height)
                image.readPixels(pixels)
                seedOf(pixels)
            }
        }
    }
    val target = remember(base, seed) {
        seed?.let { base.tinted(it, dark = base.surface.luminance() < 0.5f) } ?: base
    }
    MaterialTheme(
        colorScheme = target,
        typography = MaterialTheme.typography,
        shapes = MaterialTheme.shapes,
        motionScheme = MaterialTheme.motionScheme,
        content = content,
    )
}
