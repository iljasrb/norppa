package app.norppa.ui.components

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.DraggableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.mandatorySystemGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.pow

/**
 * The player surface: a bottom sheet whose collapsed state is the now-playing bar and whose expanded
 * state is the full player.
 *
 * This is Metrolist's sheet, ported rather than reinvented — ViMusic's sheet with Metrolist's morph and
 * motion work on top of it. The whole point of it is that the two states are *one measured tree*: the
 * panel is never re-created, never re-measured and never re-clipped from scratch while it moves, which
 * is what stops the flicker and the one-frame delay a hand-rolled version always has. The collapsed
 * card's own bounds are measured and become the clip the sheet grows out of, so the bar does not fade
 * into a new panel: the bar *is* the panel, clipped down to itself.
 *
 * Gestures live here too, and only here: one vertical drag gesture on the sheet decides between the
 * anchors, follows the finger exactly, and hands its velocity to a spring. Nested scrolling pulls the
 * sheet down only when the list underneath is already at its top.
 */

// ---------------------------------------------------------------------------------------------
// Container: the collapsed card tells the sheet what it looks like.
// ---------------------------------------------------------------------------------------------

internal val LocalPlayerSheetContainer = staticCompositionLocalOf<PlayerSheetContainerState?> { null }

/** How far the sheet is open, for what settles into place inside it. Read it while drawing. */
internal val LocalSheetProgress = staticCompositionLocalOf<() -> Float> { { 1f } }

/** Arrives [distance] late: the further down the player something is, the longer its way up. */
@Composable
internal fun Modifier.risesWithSheet(distance: Dp): Modifier {
    val progress = LocalSheetProgress.current
    return graphicsLayer { translationY = distance.toPx() * (1f - progress().coerceIn(0f, 1f)) }
}

internal class PlayerSheetContainerState {
    var style by mutableStateOf<PlayerSheetContainerStyle?>(null)
}

internal data class PlayerSheetContainerStyle(
    val color: Color,
    val cornerRadius: Dp,
    val expressive: Boolean,
    val elevation: Dp,
    val border: BorderStroke?,
    /** Zero for a bar that is docked onto the navigation bar rather than floating above it. */
    val bottomCornerRadius: Dp = cornerRadius,
) {
    fun shape(progress: Float): Shape {
        val clamped = progress.coerceIn(0f, 1f)
        // Stays a card nearly all the way, and only squares off where it meets the edges of the screen.
        val round = 1f - clamped * clamped * clamped
        val radius = cornerRadius * round
        val bottom = bottomCornerRadius * round
        return if (expressive && clamped < EXPRESSIVE_SHAPE_MAX_PROGRESS) {
            val smoothing =
                EXPRESSIVE_SHAPE_SMOOTHNESS_PERCENT * (1f - clamped / EXPRESSIVE_SHAPE_MAX_PROGRESS)
            ExpressiveMiniPlayerShape(radius, radius, bottom, bottom, smoothnessPercent = smoothing.toInt())
        } else {
            androidx.compose.foundation.shape.RoundedCornerShape(
                topStart = radius,
                topEnd = radius,
                bottomEnd = bottom,
                bottomStart = bottom,
            )
        }
    }
}

private const val EXPRESSIVE_SHAPE_MAX_PROGRESS = 0.2f
private const val FROST_MAX_PROGRESS = 0.25f
private const val EXPRESSIVE_SHAPE_SMOOTHNESS_PERCENT = 60

/**
 * The card the bar is drawn on. Inside a sheet it draws nothing itself: it only reports its colour,
 * shape, elevation and border to the sheet, which paints and clips them, so the bar and the player are
 * the same surface rather than two surfaces that happen to line up at rest.
 */
