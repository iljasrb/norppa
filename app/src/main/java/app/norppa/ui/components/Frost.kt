package app.norppa.ui.components

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.ceil

/** The page, kept as a picture that the bars floating over it can draw again, blurred. */
class FrostSource internal constructor(internal val page: GraphicsLayer) {
    internal var origin by mutableStateOf(Offset.Zero)
}

@Composable
fun rememberFrostSource(): FrostSource {
    val page = rememberGraphicsLayer()
    return remember(page) { FrostSource(page) }
}

/**
 * What is to be seen through the frosted bars. The [ground] behind the page belongs to the picture:
 * blurred without it, the glass is see-through around words and the sharp ones show underneath.
 */
fun Modifier.frostSource(source: FrostSource, ground: Color): Modifier = onGloballyPositioned { source.origin = it.positionInRoot() }
    .drawWithContent {
        source.page.record {
            drawRect(ground)
            this@drawWithContent.drawContent()
        }
        drawLayer(source.page)
    }

/** A pane of frosted glass over a [FrostSource]. */
class Frost internal constructor(private val source: FrostSource, private val blurred: GraphicsLayer) {
    /** Draws the top [height] pixels of the pane; [position] is where its corner is in the window. */
    internal fun DrawScope.drawFrost(position: Offset, height: Float = size.height) {
        blurred.record(size = IntSize(ceil(size.width).toInt(), ceil(height).toInt())) {
            translate(source.origin.x - position.x, source.origin.y - position.y) { drawLayer(source.page) }
        }
        drawLayer(blurred)
    }
}

@Composable
fun rememberFrost(source: FrostSource): Frost {
    val blurred = rememberGraphicsLayer()
    val radius = with(LocalDensity.current) { 20.dp.toPx() }
    return remember(source, blurred, radius) {
        // Before Android 12 there is no blur; the glass is then nearly solid, see [FrostDefaults].
        blurred.renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
        Frost(source, blurred)
    }
}

object FrostDefaults {
    val tint: Color
        @Composable get() = MaterialTheme.colorScheme.surfaceContainerHigh
            .copy(alpha = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 0.6f else 0.95f)

    /** The light caught by the edge of the glass; it is what separates it from a page as dark as itself. */
    val edge: BorderStroke
        @Composable get() = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
}

@Composable
fun Modifier.frosted(source: FrostSource, shape: Shape): Modifier {
    val frost = rememberFrost(source)
    val tint = FrostDefaults.tint
    var position by remember { mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { position = it.positionInRoot() }
        .clip(shape)
        .drawBehind {
            with(frost) { drawFrost(position) }
            drawRect(tint)
        }
        .border(FrostDefaults.edge, shape)
}
