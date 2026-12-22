package app.norppa.ui.components

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import app.norppa.ui.theme.Motion

/**
 * Every menu in the app: rounded, and light enough to stand off a black page or a dark cover.
 *
 * Material's own menu keeps 48dp clear of the screen's bottom edge, which tears it away from a button
 * that is down there. This one always sits right against what opened it.
 */
@Composable
fun AppMenu(expanded: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val shown = remember { MutableTransitionState(false) }
    shown.targetState = expanded
    if (!shown.currentState && !shown.targetState) return

    val density = LocalDensity.current
    var origin by remember { mutableStateOf(TransformOrigin(0f, 0f)) }
    val position = remember(density) {
        with(density) { AgainstAnchor(gap = 6.dp.roundToPx(), margin = 8.dp.roundToPx()) { origin = it } }
    }
    val colors = MaterialTheme.colorScheme
    Popup(position, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        val transition = rememberTransition(shown, label = "Menu")
        val scale by transition.animateFloat({ Motion.fastSpatial() }, label = "Menu scale") { if (it) 1f else 0.8f }
        val alpha by transition.animateFloat({ Motion.fastEffects() }, label = "Menu alpha") { if (it) 1f else 0f }
        Surface(
            Modifier.graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
                transformOrigin = origin
            },
            shape = RoundedCornerShape(20.dp),
            color = colors.onSurface.copy(alpha = 0.13f).compositeOver(colors.surface),
            contentColor = colors.onSurface,
        ) {
            Column(
                Modifier.width(IntrinsicSize.Max).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                content = content,
            )
        }
    }
}

/** Below the anchor, or above it when there is no room below; lined up with whichever side fits. */
private class AgainstAnchor(
    private val gap: Int,
    private val margin: Int,
    private val onOrigin: (TransformOrigin) -> Unit,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val fromLeft = anchorBounds.left
        val fromRight = anchorBounds.right - popupContentSize.width
        val fits = fromLeft + popupContentSize.width <= windowSize.width - margin
        val x = (if (fits) fromLeft else fromRight)
            .coerceIn(margin, maxOf(margin, windowSize.width - margin - popupContentSize.width))
        val below = anchorBounds.bottom + gap
        val above = anchorBounds.top - gap - popupContentSize.height
        val down = below + popupContentSize.height <= windowSize.height - margin || above < margin
        val y = (if (down) below else above)
            .coerceIn(margin, maxOf(margin, windowSize.height - margin - popupContentSize.height))
        // It grows out of the button, not out of its own corner.
        val centre = (anchorBounds.center.x - x) / popupContentSize.width.coerceAtLeast(1).toFloat()
        onOrigin(TransformOrigin(centre.coerceIn(0f, 1f), if (down) 0f else 1f))
        return IntOffset(x, y)
    }
}
