package app.norppa.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.norppa.ui.theme.Dimens
import app.norppa.ui.theme.Motion

/** The window is wider than it is tall: things go side by side that otherwise stand on each other. */
@Composable
fun isWide(): Boolean = LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }

private val BarCover = 40.dp
private val BarCoverLeft = 52.dp

/** How far the head of a page has shrunk into its bar, from 0 to 1. The list's first item is the head. */
@Stable
class HeadState(private val list: LazyListState, private val coverPx: Float) {
    internal val scrolled: Float
        get() = if (list.firstVisibleItemIndex > 0) Float.MAX_VALUE else list.firstVisibleItemScrollOffset.toFloat()

    val share: Float get() = (scrolled / coverPx).coerceIn(0f, 1f)

    /** The words of the head have gone under the bar as well. */
    val collapsed by derivedStateOf { scrolled > coverPx * 1.25f }
    val atTop by derivedStateOf { scrolled == 0f }
}

@Composable
fun rememberHeadState(list: LazyListState, cover: Dp): HeadState {
    val density = LocalDensity.current
    return remember(list, cover, density) { HeadState(list, with(density) { cover.toPx() }) }
}

/**
 * The bar of a page and the page's cover, over the list. The cover starts at the top of the page, in
 * the room the list leaves for it, and shrinks into the bar as the list goes up; the title and the
 * play button join it there. [actions] are what the page offers besides.
 */
@Composable
fun CollapsingHead(
    state: HeadState,
    /** The page, for the cover to fly to; see [coverOf]. */
    page: String,
    cover: String?,
    title: String,
    size: Dp,
    corner: Dp,
    icon: ImageVector,
    onBack: () -> Unit,
    /** Null while there is nothing to play. */
    onPlay: (() -> Unit)?,
    pinnedActions: @Composable RowScope.() -> Unit = {},
    actions: @Composable RowScope.() -> Unit,
) {
    val haptics = rememberHaptics()
    val ground = MaterialTheme.colorScheme.background
    val origin = LocalCoverOrigins.current.of(page)
    var width by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val wide = isWide()
    val named = animateFloatAsState(if (state.collapsed) 1f else 0f, Motion.effects(), label = "Bar title")
    Box(Modifier.fillMaxSize().onSizeChanged { width = it.width }) {
        // Solid only once something passes under it.
        Box(
            Modifier
                .fillMaxWidth()
                .graphicsLayer { alpha = ((state.share - 0.7f) / 0.3f).coerceIn(0f, 1f) }
                .background(ground)
                .statusBarsPadding()
                .height(Dimens.headerHeight),
        )
        Box(Modifier.fillMaxWidth().statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().height(Dimens.headerHeight).padding(horizontal = IconEdge),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Spacer(Modifier.width(BarCover + 16.dp))
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).graphicsLayer { alpha = named.value }.clearAndSetSemantics {},
                )
                pinnedActions()
                // Share the trailing slot. An exiting Play button must never be measured
                // alongside the returning actions, which would push it towards the title.
                if (state.collapsed) {
                    if (onPlay != null) {
                        FilledIconButton(
                            onClick = {
                                haptics(Haptic.PLAY)
                                onPlay()
                            },
                            modifier = Modifier.graphicsLayer { alpha = named.value },
                        ) { Icon(Icons.Filled.PlayArrow, contentDescription = "Play") }
                    }
                } else {
                    actions()
                }
            }
            val left = if (wide) Dimens.screenPadding else with(density) { width.toDp() - size } / 2
            if (width > 0) {
                Box(
                    Modifier
                        .offset(left, Dimens.headerHeight)
                        .size(size)
                        .graphicsLayer {
                            val share = state.share
                            val scale = lerp(1f, BarCover.toPx() / this.size.width, share)
                            transformOrigin = TransformOrigin(0f, 0f)
                            scaleX = scale
                            scaleY = scale
                            translationX = lerp(0f, BarCoverLeft.toPx() - left.toPx(), share)
                            translationY = lerp(0f, (Dimens.headerHeight - BarCover).toPx() / 2 - Dimens.headerHeight.toPx(), share)
                        },
                ) {
                    Artwork(
                        cover ?: origin?.url,
                        size,
                        Modifier.coverOf(page, corner, enabled = state.atTop),
                        radius = corner,
                        icon = icon,
                        // What was tapped is in memory already and stands in until the large one is here.
                        small = origin?.let { it.url to it.size },
                    )
                }
            }
        }
    }
}