@Composable
fun PlayerSheetSurface(
    modifier: Modifier = Modifier,
    color: Color,
    cornerRadius: Dp,
    elevation: Dp,
    border: BorderStroke? = null,
    expressive: Boolean = false,
    bottomCornerRadius: Dp = cornerRadius,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val container = LocalPlayerSheetContainer.current
    val style =
        remember(color, cornerRadius, expressive, elevation, border, bottomCornerRadius) {
            PlayerSheetContainerStyle(color, cornerRadius, expressive, elevation, border, bottomCornerRadius)
        }
    SideEffect { container?.style = style }
    val shape = remember(style) { style.shape(0f) }
    val surfaceModifier = modifier
    val surfaceColor = if (container == null) color else Color.Transparent
    val surfaceElevation = if (container == null) elevation else 0.dp
    val surfaceBorder = if (container == null) border else null
    if (onClick == null) {
        Surface(
            modifier = surfaceModifier,
            shape = shape,
            color = surfaceColor,
            shadowElevation = surfaceElevation,
            border = surfaceBorder,
            content = content,
        )
    } else {
        Surface(
            onClick = onClick,
            modifier = surfaceModifier,
            shape = shape,
            color = surfaceColor,
            shadowElevation = surfaceElevation,
            border = surfaceBorder,
            content = content,
        )
    }
}

/**
 * Where the sheet is clipped on its way between the two states: the collapsed card's own rectangle,
 * grown to the whole window. The card is the top of the sheet, full width and [cardHeightPx] tall,
 * which is where the collapsed content is laid out, so nothing has to be measured to know it.
 */
internal fun playerSheetBounds(
    size: Size,
    cardHeightPx: Float,
    cardMarginPx: Float,
    progress: Float,
): Rect = lerp(
    Rect(cardMarginPx, 0f, size.width - cardMarginPx, cardHeightPx.coerceIn(0f, size.height)),
    Rect(Offset.Zero, size),
    progress.coerceIn(0f, 1f),
)

internal class PlayerSheetClipShape(
    private val cardHeightPx: Float,
    private val cardMarginPx: Float,
    private val style: PlayerSheetContainerStyle,
    private val progress: Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val rect = playerSheetBounds(size, cardHeightPx, cardMarginPx, progress)
        return when (val outline = style.shape(progress).createOutline(rect.size, layoutDirection, density)) {
            is Outline.Rectangle -> Outline.Rectangle(outline.rect.translate(rect.topLeft))
            is Outline.Rounded ->
                Outline.Rounded(
                    with(outline.roundRect) {
                        RoundRect(rect, topLeftCornerRadius, topRightCornerRadius, bottomRightCornerRadius, bottomLeftCornerRadius)
                    },
                )
            // Copy instead of translating the inner shape's path, which that shape may reuse.
            is Outline.Generic -> Outline.Generic(Path().apply { addPath(outline.path, rect.topLeft) }.settled())
        }
    }
}

/**
 * Fades driven by the motion scheme rather than by hand-tuned ramps, so the bar leaving and the player
 * arriving run at the same speed as every other transition in the app.
 */
internal class PlayerSheetMotion(
    scheme: MotionScheme,
) {
    private val effects = TargetBasedAnimation(scheme.fastEffectsSpec<Float>(), Float.VectorConverter, 0f, 1f)

    private fun alpha(phase: Float): Float =
        effects.getValueFromNanos((phase.coerceIn(0f, 1f) * effects.durationNanos).toLong()).coerceIn(0f, 1f)

    // Both directions use the same boundary, including when a drag reverses mid-transition.
    private val handoff = 0.1f

    fun expandedAlpha(progress: Float): Float = alpha((progress - handoff) / (0.3f - handoff))

    fun collapsedAlpha(progress: Float): Float = alpha(1f - progress / handoff)
}

// ---------------------------------------------------------------------------------------------
// Shapes used while moving.
// ---------------------------------------------------------------------------------------------

private object HiddenSheetContentShape : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline = Outline.Rectangle(Rect.Zero)
}

private class BottomSheetClipShape(
    private val progress: Float,
    private val cornerRadius: Float,
    private val collapsedHeaderHeightPx: Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val p = progress.coerceIn(0f, 1f)
        val visibleHeight =
            if (p <= 0f) {
                collapsedHeaderHeightPx
            } else {
                collapsedHeaderHeightPx + (size.height - collapsedHeaderHeightPx) * p
            }
        val visibleBottom = visibleHeight.coerceIn(0f, size.height)
        return if (cornerRadius > 0f) {
            // A four-corner rounded rect, so no path is built per frame while dragging.
            Outline.Rounded(
                RoundRect(
                    rect = Rect(0f, 0f, size.width, visibleBottom + cornerRadius * 2f),
                    cornerRadius = CornerRadius(cornerRadius),
                ),
            )
        } else {
            Outline.Rectangle(Rect(0f, 0f, size.width, visibleBottom))
        }
    }
}

