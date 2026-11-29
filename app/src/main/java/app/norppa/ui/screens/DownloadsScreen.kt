package app.norppa.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.exoplayer.offline.Download
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.components.EmptyState
import app.norppa.ui.theme.Dimens

@Composable
fun DownloadsScreen(
    onBack: () -> Unit,
    viewModel: DownloadsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val bottom = LocalBottomInset.current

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
                Text(
                    "Downloads",
                    style = MaterialTheme.typography.titleLarge,
                )
            }
        }
        if (state.downloads.isEmpty()) {
            item { EmptyState("Downloaded tracks play without a connection") }
        }
        items(state.downloads, key = { it.request.id }) { download ->
            DownloadRow(download, onRemove = { viewModel.remove(download.request.id.toLongOrNull() ?: 0L) })
        }
    }
}

@Composable
private fun DownloadRow(download: Download, onRemove: () -> Unit) {
    val percent = (download.percentDownloaded / 100f).coerceIn(0f, 1f)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.screenPadding, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Track ${download.request.id}",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    when (download.state) {
                        Download.STATE_COMPLETED -> "Downloaded"
                        Download.STATE_DOWNLOADING -> "${(percent * 100).toInt()}%"
                        Download.STATE_QUEUED -> "Queued"
                        Download.STATE_FAILED -> "Failed"
                        Download.STATE_STOPPED -> "Paused"
                        else -> "Working…"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onRemove) {
                Icon(Icons.Filled.Delete, contentDescription = "Remove", modifier = Modifier.size(20.dp))
            }
        }
        if (download.state == Download.STATE_DOWNLOADING) {
            LinearProgressIndicator(
                progress = { percent },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
            )
        }
    }
}
