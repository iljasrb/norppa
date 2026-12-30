package app.norppa.ui.screens

import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import app.norppa.data.at
import app.norppa.data.repo.at
import app.norppa.ui.components.risesWithSheet
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonColors
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.norppa.ui.components.Haptic
import app.norppa.ui.components.collectIsHeldAsState
import app.norppa.ui.components.pressScale
import app.norppa.ui.components.rememberHaptics
import app.norppa.ui.theme.Motion
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import kotlin.math.roundToInt

// ---------------------------------------------------------------------------------------------
// The fixed rows
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SeekBlock(
    fraction: () -> Float,
    positionLabel: String,
    durationLabel: String,
    enabled: Boolean,
    playing: Boolean,
    /** Where chapters start, as shares of the track. */
    marks: List<Float>,
    /** The one playing. */
    chapter: String?,
    onChapters: () -> Unit,
    onValueChange: (Float) -> Unit,
    onValueChangeCancelled: () -> Unit,
    onValueChangeFinished: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val cancelSeek by rememberUpdatedState(onValueChangeCancelled)
    var seeking by remember { mutableStateOf(false) }
    LaunchedEffect(interaction) {
        interaction.interactions.collect { event ->
            if (event is DragInteraction.Cancel) {
                seeking = false
                cancelSeek()
            }
        }
    }
    // The seek bar spans the full width, so its ends sit inside the system's edge-swipe (back) zone:
    // without this, starting a drag near either edge runs the predictive-back animation and pulls the
    // panel down instead of scrubbing.
    Column(
        Modifier
            .risesWithSheet(42.dp)
            .padding(horizontal = PlayerMargin)
            .systemGestureExclusion(),
    ) {
        val haptics = rememberHaptics()
        // The value belongs to the player; the slider only reports where the finger wants it.
        var lastDrag by remember { mutableStateOf(0f) }
        val slider = remember { SliderState() }
        var width by remember { mutableStateOf(0) }
        // Animate the slider directly, without rebuilding labels every frame.
        val currentFraction by rememberUpdatedState(fraction)
        LaunchedEffect(slider) {
            androidx.compose.runtime.snapshotFlow { currentFraction() }.collect { slider.value = it }
        }
        Slider(
            state = slider,
            enabled = enabled,
            interactionSource = interaction,
            onValueChange = { value ->
                if (!seeking) {
                    seeking = true
                    haptics(Haptic.LIFT)
                } else if (marks.any { (lastDrag < it) != (value < it) }) {
                    haptics(Haptic.STEP)
                }
                lastDrag = value
                onValueChange(value)
            },
            onValueChangeFinished = {
                seeking = false
                haptics(Haptic.PRESS)
                onValueChangeFinished()
            },
            thumb = {
                Box {
                    SeekTime(positionLabel, seeking, { slider.value }, { width })
                    SliderDefaults.Thumb(interaction, enabled = enabled, thumbSize = DpSize(4.dp, 32.dp))
                }
            },
            track = {
                // The played part waves while it plays and lies flat when it does not. It ends half a
                // gap short of the value, which leaves the thumb in the middle of the gap.
                BoxWithConstraints(Modifier.onSizeChanged { width = it.width }) {
                    val halfGap = SeekGap / 2 / maxWidth
                    LinearWavyProgressIndicator(
                        progress = { (slider.value - halfGap).coerceAtLeast(0f) },
                        modifier = Modifier.fillMaxWidth().then(if (marks.isEmpty()) Modifier else Modifier.cutAt(marks)),
                        color = animateColorAsState(MaterialTheme.colorScheme.primary, Motion.slowEffects()).value,
                        trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.24f),
                        gapSize = SeekGap,
                        amplitude = { if (playing && !seeking) 1f else 0f },
                    )
                }
            },
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                positionLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = if (chapter == null) Modifier.weight(1f) else Modifier,
            )
            if (chapter != null) ChapterLabel(chapter, onChapters, Modifier.weight(1f))
            Text(
                durationLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = if (chapter == null) Modifier.weight(1f) else Modifier,
            )
        }
    }
}

