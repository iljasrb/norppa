package app.norppa.ui.theme

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.material3.MotionScheme
import androidx.compose.ui.Modifier

/**
 * How everything in the app moves: Material 3 Expressive's springs, and the few transitions built
 * from them. Anything that travels or changes size uses a spatial spring, which overshoots; anything
 * that only fades or changes colour uses an effects spring, which never does.
 *
 * Screens take their motion from here instead of naming durations, so the app speeds up, slows down
 * or calms down in one place.
 */
object Motion {
    val scheme: MotionScheme = MotionScheme.expressive()

    /** Buttons, icons, rows: small things that answer a finger. */
    fun <T> fastSpatial(): FiniteAnimationSpec<T> = scheme.fastSpatialSpec()

    /** Covers, panes and pages. */
    fun <T> spatial(): FiniteAnimationSpec<T> = scheme.defaultSpatialSpec()

    fun <T> fastEffects(): FiniteAnimationSpec<T> = scheme.fastEffectsSpec()
    fun <T> effects(): FiniteAnimationSpec<T> = scheme.defaultEffectsSpec()

    /** For a background that should be felt rather than seen to change. */
    fun <T> slowEffects(): FiniteAnimationSpec<T> = scheme.slowEffectsSpec()

    val appear: EnterTransition get() = fadeIn(effects())
    val vanish: ExitTransition get() = fadeOut(fastEffects())

    /** One thing in place of another, with nothing to say about where either came from. */
    fun fade(): ContentTransform = ContentTransform(appear, vanish, sizeTransform = SizeTransform(clip = false))

    /** One glyph becoming another inside a button. */
    fun glyph(): ContentTransform = ContentTransform(
        targetContentEnter = fadeIn(fastEffects()) + scaleIn(fastSpatial(), initialScale = 0.5f),
        initialContentExit = fadeOut(fastEffects()) + scaleOut(fastSpatial(), targetScale = 0.5f),
        sizeTransform = null,
    )

    /** Words change by rising into place. */
    fun words(): ContentTransform = ContentTransform(
        targetContentEnter = fadeIn(effects()) + slideInVertically(spatial()) { it / 3 },
        initialContentExit = fadeOut(fastEffects()) + slideOutVertically(spatial()) { -it / 4 },
        sizeTransform = SizeTransform(clip = false),
    )

    /** A new cover settles where the old one was. */
    fun cover(): ContentTransform = ContentTransform(
        targetContentEnter = fadeIn(effects()) + scaleIn(spatial(), initialScale = 0.86f),
        initialContentExit = fadeOut(fastEffects()) + scaleOut(spatial(), targetScale = 0.94f),
        sizeTransform = SizeTransform(clip = false),
    )

    /** Two panes side by side; [direction] is 1 when the new one lies to the right. */
    fun pane(direction: Int): ContentTransform = ContentTransform(
        targetContentEnter = fadeIn(effects()) + slideInHorizontally(spatial()) { direction * it / 6 },
        initialContentExit = fadeOut(fastEffects()) + slideOutHorizontally(spatial()) { -direction * it / 10 },
        sizeTransform = null,
    )

    /** Pages. A page that opens comes from the right and pushes the last one a little aside. */
    fun pageEnter(direction: Int): EnterTransition =
        fadeIn(effects()) + slideInHorizontally(spatial()) { direction * it / 5 }

    fun pageExit(direction: Int): ExitTransition =
        fadeOut(fastEffects()) + slideOutHorizontally(spatial()) { -direction * it / 12 }
}

/** How a row of a list arrives, leaves and makes room. */
fun LazyItemScope.itemMotion(): Modifier = Modifier.animateItem(
    fadeInSpec = Motion.effects(),
    placementSpec = Motion.spatial(),
    fadeOutSpec = Motion.fastEffects(),
)
