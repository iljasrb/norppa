package app.norppa.ui.screens

import app.norppa.data.at
import app.norppa.data.repo.at
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxDefaults
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.norppa.data.model.Track
import app.norppa.ui.components.Haptic
import app.norppa.ui.components.SectionHeader
import app.norppa.ui.components.TrackRow
import app.norppa.ui.components.fadedEdges
import app.norppa.ui.components.rememberHaptics
import app.norppa.ui.components.trackCountLabel
import app.norppa.ui.theme.Dimens
import app.norppa.ui.theme.Motion
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

@Composable
internal fun QueuePane(
    queue: List<Track>,
    playing: Int,
    isPlaying: Boolean,
    listState: LazyListState,
    autoDj: Boolean,
    onAutoDj: (Boolean) -> Unit,
    onPlayAt: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onRemove: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val firstUpcoming = playing + 1
    val current = queue.getOrNull(playing)
    // The list also holds the two headers, so a list index is a queue index only after this many items.
    val headers = if (current != null) 2 else 1

    // Occurrences include the playback history so duplicate tracks keep their keys as the queue advances.
    val rowKeys = remember(queue) {
        val occurrences = mutableMapOf<Long, Int>()
        queue.map { track ->
            val occurrence = occurrences.getOrDefault(track.id, 0)
            occurrences[track.id] = occurrence + 1
            "${track.id}:$occurrence"
        }
    }

    // The gesture, the scroll at the edges of the list and the way the passed rows move aside all come
    // from the reorder library: a list of rows that rearrange themselves under a finger is a solved
    // problem, and doing it by hand is what produced a list that jumped around.
    val haptics = rememberHaptics()
    val reorder = rememberReorderableLazyListState(listState) { from, to ->
        val moving = from.index - headers
        val target = to.index - headers
        // A drag can reach the headers; the queue starts after them and nothing above the next track can
        // be displaced, so those are not moves.
        if (moving >= 0 && target >= 0) {
            haptics(Haptic.STEP)
            onMove(firstUpcoming + moving, firstUpcoming + target)
        }
    }

    val topFade by animateFloatAsState(if (listState.canScrollBackward) 0.06f else 0f, Motion.effects(), label = "Queue top edge")
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize().fadedEdges(top = topFade, bottom = 0.06f),
        contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp),
    ) {
        if (current != null) {
            item(key = "queue-current") {
                // No card under the current track: the row carries the same built-in screen padding
                // as the up-next rows below, and reserves the same handle room on the right, so the
                // two lists read as one column with even margins.
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionHeader("Now playing", Modifier.weight(1f))
                        FilterChip(
                            selected = autoDj,
                            onClick = {
                                haptics(if (autoDj) Haptic.OFF else Haptic.ON)
                                onAutoDj(!autoDj)
                            },
                            label = { Text("Auto DJ") },
                            leadingIcon = { Icon(Icons.Filled.GraphicEq, null, Modifier.size(18.dp)) },
                            modifier = Modifier.padding(end = Dimens.screenPadding),
                        )
                    }
                    AnimatedContent(
                        targetState = current,
                        contentKey = { Triple(it.id, it.title, it.artist) },
                        transitionSpec = { Motion.words() },
                        label = "Current queue track",
                    ) { shown ->
                        TrackRow(
                            track = shown,
                            isCurrent = true,
                            isPlaying = isPlaying && shown.id == current.id,
                            onClick = { if (shown.id == current.id) onPlayAt(playing) },
                            trailing = { Spacer(Modifier.width(HandleRoom)) },
                        )
                    }
                }
            }
        }
        item(key = "queue-header") {
            val upcoming = (queue.size - firstUpcoming).coerceAtLeast(0)
            AnimatedContent(
                targetState = upcoming,
                transitionSpec = { Motion.words() },
                label = "Upcoming track count",
            ) { count ->
                SectionHeader("Up next", subtitle = if (count > 0) trackCountLabel(count) else "No upcoming tracks")
            }
        }
        itemsIndexed(
            items = queue.drop(firstUpcoming),
            key = { offset, _ -> rowKeys[firstUpcoming + offset] },
        ) { offset, track ->
            val position = firstUpcoming + offset
            ReorderableItem(
                reorder,
                key = rowKeys[position],
                animateItemModifier = Modifier.animateItem(
                    fadeInSpec = Motion.effects(),
                    placementSpec = Motion.spatial(),
                    fadeOutSpec = Motion.fastEffects(),
                ),
            ) { isDragging ->
                QueueRow(
                    track = track,
                    dragged = isDragging,
                    onClick = { onPlayAt(position) },
                    onRemove = { onRemove(position) },
                    // The handle sits beside the row rather than inside it, so a press on it is a press
                    // on the handle and never on the row, whose own long press opens its menu.
                    handle = {
                        ReorderHandle(Modifier.draggableHandle(
                            interactionSource = remember { MutableInteractionSource() },
                            onDragStarted = { haptics(Haptic.LIFT) },
                            onDragStopped = { haptics(Haptic.DROP) },
                        ))
                    },
                )
            }
        }
    }
}

