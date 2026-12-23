package app.norppa.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.norppa.data.stats.Tag
import app.norppa.ui.theme.Dimens
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlinx.coroutines.delay

/** A circle, by its middle. */
data class Bubble(val x: Float, val y: Float, val r: Float)

/**
 * Packs circles of [radii] into a strip [width] wide, [gap] apart: each touches two that are already
 * there, in the free place nearest the middle. In the order given, so the first is the middle.
 */
fun packBubbles(radii: List<Float>, width: Float, gap: Float): List<Bubble> {
    val placed = mutableListOf<Bubble>()
    fun fits(at: Bubble): Boolean =
        abs(at.x) + at.r <= width / 2 && placed.none { hypot(it.x - at.x, it.y - at.y) < it.r + at.r + gap - 0.01f }
    radii.forEach { wanted ->
        val r = minOf(wanted, width / 2)
        if (placed.isEmpty()) {
            placed += Bubble(0f, 0f, r)
            return@forEach
        }
        val places = buildList {
            placed.forEachIndexed { i, a ->
                // Straight beside one, for the second circle and for when nothing lies between two.
                listOf(1f to 0f, -1f to 0f, 0f to 1f, 0f to -1f).forEach { (dx, dy) ->
                    val far = a.r + r + gap
                    add(Bubble(a.x + dx * far, a.y + dy * far, r))
                }
                for (j in i + 1 until placed.size) {
                    val b = placed[j]
                    val ra = a.r + r + gap
                    val rb = b.r + r + gap
                    val dx = b.x - a.x
                    val dy = b.y - a.y
                    val d = hypot(dx, dy)
                    if (d > ra + rb || d == 0f) continue
                    val along = (ra * ra - rb * rb + d * d) / (2 * d)
                    val off = sqrt((ra * ra - along * along).coerceAtLeast(0f))
                    listOf(off, -off).forEach { o ->
                        add(Bubble(a.x + (along * dx - o * dy) / d, a.y + (along * dy + o * dx) / d, r))
                    }
                }
            }
        }
        placed += places.filter(::fits).minByOrNull { hypot(it.x, it.y) }
            // Under everything else there is always room.
            ?: Bubble(0f, placed.maxOf { it.y + it.r } + r + gap, r)
    }
    return placed
}

/** A lower-case letter is about this wide, for its height. */
private const val LETTER = 0.58f
private const val SMALLEST_TYPE = 9.5f

private fun lines(name: String): List<String> = name.split(' ', '-').filter { it.isNotEmpty() }

/** The tags as bubbles: the more it was listened to, the bigger. They drop in when first seen. */
@Composable
fun TagBubbles(tags: List<Tag>, onOpen: (String) -> Unit) {
    var settled by rememberSaveable { mutableStateOf(false) }
    val shown = remember(tags) { tags.sortedByDescending { it.weight }.take(if (tags.size > 20) 20 else tags.size) }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = Dimens.screenPadding)) {
        val bubbles = remember(shown, maxWidth) {
            val most = shown.maxOf { it.weight }
            val radii = shown.map { tag ->
                val longest = lines(tag.name).maxOfOrNull { it.length } ?: 1
                // By area, as the eye reads it, but never too small for its name.
                val byWeight = 68f * sqrt(tag.weight / most).toFloat()
                maxOf(byWeight, longest * LETTER * SMALLEST_TYPE / 1.7f + 2f, 28f)
            }
            packBubbles(radii, maxWidth.value, gap = 5f)
        }
        val top = bubbles.minOf { it.y - it.r }
        val bottom = bubbles.maxOf { it.y + it.r }
        Box(Modifier.fillMaxWidth().height((bottom - top).dp)) {
            shown.forEachIndexed { index, tag ->
                val bubble = bubbles[index]
                val drop = remember(tag.key) { Animatable(if (settled) 1f else 0f) }
                LaunchedEffect(tag.key) {
                    delay(index * 28L)
                    drop.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow))
                    if (index == shown.lastIndex) settled = true
                }
                BubbleTag(
                    tag,
                    bubble.r,
                    rank = index,
                    Modifier
                        .offset((this@BoxWithConstraints.maxWidth.value / 2 + bubble.x - bubble.r).dp, (bubble.y - bubble.r - top).dp)
                        .graphicsLayer {
                            val share = drop.value
                            scaleX = share.coerceAtLeast(0f)
                            scaleY = scaleX
                            alpha = (share * 2).coerceIn(0f, 1f)
                            // From the middle out to where it belongs.
                            translationX = -bubble.x.dp.toPx() * (1 - share) * 0.6f
                            translationY = -bubble.y.dp.toPx() * (1 - share) * 0.6f
                        },
                ) { onOpen(tag.name) }
            }
        }
    }
}

@Composable
private fun BubbleTag(tag: Tag, radius: Float, rank: Int, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val (ground, ink) = when {
        rank < 3 -> colors.primary to colors.onPrimary
        rank < 9 -> colors.primaryContainer to colors.onPrimaryContainer
        else -> colors.surfaceContainerHighest to colors.onSurface
    }
    val words = remember(tag.name) { lines(tag.name) }
    val longest = words.maxOfOrNull { it.length } ?: 1
    val type = minOf(radius * 1.7f / (longest * LETTER), radius * 1.3f / words.size, 26f).coerceAtLeast(9f)
    Box(
        modifier
            .size((radius * 2).dp)
            .springyClickable(onClick = onClick)
            .clip(CircleShape)
            .background(ground)
            .semantics { contentDescription = "${tag.name}, ${countLabel(tag.tracks, "track")}" },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            words.joinToString("\n"),
            // Of the circle and not of the reader: a larger letter would only be cut off.
            fontSize = (type / androidx.compose.ui.platform.LocalDensity.current.fontScale).sp,
            lineHeight = (type * 1.1f / androidx.compose.ui.platform.LocalDensity.current.fontScale).sp,
            fontWeight = if (rank < 9) FontWeight.SemiBold else FontWeight.Medium,
            color = ink,
            textAlign = TextAlign.Center,
            softWrap = false,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}
