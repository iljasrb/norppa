package app.norppa.ui.screens

import app.norppa.ui.components.SearchField
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.material3.Checkbox
import app.norppa.ui.components.LocalTrackMenu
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
import app.norppa.ui.components.PageHeader
import app.norppa.ui.components.PlayButtons
import app.norppa.ui.components.PlayingIndicator
import app.norppa.ui.components.formatDuration
import app.norppa.ui.theme.Dimens
import app.norppa.ui.theme.Motion
import app.norppa.ui.theme.itemMotion

@Composable
fun DownloadsScreen(
    onBack: () -> Unit,
    viewModel: DownloadsViewModel = hiltViewModel(),
) {
    var query by rememberSaveable { mutableStateOf("") }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val playback = LocalPlayback.current
    val playbackState by playback.nowPlaying.collectAsStateWithLifecycle()
    val bottom = LocalBottomInset.current
    val selection = rememberSelection("downloads") { ids -> ids.forEach(viewModel::remove) }
    val openMenu = LocalTrackMenu.current
    val completed = remember(state.items) { state.items.filter { it.download.state == Download.STATE_COMPLETED } }
    val done = completed.size
    val bytes = remember(completed) { completed.sumOf { it.download.contentLength.coerceAtLeast(0L) } }
    val visible = remember(state.items, query) {
        val term = query.trim()
        if (term.isEmpty()) state.items else state.items.filter {
            it.track?.matchesSearch(term) ?: "Track ${it.download.request.id}".contains(term, true)
        }
    }
    val playable = remember(visible) {
        visible.filter { it.download.state == Download.STATE_COMPLETED && it.track != null }
    }
    val tracks = remember(playable) { playable.mapNotNull { it.track } }
    val positions = remember(playable) { playable.withIndex().associate { it.value.download.request.id to it.index } }

    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(bottom = bottom + 24.dp),
    ) {
        item {
            PageHeader(
                title = "Downloads",
                subtitle = if (state.items.isEmpty()) null else buildString {
                    append(done).append(" of ").append(state.items.size).append(" ready")
                    if (bytes > 0) append(", ").append(megabytes(bytes)).append(" MB")
                },
                onBack = if (selection.editing) selection::finish else onBack,
            ) {
                if (state.items.isNotEmpty()) SelectionActions(selection,
                    visible.mapNotNull { it.download.request.id.toLongOrNull() },
                    completed.mapNotNull { it.track }, { actions.play(it, 0, false) })
            }
        }
        item(key = "search") { SearchField(query, "Search downloads", { query = it }) }
        if (visible.isEmpty()) {
            item { EmptyState(if (query.isBlank()) "No downloads" else "No matches") }
        } else {
            item {
                PlayButtons(tracks, Modifier.padding(horizontal = Dimens.screenPadding, vertical = 12.dp)) { actions.play(it, 0, false) }
            }
        }
        items(visible, key = { it.download.request.id }) { item ->
            val index = positions[item.download.request.id] ?: -1
            val id = item.download.request.id.toLongOrNull()
            DownloadRow(
                item = item,
                modifier = itemMotion(),
                isCurrent = playbackState.current?.id == item.track?.id,
                isPlaying = playbackState.isPlaying,
                onPlay = if (index >= 0) {
                    { actions.play(tracks, index, false) }
                } else {
                    null
                },
                onRemove = { if (id != null) selection.pending = setOf(id) },
                checked = if (selection.editing) id in selection.ids else null,
                onToggle = { if (id != null) selection.toggle(id) },
                onHold = item.track?.let { { openMenu(it) } },
            )
        }
    }
}

@Composable
private fun DownloadRow(
    item: DownloadItem,
    onRemove: () -> Unit,
    checked: Boolean?,
    onToggle: () -> Unit,
    onHold: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onPlay: (() -> Unit)? = null,
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
) {
    val download = item.download
    val track = item.track
    val percent = (download.percentDownloaded / 100f).coerceIn(0f, 1f)
    val active = download.state == Download.STATE_DOWNLOADING || download.state == Download.STATE_QUEUED
    val progress by animateFloatAsState(percent, Motion.effects(), label = "Download progress")

    Column(
        modifier
            .fillMaxWidth()
            .combinedClickable(onLongClick = onHold, onClick = {
                if (checked != null) onToggle() else onPlay?.invoke()
            })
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
                        track?.artist?.takeIf { it.isNotBlank() }?.let { append(it).append(", ") }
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
            if (checked != null) Checkbox(checked, onCheckedChange = { onToggle() })
            else IconButton(onClick = onRemove) {
                Icon(Icons.Filled.Delete, contentDescription = "Remove download", modifier = Modifier.size(20.dp))
            }
        }
        AnimatedVisibility(active, enter = Motion.appear + expandVertically(Motion.spatial()), exit = Motion.vanish + shrinkVertically(Motion.fastSpatial())) {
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
