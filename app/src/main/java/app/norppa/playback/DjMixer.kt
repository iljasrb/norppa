package app.norppa.playback

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

/** Both decks are summed before the sole AudioTrack. The source clock indexes
 * the prepared intro, so UI scheduling and output latency cannot skew a swap. */
internal class DjMixer(
    pair: DjTransition, val plan: Blend, private val intro: DjIntro, handover: Double, val nextId: String = "",
) {
    private val a = DjEq(pair, plan, handover, false)
    private val b = DjEq(pair, plan, handover, true)
    private val left = Bands()
    private val right = Bands()
    private val outLevel = pair.tail?.loudness(plan.startMs, plan.lengthMs) ?: .1
    private val inLevel = pair.head?.loudness(plan.cueMs, sourceElapsed(plan.lengthMs, plan.lengthMs, plan.speed)) ?: .1
    // Estimate loudness over the chosen musical passage. Ignore padding and
    // de-emphasize sub-bass, which otherwise dominates a kick-heavy RMS reading.
    private fun DjWindow.loudness(start: Long, length: Long): Double {
        val sections = structure ?: return edge?.energy ?: grid?.energy ?: .1
        val power = (start until start + length step 250).mapNotNull { ms ->
            sections.at(ms)?.let {
                max(0.0, it.level.toDouble().pow(2) - .55 * it.low * it.low + .5 * it.high * it.high)
            }
        }
        val gate = max(.000001, power.average() * .1)
        return sqrt(power.filter { it >= gate }.average()).takeIf { it.isFinite() } ?: edge?.energy ?: .1
    }
    private val balance = sqrt((outLevel + .001) / (inLevel + .001)).coerceIn(.72, 1.38)
    private val curve = BlendCurve(outLevel, inLevel, true)
    private val echoMs = a.echo(1.0)
    private var echo = DoubleArray(0)
    private var cursor = 0
    private val sweepLow = DoubleArray(2)
    private val sweepHigh = DoubleArray(2)
    private val throwEcho = plan.style == DjStyle.ECHO
    private val exit = if (plan.style == DjStyle.ROLL || plan.style == DjStyle.BRAKE)
        DjExit(plan.style == DjStyle.ROLL, requireNotNull(plan.swapMs),
            plan.rollBeatMs ?: exitBeat(pair.tail?.grid, pair.head?.grid),
            exitBeat(pair.head?.grid, pair.tail?.grid))
        else null
    private val eq = if (throwEcho || plan.style == DjStyle.EQ || plan.style == DjStyle.DROP) BandHandoff(pair, plan) else null
    private val overlay = plan.style == DjStyle.VOCAL
    private var leadPower = 0.0
    private var centerLow = 0.0
    private var centerHigh = 0.0
    private val sweeping = plan.style == DjStyle.SWEEP
    private var limit = 1.0
    private var output = ByteBuffer.allocateDirect(0)
    private var lastFrame = 0.0
    var started = false
        private set
    val plannedResumeUs get() = intro.resumeUs
    val resumeUs get() = intro.resumeUs - ((intro.data.size / intro.channels - lastFrame)
        .coerceAtLeast(0.0) * 1000000 / intro.rate).roundToLong()

    private class Bands {
        val low = DoubleArray(2)
        val upper = DoubleArray(2)
        val power = DoubleArray(3)
        val split = DoubleArray(3)
        fun measure(value: Double, c: Int, alpha: Double, beta: Double, follow: Double) {
            low[c] += alpha * (value - low[c])
            upper[c] += beta * (value - upper[c])
            split[0] = low[c]
            split[1] = upper[c] - low[c]
            split[2] = value - upper[c]
            for (i in 0..2) power[i] += follow * (split[i] * split[i] - power[i])
        }
    }

    private fun sample(frame: Int, c: Int, mono: Boolean): Double {
        val at = frame * intro.channels
        if (intro.channels == 1) return intro.data[at].toDouble()
        return if (mono) (intro.data[at] + intro.data[at + 1]) * .5 else intro.data[at + c].toDouble()
    }

    private val cutsA = DoubleArray(3)
    private val cutsB = DoubleArray(3)
    private val weightsA = DoubleArray(3)
    private val weightsB = DoubleArray(3)
    private val stereo = DoubleArray(2)
    fun render(input: ByteBuffer, hz: Int, channels: Int, timeUs: Long): ByteBuffer {
        val frames = input.remaining() / (2 * channels)
        val elapsed = timeUs - plan.startMs * 1000
        if (elapsed + frames * 1000000L / hz <= 0) return input
        exit?.configure(hz)
        val firstFrame = (elapsed * hz / 1000000.0).roundToInt()
        val ratio = intro.rate.toDouble() / hz
        val begin = elapsed * intro.rate.toDouble() / 1000000
        val count = intro.data.size / intro.channels
        if (output.capacity() < input.remaining()) output = ByteBuffer.allocateDirect(input.remaining())
        output.clear()
        output.order(ByteOrder.LITTLE_ENDIAN)
        val alpha = 1 - exp(-2 * PI * 165 / hz)
        val beta = 1 - exp(-2 * PI * 3200 / hz)
        val follow = 1 - exp(-1.0 / (.018 * hz * channels))
        val release = 1 - exp(-1.0 / (.085 * hz))
        val delaySize = hz * echoMs / 1000 * channels
        if (echo.size != delaySize) { echo = DoubleArray(delaySize); cursor = 0 }
        var pos = input.position()
        var vocal = 0.0
        val leadFollow = 1 - exp(-1.0 / (.045 * hz))
        val vocalLow = 1 - exp(-2 * PI * 210 / hz)
        val vocalHigh = 1 - exp(-2 * PI * 4600 / hz)
        var echoOn = false
        var send = 0.0
        var wet = 0.0
        var sweep = 0.0
        var cutoff = 0.0
        var update = 0
        for (frame in 0 until frames) {
            val index = begin + frame * ratio
            if (index < 0) {
                repeat(channels) { output.putShort(input.getShort(pos)); pos += 2 }
                continue
            }
            started = true
            val base = index.toInt().coerceAtMost(count - 1)
            val fraction = (index - base).coerceIn(0.0, 1.0)
            if (exit == null && frame >= update) {
                update = frame + 32
                val progress = (index * 1000 / (intro.rate.toDouble() * plan.lengthMs)).coerceIn(0.0, 1.0)
                if (throwEcho) {
                    // Capture the last subdivision, then let its filtered repeats
                    // decay independently of the dry deck after the cut.
                    val t = progress * plan.lengthMs - requireNotNull(plan.pivotMs)
                    send = smoothStep(t, -1.6 * echoMs, -1.1 * echoMs) *
                        (1.0 - smoothStep(t, -.22 * echoMs, 0.0))
                    wet = .34 * (1.0 - smoothStep(progress, .82, 1.0))
                }
                if (eq != null) {
                    eq.weights(progress * plan.lengthMs, weightsA, weightsB, balance)
                } else {
                    val mix = a.mix(progress)
                    val gainA: Double
                    val gainB: Double
                    if (overlay) {
                        // Keep the last accents intact. Gradually restore stereo
                        // detail around the vocal as the old rhythm falls away.
                        val rise = smoothStep(progress, 0.0, .13).toDouble()
                        val open = smoothStep(progress, .40, .96).toDouble()
                        vocal = rise * (1 - open) * balance.coerceIn(.85, 1.08)
                        gainA = 1.0 - smoothStep(progress, .88, 1.0)
                        gainB = open
                        cutsA.fill(0.0)
                        cutsA[1] = .09 * leadPower / (leadPower + 1000000.0)
                        cutsB.fill(0.0)
                    } else {
                        val angle = curve.angle(mix)
                        gainA = curve.outgoing(angle) * (1 - (1 - min(1.0, 1 / balance)) * mix)
                        gainB = curve.incoming(angle) * (1 - (1 - min(1.0, balance)) * (1 - mix))
                        cutsA[0] = a.bass(progress, mix).toDouble()
                        cutsB[0] = b.bass(progress, mix).toDouble()
                        cutsA[1] = a.mids(mix).toDouble()
                        cutsB[1] = b.mids(mix).toDouble()
                        cutsA[2] = a.highs(mix).toDouble()
                        cutsB[2] = b.highs(mix).toDouble()
                    }
                    echoOn = a.echo(progress) > 0
                    if (sweeping) {
                        // The moving crossover replaces the usual fixed-band cuts.
                        cutsA.fill(0.0)
                        cutsB.fill(0.0)
                        sweep = smoothStep(mix, .04, .52).toDouble() * (1 - smoothStep(mix, .52, .96))
                        cutoff = 1 - exp(-2 * PI * (100 * 100.0.pow(mix)) / hz)
                    }
                    for (i in 0..2) {
                        val x = left.power[i]
                        val y = right.power[i]
                        // EQ, gains and masking are constant until the next control update.
                        val duck = 2 * min(x, y) / (x + y + 40000) * .85
                        val ca = cutsA[i]
                        val cb = cutsB[i]
                        weightsA[i] = (1 - ca) * (1 - duck * max(0.0, ca - cb)) * gainA
                        weightsB[i] = (1 - cb) * (1 - duck * max(0.0, cb - ca)) * gainB
                    }
                }
            }
            var lead = 0.0
            if (overlay && vocal > 0) {
                val center = sample(base, 0, true)
                val next = sample(min(count - 1, base + 1), 0, true)
                val mono = center + fraction * (next - center)
                centerLow += vocalLow * (mono - centerLow)
                centerHigh += vocalHigh * (mono - centerHigh)
                lead = (centerHigh - centerLow) * vocal
                leadPower += leadFollow * (lead * lead - leadPower)
            }
            var peak = 0.0
            for (c in 0 until channels) {
                var x = input.getShort(pos).toDouble()
                pos += 2
                if (echoOn) {
                    val old = echo[cursor]
                    echo[cursor] = x + old * .25
                    cursor = (cursor + 1) % echo.size
                    x = .86 * x + .14 * old
                }
                val first = sample(base, c, channels == 1)
                var y = if (index >= count) 0.0 else first +
                    fraction * (sample(min(count - 1, base + 1), c, channels == 1) - first)
                // A deck cut has no EQ or loudness envelope. Keep only the
                // common stereo limiter after the sample-accurate splice.
                if (exit != null) {
                    val value = exit.sample(firstFrame + frame, c, x, y)
                    stereo[c] = value
                    peak = max(peak, abs(value))
                    continue
                }
                if (sweeping) {
                    // Complementary moving crossover. The new low end opens
                    // underneath the receding upper texture of the old track.
                    sweepLow[c] += cutoff * (x - sweepLow[c])
                    sweepHigh[c] += cutoff * (y - sweepHigh[c])
                    x -= sweep * sweepLow[c]
                    y += sweep * (sweepHigh[c] - y)
                }
                left.measure(x, c, alpha, beta, follow)
                right.measure(y, c, alpha, beta, follow)
                var value = lead
                for (i in 0..2) {
                    value += left.split[i] * weightsA[i] + right.split[i] * weightsB[i]
                }
                if (throwEcho) {
                    val delayed = echo[cursor]
                    echo[cursor] = left.split[1] * send + delayed * .39
                    cursor = (cursor + 1) % echo.size
                    value += delayed * wet
                }
                stereo[c] = value
                peak = max(peak, abs(value))
            }
            // Stereo-linked instantaneous attack and smooth release. No added latency.
            limit = min(32000.0 / max(peak, 1.0), limit + (1 - limit) * release)
            for (c in 0 until channels) output.putShort((stereo[c] * limit).roundToInt().toShort())
        }
        lastFrame = min(count.toDouble(), begin + frames * ratio)
        output.flip()
        return output
    }
}

