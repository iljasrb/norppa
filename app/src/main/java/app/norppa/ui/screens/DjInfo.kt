package app.norppa.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.R
import app.norppa.playback.DjDetails
import app.norppa.playback.DjPreview
import app.norppa.playback.DjSlice
import app.norppa.playback.decibels
import app.norppa.playback.keyLabel
import app.norppa.ui.components.formatDuration
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun DjInfo(status: String, plan: DjPreview?, progress: StateFlow<Float?>, onJump: (() -> Unit)?) {
    val details = plan?.details
    InfoSection("Auto DJ (Beta)") {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                if (details == null) {
                    Text(status, style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text(details.move, style = MaterialTheme.typography.titleSmall)
                    Text(
                        listOfNotNull(status, details.next).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (onJump != null) {
                FilledTonalIconButton(onClick = onJump, shape = CircleShape) {
                    Icon(painterResource(R.drawable.ic_double_chevron), "Jump to transition")
                }
            }
        }
        if (plan != null && details != null) {
            val done by progress.collectAsStateWithLifecycle()
            MixWave(details, done)
            InfoRows(
                listOf(
                    "Mix starts" to formatDuration(plan.startMs),
                    "Leaves this track" to at(plan.startMs + details.switchMs, details.exit),
                    "Lands in the next" to at(details.landingMs, details.landing),
                    "Tempo" to details.tempo?.let { (from, to) ->
                        val a = from.roundToInt()
                        val b = to.roundToInt()
                        (if (a == b) "$a BPM" else "$a to $b BPM") + if (details.matched) ", matched" else ""
                    },
                    "Key" to details.keys?.let { (from, to) ->
                        if (from == to) keyLabel(from) else "${keyLabel(from)} to ${keyLabel(to)}"
                    },
                    "Volume match" to volume(details),
                ),
            )
        }
    }
}

private fun at(ms: Long, what: String?) = listOfNotNull(formatDuration(ms), what).joinToString(" · ")

private fun volume(details: DjDetails): String = listOfNotNull(
    "this ${decibels(details.outDb)}".takeIf { abs(details.outDb) >= .05 },
    "next ${decibels(details.nextDb)}".takeIf { abs(details.nextDb) >= .05 },
).joinToString(", ").ifEmpty { "Already equal" }

/** This track above the line and the next one below it. What the listener hears is lit. */
@Composable
private fun MixWave(details: DjDetails, progress: Float?) {
    val wave = details.wave
    val colors = MaterialTheme.colorScheme
    val muted = colors.onSurfaceVariant.copy(alpha = .22f)
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LaneLabel("This track", Alignment.Start)
        Canvas(Modifier.fillMaxWidth().height(88.dp)) {
            val rtl = layoutDirection == LayoutDirection.Rtl
            val span = (wave.toMs - wave.fromMs).toFloat()
            fun x(ms: Float) = ((ms - wave.fromMs) / span).let { if (rtl) 1 - it else it } * size.width
            val middle = size.height / 2
            val gap = 1.dp.toPx()
            val lane = middle - gap
            val step = size.width / wave.out.size
            val width = step * .62f

            // Bars of the beat, counted from the switch. Long mixes show every fourth.
            wave.barMs?.let { bar ->
                val every = (if (span / bar > 16) bar * 4 else bar).toFloat()
                var at = details.switchMs - floor((details.switchMs - wave.fromMs) / every) * every
                while (at <= wave.toMs) {
                    drawLine(colors.outlineVariant, Offset(x(at), 0f), Offset(x(at), size.height), 1.dp.toPx())
                    at += every
                }
            }
            fun lane(slices: List<DjSlice>, up: Boolean) = slices.forEachIndexed { i, slice ->
                val left = (if (rtl) slices.lastIndex - i else i) * step + (step - width) / 2
                fun bar(part: Float, color: Color) {
                    val height = max(width, lane * part)
                    drawRoundRect(color, Offset(left, if (up) middle - gap - height else middle + gap),
                        Size(width, height), CornerRadius(width / 2))
                }
                bar(slice.level, muted)
                if (slice.heard > .03f) bar(slice.heard, colors.primary)
            }
            lane(wave.out, up = true)
            lane(wave.into, up = false)

            val turn = x(details.switchMs.toFloat())
            drawLine(colors.onSurfaceVariant, Offset(turn, 0f), Offset(turn, size.height), 1.5.dp.toPx())
            drawCircle(colors.surfaceContainerHigh, 6.dp.toPx(), Offset(turn, middle))
            drawCircle(colors.onSurface, 4.dp.toPx(), Offset(turn, middle))
            if (progress != null) {
                val now = x((progress * details.lengthMs).coerceAtMost(wave.toMs.toFloat()))
                drawLine(colors.onSurface, Offset(now, 0f), Offset(now, size.height), 3.dp.toPx(), StrokeCap.Round)
            }
        }
        LaneLabel("Next track", Alignment.End)
    }
}

@Composable
private fun ColumnScope.LaneLabel(text: String, side: Alignment.Horizontal) = Text(
    text,
    Modifier.align(side),
    style = MaterialTheme.typography.labelSmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)