/** Keeps one clip shape per sheet progress value, and one outline per size, per frame. */
private class PlayerSheetOutlineCache {
    private var cardHeightPx = Float.NaN
    private var cardMarginPx = Float.NaN
    private var style: PlayerSheetContainerStyle? = null
    private var progress = Float.NaN
    private var shape: Shape? = null

    fun shape(
        cardHeightPx: Float,
        cardMarginPx: Float,
        style: PlayerSheetContainerStyle,
        progress: Float,
    ): Shape {
        val cached = shape
        if (cached != null && this.cardHeightPx == cardHeightPx && this.cardMarginPx == cardMarginPx &&
            this.style == style && this.progress == progress
        ) {
            return cached
        }
        this.cardHeightPx = cardHeightPx
        this.cardMarginPx = cardMarginPx
        this.style = style
        this.progress = progress
        return MemoizedOutlineShape(PlayerSheetClipShape(cardHeightPx, cardMarginPx, style, progress)).also { shape = it }
    }
}

private class MemoizedOutlineShape(
    private val delegate: Shape,
) : Shape {
    private var size = Size.Unspecified
    private var layoutDirection: LayoutDirection? = null
    private var density = Float.NaN
    private var outline: Outline? = null

    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val cached = outline
        if (cached != null && this.size == size && this.layoutDirection == layoutDirection && this.density == density.density) {
            return cached
        }
        return delegate.createOutline(size, layoutDirection, density).also {
            outline = it
            this.size = size
            this.layoutDirection = layoutDirection
            this.density = density.density
        }
    }
}

// ---------------------------------------------------------------------------------------------
// The sheet.
// ---------------------------------------------------------------------------------------------