/** Move the midrange separately from the kick. Search one beat either side
 * for a gap between lead lines. Penalize losing the outgoing line after the
 * swap and burying the incoming one before it. No work on the render thread. */
internal fun leadExchange(pair: DjTransition, plan: Blend, hand: Double, beat: Double): Double {
    val a = pair.tail?.structure ?: return hand
    val b = pair.head?.structure ?: return hand
    val radius = min(beat, min(hand, plan.lengthMs - hand) * .55)
    if (radius < 125) return hand
    var best = Double.POSITIVE_INFINITY
    var at = hand
    for (step in -4..4) {
        val shift = radius * step / 4
        val candidate = hand + shift
        var cost = abs(shift) / radius * .55
        for (i in -6..6) {
            val t = (hand + i * radius / 4).roundToLong()
            val left = a.at(plan.startMs + t) ?: return hand
            val right = b.at(plan.cueMs + t) ?: return hand
            val x = max(0.0, left.lead - .4)
            val y = max(0.0, right.lead - .4)
            val share = smoothStep(t.toDouble(), candidate - beat * .6, candidate + beat * .6)
            cost += x * share + y * (1 - share) + 4 * x * y * share * (1 - share)
        }
        if (cost < best) {
            best = cost
            at = candidate
        }
    }
    return at
}