/**
 * One row of "Up next".
 *
 * The reorder state moves the row up and down; here it only looks picked up while it is in the air.
 * Sideways it is swiped out of the queue, either way.
 */
@Composable
private fun QueueRow(
    track: Track,
    dragged: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    handle: @Composable () -> Unit,
) {
    val lift = animateFloatAsState(if (dragged) 1.03f else 1f, Motion.fastSpatial(), label = "Queue row lift")
    val background by animateColorAsState(
        if (dragged) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent,
        Motion.fastEffects(),
        label = "Queue row background",
    )
    Box(
        Modifier
            .graphicsLayer {
                scaleX = lift.value
                scaleY = lift.value
            }
            .background(background, RoundedCornerShape(14.dp))
            .zIndex(if (dragged) 1f else 0f),
    ) {
        // Remembered, not saved: a row that is put back must not come back already swiped away.
        val threshold = SwipeToDismissBoxDefaults.positionalThreshold
        val swipe = remember { SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled, threshold) }
        val haptics = rememberHaptics()
        LaunchedEffect(swipe.targetValue) {
            if (swipe.targetValue != SwipeToDismissBoxValue.Settled) {
                haptics(Haptic.ARMED)
            }
        }
        SwipeToDismissBox(
            state = swipe,
            onDismiss = {
                haptics(Haptic.REMOVED)
                onRemove()
            },
            backgroundContent = {
                if (swipe.dismissDirection != SwipeToDismissBoxValue.Settled) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.errorContainer)
                            .padding(horizontal = 24.dp),
                        contentAlignment = if (swipe.dismissDirection == SwipeToDismissBoxValue.StartToEnd) {
                            Alignment.CenterStart
                        } else {
                            Alignment.CenterEnd
                        },
                    ) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            },
        ) {
            val moving = swipe.dismissDirection != SwipeToDismissBoxValue.Settled
            Box(Modifier.background(if (moving) MaterialTheme.colorScheme.surfaceContainer else Color.Transparent)) {
                TrackRow(
                    track = track,
                    modifier = Modifier.semantics {
                        customActions = listOf(
                            CustomAccessibilityAction("Remove from queue") {
                                onRemove()
                                true
                            },
                        )
                    },
                    onClick = onClick,
                    trailing = { Spacer(Modifier.width(HandleRoom)) },
                )
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = Dimens.screenPadding - HandleInset),
                ) { handle() }
            }
        }
    }
}

/** The room a queue row leaves for its handle, and how far the handle hangs past the row's padding. */
private val HandleRoom = 40.dp

private val HandleInset = 4.dp
private val HandleSize = 48.dp

/** The grab handle: the reorder modifier on it is what moves the row, and it says so to a screen reader. */
@Composable
internal fun ReorderHandle(modifier: Modifier) {
    Box(
        modifier
            .size(HandleSize)
            .semantics { contentDescription = "Reorder track" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Filled.DragHandle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