/** The time under the finger, above the thumb and inside the ends of the bar. Takes no room of its own. */
@Composable
private fun SeekTime(label: String, shown: Boolean, fraction: () -> Float, width: () -> Int) {
    val visible by animateFloatAsState(if (shown) 1f else 0f, Motion.fastEffects(), label = "Seek time")
    if (visible == 0f) return
    Surface(
        Modifier
            .layout { measurable, _ ->
                val bubble = measurable.measure(Constraints())
                val at = fraction().let { if (layoutDirection == LayoutDirection.Ltr) it else 1 - it } * width()
                val left = (at - bubble.width / 2f).coerceIn(0f, (width() - bubble.width).coerceAtLeast(0).toFloat())
                layout(0, 0) { bubble.place((left - at).roundToInt(), -bubble.height - 6.dp.roundToPx()) }
            }
            .graphicsLayer { alpha = visible }
            .clearAndSetSemantics {},
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
    ) {
        Text(label, Modifier.padding(horizontal = 14.dp, vertical = 6.dp), style = MaterialTheme.typography.titleLarge, maxLines = 1)
    }
}

/** Cuts a narrow gap out of the seek bar wherever a chapter starts. */
private fun Modifier.cutAt(marks: List<Float>): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val gap = 3.dp.toPx()
        marks.forEach { at ->
            val x = if (layoutDirection == LayoutDirection.Ltr) at * size.width else (1 - at) * size.width
            drawRect(Color.Black, Offset(x - gap / 2, 0f), Size(gap, size.height), blendMode = BlendMode.Clear)
        }
    }

/** Behind what lies on the cover itself, which can be as dark as the glyphs or as light. */
private val OverCover: Color
    @Composable get() = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)

/** For what is not selected: see-through, so it lifts off the backdrop whatever colour that is. */
internal val QuietContainer: Color
    @Composable get() = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)

private val PaneColors: ToggleButtonColors
    @Composable get() = ToggleButtonDefaults.colors(
        containerColor = OverCover,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        checkedContainerColor = animateColorAsState(MaterialTheme.colorScheme.primary, Motion.slowEffects()).value,
        checkedContentColor = animateColorAsState(MaterialTheme.colorScheme.onPrimary, Motion.slowEffects()).value,
    )

// ---------------------------------------------------------------------------------------------
// Top bar
// ---------------------------------------------------------------------------------------------