/** Native-speed transition for unrelated rhythms. Give the incoming
 * texture room before transferring bass, then finish the midrange exchange.
 * The weights already include the fader, so no additional gate is applied. */
private class BandHandoff(pair: DjTransition, plan: Blend) {
    private val start = DoubleArray(3)
    private val end = DoubleArray(3)

    init {
        val beat = ((pair.tail?.grid ?: pair.head?.grid)?.barMs?.div(4) ?: 500.0).coerceIn(300.0, 700.0)
        val hand = requireNotNull(plan.swapMs ?: plan.pivotMs).toDouble()
        val mid = if (plan.style == DjStyle.EQ) leadExchange(pair, plan, hand, beat) else hand
        val left = pair.tail?.structure?.at(plan.startMs + mid.toLong())
        val right = pair.head?.structure?.at(plan.cueMs + mid.toLong())
        val competing = (left?.lead ?: 0f) > .55 && (right?.lead ?: 0f) > .55
        val echo = plan.style == DjStyle.ECHO
        val landing = if (!echo && (left == null || right == null)) hand else plan.lengthMs.toDouble()
        fun band(i: Int, before: Double, after: Double) {
            val center = if (i == 1) mid else hand
            start[i] = max(0.0, center - before * beat)
            end[i] = min(landing, center + after * beat)
        }
        if (plan.style == DjStyle.DROP) {
            // Tease the hats, open the mids, then clear the previous kick
            // just before the new one. All bands are fully open on impact.
            band(2, 6.0, -.5)
            band(1, 3.0, -.15)
            band(0, .65, -.025)
        } else if (echo) {
            // Leave room for the delayed repeats. Limit the approach when a
            // short ending would otherwise put almost all the rise before the hit.
            val remaining = (landing - hand) / beat
            band(0, min(1.5, remaining * .75), 2.0)
            band(1, min(2.0, remaining * .75), 3.0)
            band(2, min(2.5, remaining), 2.75)
        } else {
            band(0, 1.15, .55)
            if (competing) band(1, .7, .65) else band(1, 1.8, 1.1)
            band(2, 3.2, .25)
        }
    }

