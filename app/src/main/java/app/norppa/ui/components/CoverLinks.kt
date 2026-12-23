@file:OptIn(ExperimentalSharedTransitionApi::class)

package app.norppa.ui.components

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import app.norppa.ui.theme.Motion
import java.util.UUID

/** The space covers travel through between pages, and the page that is composing. */
val LocalCoverSpace = staticCompositionLocalOf<SharedTransitionScope?> { null }
val LocalPageScope = staticCompositionLocalOf<AnimatedVisibilityScope?> { null }

fun playlistCover(routeKey: String) = "playlist/$routeKey"
fun profileCover(id: Long) = "profile/$id"

/**
 * Which cover was touched last for each page. The same playlist can stand on three shelves at once,
 * and only the cover under the finger may be the one that flies.
 */
@Stable
class CoverOrigins {
    class Origin(val instance: String, val url: String?, val size: Dp)

    private val touched = mutableStateMapOf<String, Origin>()

    fun of(key: String): Origin? = touched[key]

    internal fun touch(key: String, origin: Origin) {
        touched[key] = origin
    }
}

val LocalCoverOrigins = staticCompositionLocalOf { CoverOrigins() }

private val Travel = BoundsTransform { _, _ -> Motion.spatial() }

/** [touch] goes on the whole card, [cover] on the picture in it. */
class CoverLink(val touch: Modifier, val cover: Modifier)

/** Ties a cover to the page it opens. */
@Composable
fun rememberCoverLink(key: String, url: String?, size: Dp, corner: Dp): CoverLink {
    val origins = LocalCoverOrigins.current
    // Saved, so that it is still the same cover when the page behind is composed again on the way back.
    val instance = rememberSaveable(key) { UUID.randomUUID().toString() }
    val touch = Modifier.pointerInput(key, url) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            origins.touch(key, CoverOrigins.Origin(instance, url, size))
        }
    }
    val mine = origins.of(key)?.instance == instance
    return CoverLink(touch, if (mine) Modifier.travels(key, corner) else Modifier)
}

/** The other end: the cover at the top of the page itself. */
@Composable
fun Modifier.coverOf(key: String, corner: Dp, enabled: Boolean = true): Modifier =
    if (enabled && LocalCoverOrigins.current.of(key) != null) travels(key, corner) else this

@Composable
private fun Modifier.travels(key: String, corner: Dp): Modifier {
    val space = LocalCoverSpace.current ?: return this
    val page = LocalPageScope.current ?: return this
    val shape = remember(corner) { RoundedCornerShape(corner) }
    return with(space) {
        this@travels.sharedElement(
            rememberSharedContentState(key),
            animatedVisibilityScope = page,
            boundsTransform = Travel,
            clipInOverlayDuringTransition = OverlayClip(shape),
        )
    }
}
