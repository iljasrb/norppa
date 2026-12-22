package app.norppa.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import app.norppa.ui.theme.Motion
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterIsInstance

/** Long enough for a spring to be seen moving before a quick tap lets go of it. */
private const val HOLD_MS = 140L

/**
 * Pressed, and for a moment after. A tap inside a scrolling list presses and releases in the same
 * frame, so the plain pressed state never moves anything the eye can catch.
 */
@Composable
fun InteractionSource.collectIsHeldAsState(): State<Boolean> {
    val held = remember(this) { mutableStateOf(false) }
    LaunchedEffect(this) {
        var pressedAt = 0L
        interactions.filterIsInstance<PressInteraction>().collectLatest { event ->
            if (event is PressInteraction.Press) {
                pressedAt = System.nanoTime()
                held.value = true
            } else {
                delay(HOLD_MS - (System.nanoTime() - pressedAt) / 1_000_000)
                held.value = false
            }
        }
    }
    return held
}

/** Shrinks under the finger and springs back. */
@Composable
fun Modifier.pressScale(interaction: InteractionSource, pressed: Float = 0.92f): Modifier {
    val held = interaction.collectIsHeldAsState()
    val scale = animateFloatAsState(if (held.value) pressed else 1f, Motion.fastSpatial(), label = "Press")
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

/** For cards and covers: the whole thing answers the press, so it needs no ripple on top. */
@Composable
fun Modifier.springyClickable(onLongClick: (() -> Unit)? = null, onClick: () -> Unit): Modifier {
    val interaction = remember { MutableInteractionSource() }
    return pressScale(interaction, pressed = 0.95f).combinedClickable(
        interactionSource = interaction,
        indication = null,
        onLongClick = onLongClick,
        onClick = onClick,
    )
}