    fun weights(ms: Double, a: DoubleArray, b: DoubleArray, balance: Double) {
        for (i in 0..2) {
            val t = smoothStep(ms, start[i], end[i]).toDouble()
            val angle = t * PI / 2
            val room = 1 - .10 * sin(2 * angle)
            a[i] = cos(angle) * room * (1 - (1 - min(1.0, 1 / balance)) * t)
            b[i] = sin(angle) * room * (1 - (1 - min(1.0, balance)) * (1 - t))
        }
    }
}

/** One producer on the main thread. The audio renderer owns all continuation state. */
internal class DjBus(private val onResume: (String, Long) -> Unit = { _, _ -> }) {
    @Volatile var mixer: DjMixer? = null
    private var resumeUs = 0L
    var discontinuity = false

    fun preroll(id: String): Long {
        val active = mixer ?: return 0L
        return if (active.started && active.nextId == id) active.plannedResumeUs - 250000 else 0L
    }

    fun nextStream() {
        val active = mixer ?: return
        if (!active.started) return
        resumeUs = active.resumeUs
        onResume(active.nextId, resumeUs / 1000)
        discontinuity = true
        mixer = null
    }

    fun skipFrames(timeUs: Long, rate: Int, available: Int): Int {
        if (resumeUs == 0L) return 0
        val frames = (((resumeUs - timeUs) * rate + 500000) / 1000000).coerceIn(0, available.toLong())
        if (frames < available) resumeUs = 0
        return frames.toInt()
    }

    fun reset() {
        mixer = null
        resumeUs = 0
        discontinuity = false
    }
}
