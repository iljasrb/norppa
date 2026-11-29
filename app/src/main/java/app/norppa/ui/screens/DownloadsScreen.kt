package app.norppa.ui.screens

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.exoplayer.offline.Download
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.components.Artwork
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.formatDuration
import app.norppa.ui.theme.Dimens

@Composable
fun DownloadsScreen(
    onBack: () -> Unit,
    viewModel: DownloadsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val bottom = LocalBottomInset.current
    val done = state.items.count { it.download.state == Download.STATE_COMPLETED }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(bottom = bottom + 24.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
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
            item { EmptyState("Downloaded tracks play without a connection") }
        }
        items(state.items, key = { it.download.request.id }) { item ->
            DownloadRow(item) { viewModel.remove(item.download.request.id.toLongOrNull() ?: 0L) }
        }
    }
}

@Composable
private fun DownloadRow(item: DownloadItem, onRemove: () -> Unit) {
    val download = item.download
    val track = item.track
    val percent = (download.percentDownloaded / 100f).coerceIn(0f, 1f)
    val active = download.state == Download.STATE_DOWNLOADING || download.state == Download.STATE_QUEUED

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.screenPadding, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Artwork(track?.artwork_url, Dimens.thumbnail)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    track?.title ?: "Track ${download.request.id}",
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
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
                Icon(Icons.Filled.Delete, contentDescription = "Remove", modifier = Modifier.size(20.dp))
            }
        }
        if (active) {
            LinearProgressIndicator(
                progress = { percent },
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
