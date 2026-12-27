package app.norppa.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.norppa.data.model.Track
import app.norppa.playback.PlaybackUiState
import app.norppa.ui.theme.Motion
import kotlin.math.abs
import kotlin.math.sign
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** How far across, as a share of the width, a slow drag has to go. */
private const val FAR = 0.3f

/** The track playing and the ones on either side of it, as far as the queue knows them. */
data class Neighbours(val previous: Track?, val current: Track, val next: Track?)

fun PlaybackUiState.neighbours(): Neighbours? {
    val playing = current ?: return null
    val wraps = repeatAll && queue.size > 1
    return Neighbours(
        previous = queue.getOrNull(index - 1) ?: queue.lastOrNull().takeIf { wraps },
        current = playing,
        next = queue.getOrNull(index + 1) ?: queue.firstOrNull().takeIf { wraps },
    )
}

/** Where a [TrackStrip] stands, for whatever moves along with it. */
class TrackStripState internal constructor() {
    internal val offset = Animatable(0f)
    internal var width by mutableIntStateOf(1)

    /** A swipe is on its way out and the player has not changed track yet. */
    internal var leaving by mutableStateOf(false)

    /**
     * Where the strip stands, in widths, from the frame the track changes until [offset] has caught
     * up. Without it the new track would show for one frame where the old one had got to.
     */
    internal var landing by mutableFloatStateOf(Float.NaN)

    internal val position: Float get() = if (landing.isNaN()) offset.value else landing * width

    /** Which way letting go now would change the track: 1 back, -1 forward, 0 not at all. */
    internal var aim by mutableIntStateOf(0)

    internal var origin by mutableStateOf<Long?>(null)

    /** Finish moving the already composed covers before playback publishes a new queue position. */
    internal suspend fun slide(before: Long, direction: Int, velocity: Float? = null, skip: () -> Unit) {
        if (leaving) return
        leaving = true
        origin = before
        aim = direction
        val target = direction * width.toFloat()
        if (velocity == null) {
            offset.animateTo(target, tween(220))
        } else {
            offset.animateTo(target, Motion.fastEffects(), velocity)
        }
        // Let Compose draw the last frame before committing the player change.
        androidx.compose.runtime.withFrameNanos { }
        if (!leaving || origin != before) return
        skip()
        // The new track clears leaving. If the stream fails to resolve, return to the old cover.
        val landed = withTimeoutOrNull(6_000) {
            snapshotFlow { leaving }.first { !it }
            true
        }
        if (landed == null) {
            if (origin == before) {
                leaving = false
                aim = 0
                offset.animateTo(0f, Motion.spatial())
            }
        }
    }

    /** The swipe belongs to the old queue position until the strip catches up. */
    fun facing(tracks: Neighbours): Track {
        if (origin != tracks.current.id) return tracks.current
        return when (aim) {
            1 -> tracks.previous
            -1 -> tracks.next
            else -> null
        } ?: tracks.current
    }
}

@Composable
fun rememberTrackStripState(): TrackStripState = remember { TrackStripState() }

/**
 * The tracks around the one playing, side by side, one of them in view. A swipe moves the strip with
 * the finger and on to the next track; a track changed any other way slides in the same way. The
 * neighbours are composed all along, which is what has their covers loaded before they are seen.
 */
@Composable
fun TrackStrip(
    tracks: Neighbours,
    canGoBack: () -> Boolean,
    canGoForward: () -> Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    state: TrackStripState = rememberTrackStripState(),
    content: @Composable (Track) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val now by rememberUpdatedState(tracks)
    val back by rememberUpdatedState(canGoBack)
    val forward by rememberUpdatedState(canGoForward)
    val previous by rememberUpdatedState(onPrevious)
    val next by rememberUpdatedState(onNext)

    // Decided while composing, so that the strip already stands right in the first frame drawn with
    // the new track in the middle.
    val last = remember { arrayOf(tracks) }
    val currentId = tracks.current.id
    remember(currentId) {
        val before = last[0]
        if (before.current.id != currentId) {
            val direction = when (before.current.id) {
                tracks.previous?.id -> 1f
                tracks.next?.id -> -1f
                else -> 0f
            }
            // The swipe has already brought a known neighbour to the middle.
            val arrived = state.leaving && state.facing(before).id == currentId
            state.landing = if (arrived) 0f else direction
            state.aim = 0
        }
    }
    last[0] = tracks
    LaunchedEffect(currentId) {
        if (state.landing.isNaN()) return@LaunchedEffect
        state.offset.snapTo(state.position)
        state.landing = Float.NaN
        state.leaving = false
        state.offset.animateTo(0f, Motion.spatial())
    }

    val drag = rememberDraggableState { delta ->
        val from = state.offset.value
        val allowed = if (from + delta > 0) back() else forward()
        val to = from + if (allowed) delta else delta * 0.25f
        val line = state.width * FAR
        // Felt on the way over the line, where letting go starts to change the track.
        if (allowed && abs(to) > line && abs(from) <= line) haptics(Haptic.ARMED)
        state.origin = now.current.id
        state.aim = if (allowed && abs(to) > line) sign(to).toInt() else 0
        scope.launch { state.offset.snapTo(to) }
    }

    fun settle(velocity: Float) = scope.launch {
        val offset = state.offset.value
        val direction = if (offset > 0) 1 else -1
        // A flick counts only in the direction the strip already moved.
        val flicked = velocity * direction > 900f && abs(offset) > state.width * 0.04f
        val allowed = if (direction > 0) back() else forward()
        if (!allowed || !(flicked || abs(offset) > state.width * FAR)) {
            state.aim = 0
            state.offset.animateTo(0f, Motion.spatial(), velocity)
            return@launch
        }
        haptics(if (direction > 0) Haptic.SWIPE_PREVIOUS else Haptic.SWIPE_NEXT)
        state.slide(now.current.id, direction, velocity) {
            if (direction > 0) previous() else next()
        }
    }

    Box(
        modifier
            .onSizeChanged { state.width = it.width.coerceAtLeast(1) }
            .draggable(
                state = drag,
                orientation = Orientation.Horizontal,
                enabled = !state.leaving,
                onDragStopped = { velocity -> settle(velocity) },
            ),
    ) {
        val seen = mutableSetOf<Long>()
        // The middle first, so that a queue with the same track twice in a row still gives it its key.
        listOf(0 to tracks.current, 1 to tracks.next, -1 to tracks.previous).forEach { (slot, track) ->
            if (track == null) return@forEach
            key(track.id, seen.add(track.id)) {
                val alpha = remember { Animatable(0f) }
                LaunchedEffect(Unit) { alpha.animateTo(1f, Motion.effects()) }
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            translationX = state.position + slot * state.width
                            this.alpha = alpha.value
                        }
                        .then(if (slot == 0) Modifier else Modifier.clearAndSetSemantics {}),
                ) { content(track) }
            }
        }
    }
}
