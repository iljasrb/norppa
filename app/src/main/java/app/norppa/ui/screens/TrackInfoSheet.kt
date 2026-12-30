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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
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
import app.norppa.ui.components.formatCount
import app.norppa.ui.components.formatDuration
import app.norppa.ui.theme.Dimens
import app.norppa.playback.DjPreview
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
internal fun TrackInfoSheet(
    track: Track,
    audioPath: List<PathStep>,
    audioLoading: Boolean,
    djStatus: String?,
    djPlan: DjPreview?,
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

        if (djStatus != null) DjInfo(djStatus, djPlan, djProgress, onJumpToTransition)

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
            val availability = when {
                track.isGoPlusLocked -> "SoundCloud Go+"
                !track.streamable -> "Not available to stream"
                else -> null
            }
            if (availability != null) InfoRows(listOf("Availability" to availability))
        }

        val credits = listOf(
            "Album" to track.publisher_metadata?.album_title,
            "Label" to track.label_name,
            "Genre" to track.genre,
            "Released" to displayDate(track.release_date),
            "Uploaded" to displayDate(track.created_at),
        )
        val description = track.description?.trim()?.takeIf(String::isNotEmpty)
        InfoSection("About this track") {
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    description?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    InfoRows(
                        credits + listOf(
                            "ISRC" to (track.isrc?.takeIf(String::isNotBlank) ?: track.publisher_metadata?.isrc),
                            "Track ID" to track.id.toString(),
                            "Link" to TrackLinks.permalink(track)?.removePrefix("https://"),
                        ),
                    )
                }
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
                        val y = 10.dp.toPx()
                        if (at > 0) drawLine(line, Offset(x, 0f), Offset(x, y), 2.dp.toPx())
                        if (!last) drawLine(line, Offset(x, y), Offset(x, size.height), 2.dp.toPx())
                        drawCircle(dot, 5.dp.toPx(), Offset(x, y))
                    }
                    .padding(start = 24.dp, bottom = if (last) 0.dp else 12.dp)
                    .semantics(mergeDescendants = true) {},
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        step.stage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        step.summary,
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.End,
                    )
                }
                val details = step.details.filter { !it.second.isNullOrBlank() }.joinToString(" · ") { (label, value) ->
                    if (label in SelfEvident || label == step.summary) value.orEmpty() else "$label $value"
                }
                if (details.isNotEmpty()) {
                    Text(
                        details,
                        Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.End,
                    )
                }
            }
        }
    }
}

private val SelfEvident = setOf("Format", "Delivery", "Name", "Type", "Connection")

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
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    value,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

private fun statLabel(count: Long, singular: String): String {
    return "${formatCount(count)} ${if (count == 1L) singular else "${singular}s"}"
}

private fun displayDate(timestamp: String?): String? =
    timestamp?.substringBefore('T')?.takeIf(String::isNotBlank)?.let { date ->
        runCatching { LocalDate.parse(date).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) }
            .getOrDefault(date)
    }
