package app.norppa.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.playback.PlaybackConnection
import app.norppa.ui.components.Artwork
import app.norppa.ui.components.Haptic
import app.norppa.ui.components.TrackStrip
import app.norppa.ui.components.collectIsHeldAsState
import app.norppa.ui.components.neighbours
import app.norppa.ui.components.rememberHaptics
import app.norppa.ui.theme.Dimens
import app.norppa.ui.theme.Motion

/**
 * The bar as it looks on its own: cover, words, play and next. The card
 * it sits in is provided by the sheet — the same card that becomes the player.
 */
@Composable
internal fun NowPlayingBarContent(
    playback: PlaybackConnection,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    canGoForward: () -> Boolean,
    canGoBack: () -> Boolean,
) {
    val state by playback.state.collectAsStateWithLifecycle()
    val tracks = state.neighbours() ?: return
    val fraction = if (state.durationMs > 0) {
        (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }
    // The player reports its position twice a second; the fill is animated across one tick so the
    // bar creeps instead of stepping. Nothing animates on its own — no loop, no idle work.
    val played by animateFloatAsState(
        targetValue = fraction,
        animationSpec = tween(durationMillis = 520, easing = LinearEasing),
        label = "nowPlayingPlayed",
    )

    // The card itself is the progress bar: it fills up from the left behind everything on it.
    val fill = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
    Box(
        Modifier
            .fillMaxSize()
            .drawBehind { drawRect(fill, size = Size(size.width * played, size.height)) }
            .semantics {
                if (state.durationMs > 0) progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
            },
    ) {
        Row(
            Modifier
                .fillMaxSize()
                .padding(start = 14.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Clipped here, so a cover on its way out does not pass under the buttons.
            Box(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
                TrackStrip(
                    tracks = tracks,
                    canGoBack = canGoBack,
                    canGoForward = canGoForward,
                    onPrevious = onPrevious,
                    onNext = onNext,
                    modifier = Modifier.fillMaxSize(),
                ) { shown ->
                    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                        Artwork(shown.artwork_url, Dimens.nowPlayingCover, radius = Dimens.nowPlayingCoverCorner)
                        Column(Modifier.padding(start = 10.dp)) {
                            Text(
                                shown.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                shown.artist,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            NowPlayingControls(
                playWhenReady = state.playWhenReady,
                buffering = state.buffering || state.preparing,
                onToggle = onToggle,
                onNext = onNext,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NowPlayingControls(
    playWhenReady: Boolean,
    buffering: Boolean,
    onToggle: () -> Unit,
    onNext: () -> Unit,
) {
    val play = remember { MutableInteractionSource() }
    val next = remember { MutableInteractionSource() }
    val playHeld by play.collectIsHeldAsState()
    val nextHeld by next.collectIsHeldAsState()
    val minWidth = Dimens.nowPlayingButton
    val maxWidth = minWidth + 16.dp
    val playWidth = animateDpAsState(
        targetValue = when {
            playHeld -> maxWidth
            nextHeld -> minWidth
            else -> minWidth + 8.dp
        },
        animationSpec = Motion.fastSpatial(),
        label = "Mini-player control width",
    )

    val haptics = rememberHaptics()
    val playLabel = if (playWhenReady) "Pause" else "Play"
    val loading = buffering && playWhenReady
    val playSize = playWidth.value.coerceIn(minWidth, maxWidth)
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(
            onClick = {
                haptics(if (playWhenReady) Haptic.PAUSE else Haptic.PLAY)
                onToggle()
            },
            interactionSource = play,
            modifier = Modifier.size(playSize, minWidth).semantics {
                contentDescription = playLabel
                if (loading) stateDescription = "Buffering"
            },
            shape = RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp, topEnd = 8.dp, bottomEnd = 8.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                AnimatedContent(
                    targetState = playWhenReady.takeUnless { loading },
                    modifier = Modifier.clearAndSetSemantics {},
                    contentAlignment = Alignment.Center,
                    transitionSpec = { Motion.glyph() },
                    label = "Mini-player playback icon",
                ) { playing ->
                    if (playing == null) {
                        LoadingIndicator(Modifier.size(28.dp), color = MaterialTheme.colorScheme.onPrimaryContainer)
                    } else {
                        Icon(
                            if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            }
        }
        Surface(
            onClick = {
                haptics(Haptic.NEXT)
                onNext()
            },
            interactionSource = next,
            modifier = Modifier.size(minWidth + maxWidth - playSize, minWidth).semantics { contentDescription = "Next" },
            shape = RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp, topEnd = 24.dp, bottomEnd = 24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.SkipNext, contentDescription = null, modifier = Modifier.size(24.dp))
            }
        }
    }
}