/** Close on one side, casting on the other, and between them the switch between the panes. */
@Composable
internal fun PlayerTopBar(
    panes: List<PlayerPane>,
    pane: PlayerPane,
    onPane: (PlayerPane) -> Unit,
    onClose: () -> Unit,
    castEnabled: Boolean,
    castConnected: Boolean,
    onCastClick: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = PlayerMargin, vertical = 4.dp)
            .height(56.dp),
    ) {
        SoftCircle(
            onClick = onClose,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .size(48.dp),
        ) {
            Icon(
                Icons.Filled.KeyboardArrowDown,
                contentDescription = "Close player",
                modifier = Modifier.size(26.dp),
            )
        }
        PaneSegments(
            panes = panes,
            pane = pane,
            onSelect = onPane,
            modifier = Modifier.align(Alignment.Center),
        )
        if (castEnabled) {
            SoftCircle(
                onClick = onCastClick,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(48.dp),
            ) {
                Icon(
                    if (castConnected) Icons.Filled.CastConnected else Icons.Filled.Cast,
                    contentDescription = if (castConnected) "Cast connected" else "Cast to a device",
                    modifier = Modifier.size(24.dp),
                    tint = if (castConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SoftCircle(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val haptics = rememberHaptics()
    FilledTonalIconButton(
        onClick = {
            haptics(Haptic.PRESS)
            onClick()
        },
        shapes = IconButtonDefaults.shapes(),
        modifier = modifier,
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = OverCover,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        content = content,
    )
}

/** The panes as a joined row. With more than two of them only the open one has room for its name. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PaneSegments(
    panes: List<PlayerPane>,
    pane: PlayerPane,
    onSelect: (PlayerPane) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier.height(48.dp), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        panes.forEachIndexed { index, each ->
            val interaction = remember { MutableInteractionSource() }
            val selected = each == pane
            ToggleButton(
                checked = selected,
                onCheckedChange = { if (!selected) onSelect(each) },
                modifier = Modifier.height(48.dp).semantics { contentDescription = each.label },
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    panes.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                colors = PaneColors,
                interactionSource = interaction,
            ) {
                PaneIcon(each.icon, selected, Modifier.pressScale(interaction))
                AnimatedVisibility(
                    visible = selected || panes.size <= 2,
                    enter = fadeIn(Motion.effects()) + expandHorizontally(Motion.spatial()),
                    exit = fadeOut(Motion.fastEffects()) + shrinkHorizontally(Motion.spatial()),
                ) {
                    Text(
                        each.label,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(start = 8.dp).pressScale(interaction).clearAndSetSemantics {},
                    )
                }
            }
        }
    }
}

@Composable
private fun PaneIcon(icon: ImageVector, selected: Boolean, modifier: Modifier) {
    val scale = animateFloatAsState(
        if (selected) 1.12f else 0.94f,
        animationSpec = Motion.fastSpatial(),
        label = "Active pane icon",
    )
    Icon(
        icon,
        contentDescription = null,
        modifier = modifier.size(ButtonDefaults.IconSize).graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
        },
    )
}

private val TransportHeight = 68.dp
private val TransportGap = 10.dp
private enum class TransportButton { PREVIOUS, PLAY_PAUSE, LIKE, NEXT }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TransportGroup(
    playWhenReady: Boolean,
    buffering: Boolean,
    liked: Boolean,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onLike: () -> Unit,
    onNext: () -> Unit,
    /** Guests get no like to tap: the write needs an account, so the button is not drawn. */
    showLike: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val previous = remember { MutableInteractionSource() }
    val play = remember { MutableInteractionSource() }
    val like = remember { MutableInteractionSource() }
    val next = remember { MutableInteractionSource() }
    val previousHeld by previous.collectIsHeldAsState()
    val playHeld by play.collectIsHeldAsState()
    val likeHeld by like.collectIsHeldAsState()
    val nextHeld by next.collectIsHeldAsState()
    val haptics = rememberHaptics()
    val activeButton = when {
        previousHeld -> TransportButton.PREVIOUS
        playHeld -> TransportButton.PLAY_PAUSE
        likeHeld -> TransportButton.LIKE
        nextHeld -> TransportButton.NEXT
        else -> null
    }

    val previousWeight = animateFloatAsState(
        when (activeButton) {
            TransportButton.PREVIOUS -> 0.9f
            TransportButton.PLAY_PAUSE -> 0.4f
            TransportButton.NEXT -> 0.5f
            TransportButton.LIKE, null -> 0.6f
        },
        animationSpec = Motion.fastSpatial(),
        label = "Previous width",
    )
    val playWeight = animateFloatAsState(
        when (activeButton) {
            TransportButton.PLAY_PAUSE -> 2.2f
            TransportButton.PREVIOUS, TransportButton.NEXT -> 1.3f
            TransportButton.LIKE -> 1.65f
            null -> 1.9f
        },
        animationSpec = Motion.fastSpatial(),
        label = "Play width",
    )
    val nextWeight = animateFloatAsState(
        when (activeButton) {
            TransportButton.NEXT -> 0.9f
            TransportButton.PLAY_PAUSE -> 0.4f
            TransportButton.PREVIOUS -> 0.5f
            TransportButton.LIKE, null -> 0.6f
        },
        animationSpec = Motion.fastSpatial(),
        label = "Next width",
    )
    val likeWidth = animateDpAsState(
        if (activeButton == TransportButton.LIKE) 72.dp else 60.dp,
        animationSpec = Motion.fastSpatial(),
        label = "Like width",
    )
    val centerCorner by animateDpAsState(
        when {
            activeButton == TransportButton.PLAY_PAUSE -> 5.dp
            playWhenReady -> 9.dp
            else -> 14.dp
        },
        animationSpec = Motion.fastSpatial(),
        label = "Play corner",
    )
    val playLabel = if (playWhenReady) "Pause" else "Play"

    BoxWithConstraints(modifier.height(TransportHeight)) {
        val showLabel = maxWidth >= 296.dp && LocalDensity.current.fontScale <= 1.3f
        Layout(
            modifier = Modifier.fillMaxSize(),
            content = {
                FilledTonalIconButton(
                    onClick = {
                        haptics(Haptic.PREVIOUS)
                        onPrevious()
                    },
                    interactionSource = previous,
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(
                        topStart = 28.dp, bottomStart = 28.dp, topEnd = 8.dp, bottomEnd = 8.dp,
                    ),
                ) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous", modifier = Modifier.size(28.dp))
                }
                Button(
                    onClick = {
                        haptics(if (playWhenReady) Haptic.PAUSE else Haptic.PLAY)
                        onToggle()
                    },
                    interactionSource = play,
                    modifier = Modifier.fillMaxSize().semantics { contentDescription = playLabel },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = animateColorAsState(MaterialTheme.colorScheme.primary, Motion.slowEffects()).value,
                        contentColor = animateColorAsState(MaterialTheme.colorScheme.onPrimary, Motion.slowEffects()).value,
                    ),
                    shape = RoundedCornerShape(centerCorner),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                ) {
                    AnimatedContent(
                        targetState = playWhenReady.takeUnless { buffering },
                        modifier = Modifier.size(28.dp),
                        contentAlignment = Alignment.Center,
                        transitionSpec = { Motion.glyph() },
                        label = "Playback icon",
                    ) { playing ->
                        if (playing == null) {
                            LoadingIndicator(
                                Modifier.size(28.dp).semantics { contentDescription = "Buffering" },
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            Icon(
                                if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    }
                    if (showLabel) {
                        Spacer(Modifier.width(6.dp))
                        AnimatedContent(
                            targetState = playLabel,
                            modifier = Modifier.clearAndSetSemantics {},
                            transitionSpec = { Motion.words() },
                            label = "Playback label",
                        ) { label ->
                            Text(
                                label,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (showLike) {
                    LikeButton(
                        liked = liked,
                        onToggle = {
                            haptics(if (liked) Haptic.UNLIKE else Haptic.LIKE)
                            onLike()
                        },
                        interaction = like,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                FilledTonalIconButton(
                    onClick = {
                        haptics(Haptic.NEXT)
                        onNext()
                    },
                    interactionSource = next,
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(
                        topStart = 8.dp, bottomStart = 8.dp, topEnd = 28.dp, bottomEnd = 28.dp,
                    ),
                ) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "Next", modifier = Modifier.size(28.dp))
                }
            },
        ) { buttons, constraints ->
            val gap = minOf(TransportGap.roundToPx(), constraints.maxWidth / 3)
            // Three buttons for a guest, four with the like; the widths follow the count so the
            // play button absorbs the heart's space instead of leaving a hole.
            val slots = if (showLike) 4 else 3
            val available = constraints.maxWidth - (slots - 1) * gap
            val minimum = minOf(48.dp.roundToPx(), available / slots)
            val heartWidth = if (showLike) {
                likeWidth.value.roundToPx().coerceIn(minimum, available - minimum * 3)
            } else {
                0
            }
            val playbackSpace = available - heartWidth
            val totalWeight = previousWeight.value + playWeight.value + nextWeight.value
            val previousWidth = (playbackSpace * previousWeight.value / totalWeight).roundToInt()
                .coerceIn(minimum, playbackSpace - minimum * 2)
            val nextWidth = (playbackSpace * nextWeight.value / totalWeight).roundToInt()
                .coerceIn(minimum, playbackSpace - previousWidth - minimum)
            val widths = if (showLike) {
                listOf(previousWidth, playbackSpace - previousWidth - nextWidth, heartWidth, nextWidth)
            } else {
                listOf(previousWidth, playbackSpace - previousWidth - nextWidth, nextWidth)
            }
            val measured = buttons.mapIndexed { index, button ->
                button.measure(Constraints.fixed(widths[index], constraints.maxHeight))
            }
            layout(constraints.maxWidth, constraints.maxHeight) {
                var x = 0
                measured.forEach { button ->
                    button.placeRelative(x, 0)
                    x += button.width + gap
                }
            }
        }
    }
}

@Composable
private fun LikeButton(
    liked: Boolean,
    onToggle: () -> Unit,
    interaction: MutableInteractionSource,
    modifier: Modifier = Modifier,
) {
    val container by animateColorAsState(
        targetValue = if (liked) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            QuietContainer
        },
        animationSpec = Motion.fastEffects(),
        label = "likeContainer",
    )
    val tint by animateColorAsState(
        targetValue = if (liked) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = Motion.fastEffects(),
        label = "likeTint",
    )
    Surface(
        checked = liked,
        onCheckedChange = { onToggle() },
        interactionSource = interaction,
        modifier = modifier.semantics { contentDescription = if (liked) "Unlike" else "Like" },
        shape = RoundedCornerShape(14.dp),
        color = container,
        contentColor = tint,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            AnimatedContent(
                targetState = liked,
                modifier = Modifier.size(30.dp).pressScale(interaction, pressed = 0.85f),
                transitionSpec = { Motion.glyph() },
                label = "Like icon",
            ) { selected ->
                Icon(
                    if (selected) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    contentDescription = null,
                    modifier = Modifier.size(30.dp),
                )
            }
        }
    }
}
