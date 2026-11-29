package app.norppa.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Material 3 Expressive's loading indicator: a shape that turns while it morphs from a rounded
 * square into a circle and back, breathing slightly as it goes.
 *
 * The material3 version this app builds against predates `LoadingIndicator`, so the shape is drawn
 * here rather than adding an alpha artifact for one spinner.
 */
@Composable
fun ExpressiveSpinner(
    modifier: Modifier = Modifier,
    size: Dp = 88.dp,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    val transition = rememberInfiniteTransition(label = "loading")
    val turn by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 1_800, easing = LinearEasing)),
        label = "turn",
    )
    val morph by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        // Rounds off quickly, holds as a circle for a beat, then takes longer to square up again, so
        // the shape reads as a turning polygon rather than a blinking dot.
        animationSpec = infiniteRepeatable(
            animation = keyframes {
                durationMillis = 1_400
                0f at 0 using FastOutSlowInEasing
                1f at 420 using FastOutSlowInEasing
                1f at 560
                0f at 1_400 using FastOutSlowInEasing
            },
        ),
        label = "morph",
    )

    Canvas(modifier.size(size)) {
        val side = this.size.minDimension
        // The square keeps a margin so the widest corner radius still fits, and the radius goes from
        // a rounded square (0.12) to a full circle (half of the drawn square).
        val inset = side * 0.12f
        val drawn = side - inset * 2f
        val corner = drawn * (0.08f + 0.42f * morph)
        rotate(degrees = turn) {
            scale(0.94f + 0.06f * morph, pivot = Offset(center.x, center.y)) {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(inset, inset),
                    size = Size(drawn, drawn),
                    cornerRadius = CornerRadius(corner, corner),
                )
            }
        }
    }
}