@Composable
fun BottomSheet(
    state: BottomSheetState,
    modifier: Modifier = Modifier,
    collapsedHeaderHeight: Dp = state.collapsedBound,
    /** Height of the card the sheet is clipped to while collapsed; sits at the top of the header. */
    collapsedCardHeight: Dp = collapsedHeaderHeight,
    /** Side margin of that card, so a floating bar grows from its own rectangle, not the full width. */
    collapsedCardMargin: Dp = 0.dp,
    /** What the collapsed card is made of, if it is see-through. It turns solid as the sheet opens. */
    collapsedFrost: Frost? = null,
    background: @Composable (BoxScope.() -> Unit) = { },
    collapsedContentAlpha: (Float) -> Float = { progress -> 1f - (progress * 4).coerceAtMost(1f) },
    contentAlpha: (Float) -> Float = { progress -> ((progress - 0.15f) * 4).coerceIn(0f, 1f) },
    isCollapsedContentClickable: Boolean = true,
    collapsedContent: @Composable BoxScope.() -> Unit,
    isExpandable: Boolean = true,
    isDraggableWhenCollapsed: Boolean = true,
    preserveContentWhenCollapsed: Boolean = false,
    morphCollapsedContainer: Boolean = false,
    backHandlerEnabled: Boolean = true,
    predictiveBack: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val density = LocalDensity.current
    val container = remember(morphCollapsedContainer) {
        if (morphCollapsedContainer) PlayerSheetContainerState() else null
    }
    val outlineCache = remember { PlayerSheetOutlineCache() }
    val progress = remember(state) { { state.progress } }
    val motionScheme = MaterialTheme.motionScheme
    val motion = remember(motionScheme) { PlayerSheetMotion(motionScheme) }
    val expandedColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 1f)
    val expandedAlpha = if (morphCollapsedContainer) motion::expandedAlpha else contentAlpha
    val miniPlayerAlpha = if (morphCollapsedContainer) motion::collapsedAlpha else collapsedContentAlpha

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val mandatoryGestureBottom by rememberUpdatedState(WindowInsets.mandatorySystemGestures.getBottom(density))
    val currentHeaderHeight by rememberUpdatedState(collapsedHeaderHeight)

    val isOpening by remember(state) { derivedStateOf { state.progress > 0f } }
    val handlesBack by remember(state) {
        derivedStateOf { state.progress > 0.2f && !state.isDismissed }
    }
    val backProgress =
        if (predictiveBack) {
            rememberSheetBackProgress(enabled = backHandlerEnabled && handlesBack) {
                state.collapseSoft().join()
            }
        } else {
            null
        }
    val haptics = rememberHaptics()
    LaunchedEffect(state) {
        var last: Boolean? = null
        androidx.compose.runtime.snapshotFlow {
            when {
                state.isSettledExpanded -> true
                state.isSettledCollapsed -> false
                else -> null
            }
        }.collect { expanded ->
            if (expanded != null) {
                if (last != null && last != expanded) haptics(Haptic.STEP)
                last = expanded
            }
        }
    }
    LaunchedEffect(state.isExpanded) {
        if (state.isExpanded) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
    }

    val dragGestureModifier =
        if (isExpandable) {
            Modifier.pointerInput(state) {
                val velocityTracker = VelocityTracker()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val headerHeightPx = with(density) { currentHeaderHeight.toPx() }
                    if (state.isCollapsed && down.position.y > headerHeightPx) return@awaitEachGesture
                    val translationY = with(density) { (state.expandedBound - state.value).toPx().coerceAtLeast(0f) }
                    val dragAccepted = down.position.y + translationY < size.height - mandatoryGestureBottom
                    if (!dragAccepted) return@awaitEachGesture

                    velocityTracker.resetTracking()
                    var verticalGesture: Boolean? = null
                    val drag =
                        awaitTouchSlopOrCancellation(down.id) { change, overSlop ->
                            if (verticalGesture == null) {
                                val direction = if (overSlop == Offset.Zero) change.position - down.position else overSlop
                                verticalGesture = abs(direction.y) > abs(direction.x)
                            }
                            if (verticalGesture == true) {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                                velocityTracker.addPointerInputChange(change)
                                change.consume()
                                state.dispatchRawDelta(overSlop.y)
                            }
                        } ?: return@awaitEachGesture
                    state.isDragging = true
                    var completed = false
                    try {
                        completed =
                            verticalDrag(drag.id) { change ->
                                velocityTracker.addPointerInputChange(change)
                                state.dispatchRawDelta(change.positionChange().y)
                                change.consume()
                            }
                    } finally {
                        state.isDragging = false
                        if (!completed) state.resumeAnimation()
                    }
                    if (completed) {
                        val velocity = -velocityTracker.calculateVelocity().y
                        velocityTracker.resetTracking()
                        state.performFling(velocity)
                    } else {
                        velocityTracker.resetTracking()
                    }
                }
            }
        } else {
            Modifier
        }

    Box(
        modifier =
            modifier
                .graphicsLayer {
                    alpha =
                        if (morphCollapsedContainer) {
                            state.progress.coerceIn(0f, 1f)
                        } else {
                            (1.4f * (state.progress.coerceAtLeast(0.1f) - 0.1f).pow(0.5f)).coerceIn(0f, 1f)
                        }
                }.fillMaxSize(),
        content = background,
    )
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .graphicsLayer {
                    val y =
                        (state.expandedBound - state.value)
                            .toPx()
                            .coerceAtLeast(0f)
                    translationY = y
                    val style = container?.style
                    val cardHeightPx = collapsedCardHeight.toPx()
                    val cardMarginPx = collapsedCardMargin.toPx()
                    shape =
                        if (style != null) {
                            outlineCache.shape(cardHeightPx, cardMarginPx, style, state.progress.coerceIn(0f, 1f))
                        } else {
                            BottomSheetClipShape(
                                progress = state.progress,
                                cornerRadius =
                                    if (state.isSettledExpanded) 0f else 16.dp.toPx() * (1f - state.progress.coerceIn(0f, 1f)),
                                collapsedHeaderHeightPx = collapsedHeaderHeight.toPx(),
                            )
                        }
                    shadowElevation = if (style != null) style.elevation.toPx() * (1f - state.progress.coerceIn(0f, 0.5f) * 2f) else 0f
                    clip = true
                }
                .drawWithContent {
                    val style = container?.style
                    val cardHeightPx = collapsedCardHeight.toPx()
                    val cardMarginPx = collapsedCardMargin.toPx()
                    val progress = state.progress.coerceIn(0f, 1f)
                    val outline =
                        if (style != null) {
                            outlineCache.shape(cardHeightPx, cardMarginPx, style, progress).createOutline(size, layoutDirection, this)
                        } else {
                            BottomSheetClipShape(
                                progress,
                                if (state.isSettledExpanded) 0f else 16.dp.toPx() * (1f - progress),
                                collapsedHeaderHeight.toPx(),
                            ).createOutline(size, layoutDirection, this)
                        }
                    if (morphCollapsedContainer) {
                        val solid = (progress / FROST_MAX_PROGRESS).coerceAtMost(1f)
                        if (collapsedFrost != null && style != null && solid < 1f) {
                            val offset = Offset(0f, (state.expandedBound - state.value).toPx().coerceAtLeast(0f))
                            val height = playerSheetBounds(size, cardHeightPx, cardMarginPx, progress).height
                            with(collapsedFrost) { drawFrost(offset, height) }
                        }
                        val color = if (style != null) {
                            val alpha = if (collapsedFrost != null) lerp(style.color.alpha, 1f, solid) else 1f
                            lerpColor(style.color, expandedColor, progress).copy(alpha = alpha)
                        } else {
                            expandedColor
                        }
                        drawOutline(outline, color)
                    }
                    // The layer above already clips to this outline; clipping again doubles the mask cost.
                    drawContent()
                    if (style?.border != null && progress < 1f) {
                        drawOutline(outline, style.border.brush, alpha = 1f - progress, style = Stroke(style.border.width.toPx() * 2f))
                    }
                }.then(if (state.isCollapsed && !isDraggableWhenCollapsed) Modifier else dragGestureModifier),
    ) {
        if (!state.isDismissed && (preserveContentWhenCollapsed || (isOpening && !state.isCollapsed))) {
            Box(
                modifier =
                    Modifier
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            layout(placeable.width, placeable.height) {
                                // Placed before it can be seen, so that the first frame of it is not also its first layout.
                                if (!state.isCollapsed && !state.isDismissed) {
                                    placeable.placeRelative(0, 0)
                                }
                            }
                        }.fillMaxSize()
                        .focusProperties {
                            onEnter = { if (!state.isExpanded) cancelFocusChange() }
                            onExit = { if (state.isExpanded) cancelFocusChange() }
                        }.focusGroup()
                        .semantics {
                            if (!state.isExpanded) hideFromAccessibility()
                        }
                        .graphicsLayer {
                            alpha = expandedAlpha(state.progress).coerceIn(0f, 1f)
                            compositingStrategy =
                                if (alpha > 0f && alpha < 1f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                            if (backProgress != null) {
                                applySheetBackTransform(
                                    backProgress.value,
                                    (state.expandedBound - state.value).toPx().coerceAtLeast(0f),
                                )
                            }
                        },
            ) {
                CompositionLocalProvider(LocalSheetBackProgress provides backProgress, LocalSheetProgress provides progress) {
                    content()
                }
            }
        }

        if (!state.isDismissed) {
            val collapsedModifier =
                Modifier
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        layout(placeable.width, placeable.height) {
                            if (!state.isExpanded && miniPlayerAlpha(state.progress) > 0f) {
                                placeable.placeRelative(0, 0)
                            } else if (morphCollapsedContainer) {
                                placeable.placeRelativeWithLayer(0, 0) {
                                    shape = HiddenSheetContentShape
                                    clip = true
                                }
                            }
                        }
                    }.focusProperties {
                        onEnter = { if (state.isExpanded || miniPlayerAlpha(state.progress) <= 0f) cancelFocusChange() }
                    }.focusGroup()
                    .semantics {
                        if (state.isExpanded || miniPlayerAlpha(state.progress) <= 0f) hideFromAccessibility()
                    }.graphicsLayer {
                        compositingStrategy = if (morphCollapsedContainer) CompositingStrategy.Auto else CompositingStrategy.ModulateAlpha
                        alpha = miniPlayerAlpha(state.progress).coerceIn(0f, 1f)
                    }.then(
                        if (isCollapsedContentClickable) {
                            Modifier.focusProperties { canFocus = false }.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { if (isExpandable) state.expandSoft() },
                            )
                        } else {
                            Modifier
                        },
                    ).fillMaxWidth()
                    .height(collapsedHeaderHeight)

            Box(modifier = collapsedModifier) {
                CompositionLocalProvider(LocalPlayerSheetContainer provides container) {
                    collapsedContent()
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// State.
// ---------------------------------------------------------------------------------------------

/**
 * A surface the size of the screen lands without a bounce: past either end there is nothing to show
 * but a gap. Critically damped, at this natural frequency per second.
 */
private const val SHEET_FREQUENCY = 20f
private val spatialSpec: AnimationSpec<Dp> = spring(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = SHEET_FREQUENCY * SHEET_FREQUENCY,
    visibilityThreshold = Dp.VisibilityThreshold,
)

@Stable
class BottomSheetState(
    draggableState: DraggableState,
    private val coroutineScope: CoroutineScope,
    private val animatable: Animatable<Dp, AnimationVector1D>,
    private val onAnchorChanged: (Int) -> Unit,
    initialCollapsedBound: Dp,
    initialAnchor: Int = DISMISSED_ANCHOR,
    private val density: () -> Density,
    private val isDismissible: Boolean = true,
) : DraggableState by draggableState {
    var collapsedBound by mutableStateOf(initialCollapsedBound)
        private set
    var targetAnchor by mutableIntStateOf(initialAnchor)
        private set

    private fun changeAnchor(anchor: Int) {
        targetAnchor = anchor
        onAnchorChanged(anchor)
    }

    private var onDismissComplete: (() -> Unit)? = null
    internal var isDragging by mutableStateOf(false)

    val isSettledCollapsed by derivedStateOf { isCollapsed && !isDragging && !animatable.isRunning }
    val isSettledExpanded by derivedStateOf { value == expandedBound && !isDragging && !animatable.isRunning }

    private fun completeDismissal() {
        val callback = onDismissComplete
        onDismissComplete = null
        callback?.invoke()
    }

    internal suspend fun updateBounds(
        dismissed: Dp,
        expanded: Dp,
        collapsed: Dp,
        targetAnchor: Int,
    ) {
        val lowerBound = if (isDismissible) dismissed else collapsed
        this.targetAnchor = targetAnchor
        val target =
            when (targetAnchor) {
                EXPANDED_ANCHOR -> expanded
                COLLAPSED_ANCHOR -> collapsed
                DISMISSED_ANCHOR -> dismissed
                else -> error("Unknown BottomSheet anchor")
            }
        val wasAnimating = animatable.isRunning
        if (dismissedBound == lowerBound && expandedBound == expanded && collapsedBound == collapsed) {
            if (!isDragging && !wasAnimating && value != target) animatable.snapTo(target)
            return
        }
        val velocity = animatable.velocity
        val resizedValue =
            when {
                !isDragging && !wasAnimating -> target
                isDismissed -> dismissed
                isCollapsed -> collapsed
                isExpanded -> expanded
                value < collapsedBound ->
                    dismissed + (collapsed - dismissed) *
                        ((value - dismissedBound) / (collapsedBound - dismissedBound)).coerceIn(0f, 1f)
                else -> collapsed + (expanded - collapsed) * progress.coerceIn(0f, 1f)
            }
        collapsedBound = collapsed
        dismissedBound = lowerBound.coerceAtMost(expanded)
        expandedBound = expanded
        animatable.updateBounds(dismissedBound, expanded)
        animatable.snapTo(resizedValue)
        if (wasAnimating) {
            coroutineScope.launch {
                animatable.animateTo(target, spatialSpec, initialVelocity = velocity)
                if (targetAnchor == DISMISSED_ANCHOR) completeDismissal()
            }
        }
    }

    // Animatable bounds are not snapshot state; mirror them so layers and progress follow resizes.
    var dismissedBound by mutableStateOf(animatable.lowerBound ?: 0.dp)
        private set

    var expandedBound by mutableStateOf(animatable.upperBound ?: initialCollapsedBound)
        private set

    val value by animatable.asState()

    val isDismissed by derivedStateOf {
        isDismissible && abs(value.value - dismissedBound.value) < 0.5f
    }

    val isCollapsed by derivedStateOf {
        abs(value.value - collapsedBound.value) < 0.5f
    }

    val isExpanded by derivedStateOf {
        abs(value.value - expandedBound.value) < 0.5f
    }

    val progress by derivedStateOf {
        if (expandedBound > collapsedBound) (value - collapsedBound) / (expandedBound - collapsedBound) else 0f
    }

    /** Goes on at the [velocity] it already has, but never so fast that it would shoot past [target]. */
    private suspend fun settle(target: Dp, velocity: Dp) {
        val way = (target - animatable.value).value
        val most = abs(way) * SHEET_FREQUENCY
        val towards = velocity.value.coerceIn(-most, most).takeIf { it * way > 0f } ?: 0f
        animatable.animateTo(target, spatialSpec, initialVelocity = towards.dp)
    }

    private fun collapse(velocity: Dp = animatable.velocity): Job {
        onDismissComplete = null
        changeAnchor(COLLAPSED_ANCHOR)
        return coroutineScope.launch { settle(collapsedBound, velocity) }
    }

    private fun expand(velocity: Dp = animatable.velocity) {
        onDismissComplete = null
        changeAnchor(EXPANDED_ANCHOR)
        coroutineScope.launch { settle(expandedBound, velocity) }
    }

    fun collapseSoft(): Job = collapse()

    fun expandSoft() = expand()

    fun dismiss(onComplete: (() -> Unit)? = null) {
        if (!isDismissible) {
            collapseSoft()
            return
        }
        onDismissComplete = onComplete
        changeAnchor(DISMISSED_ANCHOR)
        coroutineScope.launch {
            animatable.lowerBound?.let {
                animatable.animateTo(it, spatialSpec)
                completeDismissal()
            }
        }
    }

    internal fun resumeAnimation() {
        coroutineScope.launch {
            val target =
                when (targetAnchor) {
                    EXPANDED_ANCHOR -> expandedBound
                    COLLAPSED_ANCHOR -> collapsedBound
                    DISMISSED_ANCHOR -> dismissedBound
                    else -> error("Unknown BottomSheet anchor")
                }
            animatable.animateTo(target, spatialSpec)
            if (targetAnchor == DISMISSED_ANCHOR) completeDismissal()
        }
    }

    fun snapTo(value: Dp) {
        coroutineScope.launch { animatable.snapTo(value) }
    }

    /** A finger left the sheet: the distance decides unless it was thrown. */
    fun performFling(velocity: Float) {
        val thrown = with(density()) { velocity.toDp() }
        if (velocity > 250) {
            expand(thrown)
        } else if (velocity < -250) {
            collapse(thrown)
        } else {
            val expandThreshold = collapsedBound + (expandedBound - collapsedBound) / 2
            if (value < expandThreshold) collapse(thrown) else expand(thrown)
        }
    }

    val preUpPostDownNestedScrollConnection: NestedScrollConnection =
        object : NestedScrollConnection {
            var isTopReached = false

            override fun onPreScroll(
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (isExpanded && available.y < 0) isTopReached = false
                return if (!isExpanded && available.y < 0 && source == NestedScrollSource.UserInput) {
                    isDragging = true
                    dispatchRawDelta(available.y)
                    available
                } else if (isTopReached && available.y < 0 && source == NestedScrollSource.UserInput) {
                    isDragging = true
                    dispatchRawDelta(available.y)
                    available
                } else {
                    Offset.Zero
                }
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f) isTopReached = true
                return if (isTopReached && available.y != 0f && source == NestedScrollSource.UserInput) {
                    isDragging = true
                    dispatchRawDelta(available.y)
                    available
                } else {
                    Offset.Zero
                }
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                isDragging = false
                return if (isTopReached || (!isExpanded && !isCollapsed)) {
                    performFling(-available.y)
                    available
                } else {
                    Velocity.Zero
                }
            }

            override suspend fun onPostFling(
                consumed: Velocity,
                available: Velocity,
            ): Velocity {
                isDragging = false
                isTopReached = false
                // onPreFling already chose the anchor; settling again can reverse that animation.
                return Velocity.Zero
            }
        }
}

const val EXPANDED_ANCHOR = 2
const val COLLAPSED_ANCHOR = 1
const val DISMISSED_ANCHOR = 0

@Composable
fun rememberBottomSheetState(
    dismissedBound: Dp,
    expandedBound: Dp,
    collapsedBound: Dp = dismissedBound,
    initialAnchor: Int = DISMISSED_ANCHOR,
    isDismissible: Boolean = true,
): BottomSheetState {
    val density = LocalDensity.current
    val coroutineScope = rememberCoroutineScope()

    var previousAnchor by rememberSaveable { mutableIntStateOf(initialAnchor) }
    val animatable =
        remember(isDismissible) {
            val initialValue =
                when (previousAnchor) {
                    EXPANDED_ANCHOR -> expandedBound
                    COLLAPSED_ANCHOR -> collapsedBound
                    DISMISSED_ANCHOR -> dismissedBound
                    else -> error("Unknown BottomSheet anchor")
                }
            Animatable(initialValue, Dp.VectorConverter).apply {
                updateBounds((if (isDismissible) dismissedBound else collapsedBound).coerceAtMost(expandedBound), expandedBound)
            }
        }
    val currentDensity by rememberUpdatedState(density)
    val state =
        remember(coroutineScope, isDismissible) {
            BottomSheetState(
                draggableState =
                    DraggableState { delta ->
                        coroutineScope.launch {
                            animatable.snapTo(animatable.value - with(currentDensity) { delta.toDp() })
                        }
                    },
                onAnchorChanged = { previousAnchor = it },
                coroutineScope = coroutineScope,
                animatable = animatable,
                initialCollapsedBound = collapsedBound,
                initialAnchor = previousAnchor,
                density = { currentDensity },
                isDismissible = isDismissible,
            )
        }
    LaunchedEffect(state, dismissedBound, expandedBound, collapsedBound) {
        state.updateBounds(dismissedBound, expandedBound, collapsedBound, previousAnchor)
    }
    return state
}

// ---------------------------------------------------------------------------------------------
// Progressive back.
// ---------------------------------------------------------------------------------------------

private val SheetBackEasing = CubicBezierEasing(0.1f, 0.1f, 0f, 1f)

internal val LocalSheetBackProgress = staticCompositionLocalOf<androidx.compose.runtime.State<Float>?> { null }

/**
 * The system's back gesture, followed rather than waited on: the sheet scales towards its collapsed
 * card as far as the finger has travelled, and settles back the moment the gesture is abandoned.
 */
@Composable
internal fun rememberSheetBackProgress(
    enabled: Boolean,
    onBack: suspend () -> Unit,
): androidx.compose.runtime.State<Float> {
    val onComplete by rememberUpdatedState(onBack)
    val progress = remember { Animatable(0f) }
    var completing by remember { mutableStateOf(false) }
    val returnSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    PredictiveBackHandler(enabled = enabled) { events ->
        try {
            events.collect { event -> progress.snapTo(SheetBackEasing.transform(event.progress)) }
            completing = true
            try {
                onComplete()
            } finally {
                completing = false
            }
        } finally {
            if (!completing) {
                withContext(NonCancellable) { progress.animateTo(0f, returnSpec) }
            }
        }
    }
    return progress.asState()
}

internal fun GraphicsLayerScope.applySheetBackTransform(
    progress: Float,
    offset: Float,
) {
    if (size.width > 0f && size.height > 0f && offset.isFinite()) {
        scaleX = 1f - (48.dp.toPx() / size.width).coerceAtMost(1f) * progress
        scaleY = 1f - (24.dp.toPx() / size.height).coerceAtMost(1f) * progress
        transformOrigin = TransformOrigin(0.5f, 1f + offset / size.height)
    }
}
