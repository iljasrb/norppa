package app.norppa.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp

/** [axis] is what stands under the bar, for the few that have something there. */
data class ChartBar(val value: Int, val name: String, val axis: String? = null)

/**
 * One series of counts as bars. The line on top names the largest bar, or the one that was tapped,
 * so no bar has to carry a number.
 */
@Composable
fun BarChart(title: String, bars: List<ChartBar>, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val axisStyle = MaterialTheme.typography.labelSmall.copy(color = colors.onSurfaceVariant)
    val peak = bars.maxOfOrNull { it.value } ?: 0
    var tapped by remember(bars) { mutableStateOf<Int?>(null) }
    val shown = tapped ?: bars.indexOfFirst { it.value == peak }.takeIf { peak > 0 }
    val summary = bars.filter { it.value > 0 }.joinToString { "${it.name}: ${it.value}" }
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            shown?.let { at ->
                Text(
                    "${bars[at].name}  ·  ${countLabel(bars[at].value, "play")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        Canvas(
            Modifier
                .padding(top = 16.dp)
                .fillMaxWidth()
                .height(128.dp)
                .semantics { contentDescription = "$title. ${summary.ifEmpty { "No plays" }}" }
                .pointerInput(bars) {
                    // The whole column answers, not just the bar: a bar of one play is two pixels high.
                    detectTapGestures { at ->
                        val slot = size.width.toFloat() / bars.size
                        val index = (at.x / slot).toInt().coerceIn(bars.indices)
                        tapped = index.takeIf { it != tapped }
                    }
                },
        ) {
            if (bars.isEmpty()) return@Canvas
            val floor = size.height - 20.dp.toPx()
            val slot = size.width / bars.size
            val width = minOf(slot - 2.dp.toPx(), 20.dp.toPx())
            val round = CornerRadius(minOf(4.dp.toPx(), width / 2))
            bars.forEachIndexed { index, bar ->
                val centre = slot * (index + 0.5f)
                if (bar.value > 0) {
                    val top = floor - (floor * bar.value / peak).coerceAtLeast(3.dp.toPx())
                    val shape = Path().apply {
                        addRoundRect(
                            RoundRect(
                                Rect(Offset(centre - width / 2, top), Size(width, floor - top)),
                                topLeft = round,
                                topRight = round,
                            ),
                        )
                    }
                    drawPath(shape, if (index == shown) colors.primary else colors.primary.copy(alpha = 0.45f))
                }
                bar.axis?.let { label ->
                    val text = measurer.measure(label, axisStyle)
                    val x = (centre - text.size.width / 2f).coerceIn(0f, size.width - text.size.width)
                    drawText(text, topLeft = Offset(x, floor + 5.dp.toPx()))
                }
            }
            drawLine(colors.outlineVariant, Offset(0f, floor), Offset(size.width, floor), 1.dp.toPx())
        }
    }
}
