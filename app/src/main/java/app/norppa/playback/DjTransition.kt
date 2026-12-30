package app.norppa.playback

import app.norppa.data.DjSettings
import kotlinx.serialization.Serializable

/** Reusable source-time plan. Never persist signed stream URLs, playback clocks or live gains. */
@Serializable
internal data class DjTransition(
    val tail: DjWindow?,
    val head: DjWindow?,
    val blend: Blend,
) {
    private val busy get() = tail?.grid?.dense == true || head?.grid?.dense == true ||
        blend.adaptive || blend.style != DjStyle.BLEND || blend.pivotMs != null
    val midDepth: Float get() = if (busy) .96f else .83f
    val highDepth: Float get() = if (busy) .93f else .78f

    fun forPosition(duration: Long, position: Long, options: DjSettings): Blend? {
        // A late seek gets a shorter mix for this play only.
        return if (position + 1500 <= blend.startMs) blend
        else musicalBlend(tail, head, duration, duration - position, options)
    }
}

internal fun transitionKey(from: String, to: String, duration: Long, options: DjSettings): String =
    "$from>$to:$duration:${options.bars}:${options.trimSeconds}:${options.tempoPercent}" + if (options.wild) ":wild2" else ""

/** The master sample clock drives both sets of complementary EQ curves. */
internal class DjEq(
    private val transition: DjTransition,
    private val plan: Blend,
    private val handover: Double,
    private val incoming: Boolean,
) {
    private val grid = transition.tail?.grid
    private val beatMs = (grid ?: transition.head?.grid)?.barMs?.div(4) ?: 500.0
    // Keep the crossover brief even when the phrase blend lasts many bars.
    private val width = (beatMs / plan.lengthMs).coerceIn(.025, .14)
    private val synced = plan.pulse || plan.bars > 0
    private val start = if (incoming) plan.cueMs else plan.startMs
    private val span = plan.lengthMs * if (incoming) plan.speed.toDouble() else 1.0

    fun progress(positionMs: Long) = ((positionMs - start) / span).coerceIn(0.0, 1.0)

    fun mix(progress: Double): Double {
        if (plan.style == DjStyle.VOCAL || plan.style == DjStyle.EQ) return progress
        return if (progress < handover) .5 * progress / handover
            else .5 + .5 * (progress - handover) / (1 - handover)
    }

    fun bass(progress: Double, mix: Double): Float {
        plan.pivotMs?.let {
            val beats = (progress * plan.lengthMs - it) / beatMs
            return if (incoming) 1f - smoothStep(beats, -.30, 0.0) else smoothStep(beats, -1.2, -.26)
        }
        if (synced && grid != null) {
            val swap = ((progress - handover) * plan.lengthMs / (grid.barMs / 4) + .5).coerceIn(0.0, 1.0).toFloat()
            return if (incoming) 1f - swap else swap
        }
        if (!plan.adaptive && !synced) return if (plan.filtered && !incoming) progress.toFloat() else 0f
        return if (incoming) 1f - smoothStep(mix, .43, .76) else smoothStep(mix, .18, .52)
    }

    // Complementary power curves give each band a single foreground deck.
    // Hand hats over first, then the kick, then vocals and melodic material.
    private fun band(mix: Double, center: Double, depth: Float): Float {
        val share = smoothStep(mix, center - width, center + width)
        return depth * (1f - kotlin.math.sqrt(if (incoming) share else 1f - share))
    }

    fun mids(mix: Double) = band(mix, .5 + width * .50, transition.midDepth)
    fun highs(mix: Double) = band(mix, .5 - width * 1.35, transition.highDepth)

    fun echo(progress: Double): Int {
        if (incoming || !plan.filtered) return 0
        if (plan.style == DjStyle.ECHO) return (beatMs / 2).toInt().coerceIn(120, 400)
        if (grid?.steady != true) return 0
        val start = plan.pivotMs?.let { (it - 1.5 * beatMs) / plan.lengthMs } ?: .32
        return if (progress > start) (beatMs / 2).toInt() else 0
    }
}

internal fun smoothStep(value: Double, from: Double, to: Double): Float {
    val t = ((value - from) / (to - from)).coerceIn(0.0, 1.0)
    return (t * t * (3 - 2 * t)).toFloat()
}
