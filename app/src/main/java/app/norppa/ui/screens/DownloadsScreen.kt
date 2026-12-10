package app.norppa.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.exoplayer.offline.Download
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.LocalPlayback
import app.norppa.ui.components.Artwork
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.PlayingIndicator
import app.norppa.ui.components.formatDuration
import app.norppa.ui.theme.Dimens

@Composable
fun DownloadsScreen(
    onBack: () -> Unit,
    viewModel: DownloadsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val playback = LocalPlayback.current
    val playbackState by playback.state.collectAsStateWithLifecycle()
    val bottom = LocalBottomInset.current
    val done = state.items.count { it.download.state == Download.STATE_COMPLETED }
    // Only what is actually on disk can be played from here; a half-finished download has nothing
    // to read yet. The list doubles as the queue, in the order the rows are drawn.
    val playable = state.items.filter { it.download.state == Download.STATE_COMPLETED && it.track != null }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(bottom = bottom + 24.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Column(Modifier.weight(1f)) {
                    Text("Downloads", style = MaterialTheme.typography.titleLarge)
                    if (state.items.isNotEmpty()) {
                        val bytes = state.items
                            .filter { it.download.state == Download.STATE_COMPLETED }
                            .sumOf { it.download.contentLength.coerceAtLeast(0L) }
                        Text(
                            buildString {
                                append(done).append(" of ").append(state.items.size).append(" ready")
                                if (bytes > 0) append("  ·  ").append(megabytes(bytes)).append(" MB")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        if (state.items.isEmpty()) {
            item { EmptyState("No downloads") }
        }
        items(state.items, key = { it.download.request.id }) { item ->
            val index = playable.indexOfFirst { it.download.request.id == item.download.request.id }
            DownloadRow(
                item = item,
                modifier = Modifier.animateItem(),
                isCurrent = playbackState.current?.id == item.track?.id,
                isPlaying = playbackState.isPlaying,
                onPlay = if (index >= 0) {
                    { actions.play(playable.mapNotNull { it.track }, index, false) }
                } else {
                    null
                },
                onRemove = { viewModel.remove(item.download.request.id.toLongOrNull() ?: 0L) },
            )
        }
    }
}

@Composable
private fun DownloadRow(
    item: DownloadItem,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    onPlay: (() -> Unit)? = null,
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
) {
    val download = item.download
    val track = item.track
    val percent = (download.percentDownloaded / 100f).coerceIn(0f, 1f)
    val active = download.state == Download.STATE_DOWNLOADING || download.state == Download.STATE_QUEUED
    val progress by animateFloatAsState(percent, tween(200), label = "Download progress")

    Column(
        modifier
            .fillMaxWidth()
            .then(if (onPlay != null) Modifier.clickable(onClick = onPlay) else Modifier)
            .padding(horizontal = Dimens.screenPadding, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box {
                Artwork(track?.artwork_url, Dimens.thumbnail)
                if (isCurrent) {
                    Box(
                        Modifier
                            .size(Dimens.thumbnail)
                            .clip(RoundedCornerShape(Dimens.thumbnailRadius))
                            .background(Color.Black.copy(alpha = 0.55f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        PlayingIndicator(isPlaying)
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    track?.title ?: "Track ${download.request.id}",
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (isCurrent) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    buildString {
                        track?.artist?.takeIf { it.isNotBlank() }?.let { append(it).append("  ·  ") }
                        append(
                            when (download.state) {
                                Download.STATE_COMPLETED -> track?.duration?.takeIf { it > 0 }
                                    ?.let { formatDuration(it) } ?: "Downloaded"
                                Download.STATE_DOWNLOADING -> "${(percent * 100).toInt()}%"
                                Download.STATE_QUEUED -> "Queued"
                                Download.STATE_FAILED -> "Failed"
                                Download.STATE_STOPPED -> "Paused"
                                else -> "Working…"
                            }
                        )
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (download.state == Download.STATE_FAILED) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onRemove) {
                Icon(Icons.Filled.Delete, contentDescription = "Remove download", modifier = Modifier.size(20.dp))
            }
        }
        AnimatedVisibility(active, enter = fadeIn(tween(160)), exit = fadeOut(tween(120))) {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
                    .height(3.dp),
            )
        }
    }
}

private fun megabytes(bytes: Long): String =
    String.format("%.1f", bytes / (1024.0 * 1024.0))
