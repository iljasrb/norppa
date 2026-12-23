package app.norppa.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.norppa.ui.theme.Dimens

/** Breathes, and is read out once as "Loading" instead of as a dozen empty boxes. */
@Composable
private fun Modifier.loading(): Modifier {
    val alpha = rememberInfiniteTransition(label = "Loading").animateFloat(
        initialValue = 1f,
        targetValue = 0.4f,
        animationSpec = infiniteRepeatable(tween(800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "Loading",
    )
    return graphicsLayer { this.alpha = alpha.value }
        .clearAndSetSemantics { contentDescription = "Loading" }
}

@Composable
private fun Bone(modifier: Modifier, radius: Dp = 6.dp) {
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(radius)))
}

/** The outline of a list of tracks, row for row where the tracks will be. */
/** [modifier] takes the item's own motion, so that the outline fades while the real rows come in. */
@Composable
fun TrackListSkeleton(modifier: Modifier = Modifier, rows: Int = 8, round: Boolean = false) {
    Column(modifier.loading()) {
        repeat(rows) { index ->
            Row(
                Modifier.fillMaxWidth().height(Dimens.listRowHeight).padding(horizontal = Dimens.screenPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Bone(Modifier.size(Dimens.thumbnail), if (round) 24.dp else Dimens.thumbnailRadius)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Uneven on purpose: real titles are.
                    Bone(Modifier.fillMaxWidth(if (index % 3 == 0) 0.8f else 0.6f).height(14.dp))
                    Bone(Modifier.fillMaxWidth(0.35f).height(10.dp))
                }
            }
        }
    }
}

/** The outline of Home: the recent tracks as tiles, then shelves of covers. */
@Composable
fun ShelvesSkeleton(modifier: Modifier = Modifier, shelves: Int = 2) {
    Column(modifier.loading().clipToBounds(), verticalArrangement = Arrangement.spacedBy(Dimens.shelfGap)) {
        Column(
            Modifier.padding(horizontal = Dimens.screenPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Bone(Modifier.padding(bottom = 6.dp).width(140.dp).height(18.dp))
            repeat(3) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(2) { Bone(Modifier.weight(1f).height(Dimens.homeTile), 16.dp) }
                }
            }
        }
        repeat(shelves) {
            Column(Modifier.padding(start = Dimens.screenPadding)) {
                Bone(Modifier.width(140.dp).height(18.dp))
                Row(
                    Modifier.padding(top = 14.dp).wrapContentWidth(Alignment.Start, unbounded = true),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    repeat(3) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Bone(Modifier.size(Dimens.shelfArtwork), Dimens.shelfCorner)
                            Bone(Modifier.width(120.dp).height(12.dp))
                            Bone(Modifier.width(72.dp).height(10.dp))
                        }
                    }
                }
            }
        }
    }
}
