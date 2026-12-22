package app.norppa.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.norppa.data.model.Track
import app.norppa.ui.theme.Motion

private val HeroHeight = 420.dp

/**
 * The page's cover, blurred, behind the top of the page and under the status bar. It goes up with the
 * first item of [list], which has to be the whole head of the page.
 */
@Composable
fun HeroBackdrop(url: String?, list: LazyListState) {
    // A page may be told to fill the screen, and hands that on to what is in it; the box takes it.
    Box(Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = rememberBlurredCover(url),
            modifier = Modifier
                .fillMaxWidth()
                .height(HeroHeight)
                .graphicsLayer {
                    val gone = list.firstVisibleItemIndex > 0
                    val scrolled = if (gone) size.height else list.firstVisibleItemScrollOffset.toFloat()
                    translationY = -scrolled
                    alpha = (1f - scrolled / size.height).coerceIn(0f, 1f) * 0.6f
                }
                .fadedEdges(bottom = 0.85f),
            transitionSpec = { Motion.fade() },
            label = "Hero backdrop",
        ) { image ->
            if (image != null) {
                Image(
                    image,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    colorFilter = Vivid,
                    // Scaled up, the picture bleeds a pixel over its edge, where the fade no longer reaches.
                    modifier = Modifier.fillMaxSize().padding(bottom = 2.dp),
                )
            }
        }
    }
}

/** A tall button that shares its row with others. The [primary] one is what the page is for. */
@Composable
fun RowScope.WideButton(
    text: String,
    icon: ImageVector,
    primary: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
    haptic: Haptic = Haptic.PRESS,
) {
    val haptics = rememberHaptics()
    val colors = MaterialTheme.colorScheme
    Button(
        onClick = {
            haptics(haptic)
            onClick()
        },
        enabled = enabled,
        modifier = Modifier.weight(1f).height(52.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (primary) colors.primary else colors.primaryContainer,
            contentColor = if (primary) colors.onPrimary else colors.onPrimaryContainer,
        ),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Play and Shuffle, the same on every page that is a list of tracks. */
@Composable
fun PlayButtons(tracks: List<Track>, modifier: Modifier = Modifier, onPlay: (List<Track>) -> Unit) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WideButton(
            "Play",
            Icons.Filled.PlayArrow,
            primary = true,
            enabled = tracks.isNotEmpty(),
            haptic = Haptic.PLAY,
            onClick = { onPlay(tracks) },
        )
        WideButton(
            "Shuffle",
            Icons.Filled.Shuffle,
            primary = false,
            enabled = tracks.isNotEmpty(),
            haptic = Haptic.SHUFFLE,
            onClick = { onPlay(tracks.shuffled()) },
        )
    }
}
