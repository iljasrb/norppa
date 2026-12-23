package app.norppa.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer

/** Dissolves the top and bottom into whatever is behind. Each is a share of the height. */
fun Modifier.fadedEdges(top: Float = 0f, bottom: Float = 0f): Modifier {
    // Eased at both ends: a straight ramp shows as a line where it starts.
    val steps = listOf(0f to 0f, 0.25f to 0.16f, 0.5f to 0.5f, 0.75f to 0.84f, 1f to 1f)
    fun stops(edge: Float) = steps.map { (at, alpha) -> at * edge to Color.Black.copy(alpha = alpha) }
    val all = buildList {
        if (top > 0f) addAll(stops(top)) else add(0f to Color.Black)
        if (bottom > 0f) addAll(stops(bottom).map { (at, colour) -> 1f - at to colour }.reversed())
        else add(1f to Color.Black)
    }
    val mask = Brush.verticalGradient(*all.toTypedArray())
    return graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        // A pixel over the edge: a size with a fraction would leave a line of the picture standing.
        drawRect(
            mask,
            topLeft = Offset(-1f, -1f),
            size = Size(size.width + 2f, size.height + 2f),
            blendMode = BlendMode.DstIn,
        )
    }
}
