package app.norppa.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import app.norppa.R
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.norppa.data.model.Track
import app.norppa.data.model.TrackLinks
import app.norppa.data.scrobble.ScrobblePreview
import app.norppa.playback.PathStep
import app.norppa.ui.components.Artwork
import app.norppa.ui.components.formatDuration
import app.norppa.ui.theme.Dimens
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
internal fun TrackInfoSheet(
    track: Track,
    audioPath: List<PathStep>,
    audioLoading: Boolean,
    djStatus: String?,
    onJumpToTransition: (() -> Unit)?,
    djProgress: StateFlow<Float?>,
    commentCount: Long?,
    scrobble: ScrobblePreview?,
    alternatives: List<Pair<String, String>>,
    onCorrect: (Track, String, String) -> Unit,
    onForget: (Long) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = Dimens.screenPadding, end = Dimens.screenPadding, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "Track info",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 4.dp).semantics { heading() },
        )
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
            Column(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Artwork(track.artworkBig, size = 56.dp, radius = 16.dp)
                    Column(Modifier.weight(1f)) {
                        Text(track.title, style = MaterialTheme.typography.headlineSmall)
                        track.artist.takeIf(String::isNotBlank)?.let {
                            Text(it, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                val duration = track.full_duration?.takeIf { it > 0 } ?: track.duration
                val stats = listOfNotNull(
                    duration.takeIf { it > 0 }?.let(::formatDuration),
                    track.playback_count?.let { statLabel(it, "play") },
                    track.likes_count?.let { statLabel(it, "like") },
                    commentCount?.let { statLabel(it, "comment") },
                )
                if (stats.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        stats.forEach { stat ->
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                Text(
                                    stat,
                                    Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }
                }
            }
        }

        key(track.id) {
            if (scrobble != null) {
                ScrobbleInfo(
                    preview = scrobble,
                    alternatives = alternatives,
                    onCorrect = { artist, title -> onCorrect(track, artist, title) },
                    onForget = { onForget(track.id) },
                )
            }
        }

        InfoSection("Audio path") {
            AnimatedContent(
                targetState = audioPath.isNotEmpty(),
                label = "audio path availability",
            ) { available ->
                if (available) {
                    AudioPath(audioPath)
                } else {
                    Text(
                        if (audioLoading) "Reading the audio format…" else "Shown while the track plays",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            InfoRows(
                listOf(
                    "Availability" to when {
                        track.isGoPlusLocked -> "SoundCloud Go+"
                        !track.streamable -> "Not available to stream"
                        else -> null
                    },
                ),
            )
        }

        if (djStatus != null) {
            InfoSection("Auto DJ (Beta)") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(djStatus, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    if (onJumpToTransition != null) {
                        FilledTonalIconButton(onClick = onJumpToTransition, shape = CircleShape) {
                            Icon(painterResource(R.drawable.ic_double_chevron), "Jump to transition")
                        }
                    }
                }
                val progress = djProgress.collectAsStateWithLifecycle()
                if (progress.value != null) {
                    LinearProgressIndicator(progress = { progress.value ?: 1f }, modifier = Modifier.fillMaxWidth())
                }
            }
        }

        val credits = listOf(
            "Album" to track.publisher_metadata?.album_title,
            "Label" to track.label_name,
            "Genre" to track.genre,
            "Released" to displayDate(track.release_date),
            "Uploaded" to displayDate(track.created_at),
        )
        val description = track.description?.trim()?.takeIf(String::isNotEmpty)
        if (description != null || credits.any { !it.second.isNullOrBlank() }) {
            InfoSection("About this track") {
                description?.let {
                    SelectionContainer {
                        Text(it, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                InfoRows(credits)
            }
        }

        InfoSection("Identifiers") {
            SelectionContainer {
                InfoRows(
                    listOf(
                        "Track ID" to track.id.toString(),
                        "ISRC" to (track.isrc?.takeIf(String::isNotBlank) ?: track.publisher_metadata?.isrc),
                        "Permalink" to TrackLinks.permalink(track),
                    ),
                )
            }
        }
    }
}

/** The stops from top to bottom, joined by a line. */
@Composable
private fun AudioPath(steps: List<PathStep>) {
    val line = MaterialTheme.colorScheme.outlineVariant
    val dot = MaterialTheme.colorScheme.primary
    Column {
        steps.forEachIndexed { at, step ->
            val last = at == steps.lastIndex
            Column(
                Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        val x = if (layoutDirection == LayoutDirection.Rtl) size.width - 5.dp.toPx() else 5.dp.toPx()
                        val y = 8.dp.toPx()
                        if (at > 0) drawLine(line, Offset(x, 0f), Offset(x, y), 2.dp.toPx())
                        if (!last) drawLine(line, Offset(x, y), Offset(x, size.height), 2.dp.toPx())
                        drawCircle(dot, 5.dp.toPx(), Offset(x, y))
                    }
                    .padding(start = 24.dp, bottom = if (last) 0.dp else 20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.semantics(mergeDescendants = true) {}) {
                    Text(
                        step.stage,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(step.summary, style = MaterialTheme.typography.titleSmall)
                }
                if (step.details.any { !it.second.isNullOrBlank() }) InfoRows(step.details)
            }
        }
    }
}

@Composable
internal fun InfoSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            content()
        }
    }
}

@Composable
internal fun InfoRows(rows: List<Pair<String, String?>>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((label, value) in rows) {
            if (value.isNullOrBlank()) continue
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    label,
                    modifier = Modifier.weight(0.42f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    value,
                    modifier = Modifier.weight(0.58f),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

private fun statLabel(count: Long, singular: String): String {
    val number = NumberFormat.getIntegerInstance().format(count)
    return "$number ${if (count == 1L) singular else "${singular}s"}"
}

private fun displayDate(timestamp: String?): String? =
    timestamp?.substringBefore('T')?.takeIf(String::isNotBlank)?.let { date ->
        runCatching { LocalDate.parse(date).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) }
            .getOrDefault(date)
    }
