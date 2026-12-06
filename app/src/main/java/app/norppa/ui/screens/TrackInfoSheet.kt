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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.norppa.data.model.Track
import app.norppa.data.model.TrackLinks
import app.norppa.data.scrobble.ScrobblePreview
import app.norppa.playback.AudioStats
import app.norppa.ui.components.Artwork
import app.norppa.ui.components.ScrobbleThinking
import app.norppa.ui.components.formatDuration
import app.norppa.ui.theme.Dimens
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
internal fun TrackInfoSheet(
    track: Track,
    audio: AudioStats?,
    audioLoading: Boolean,
    commentCount: Long?,
    scrobble: ScrobblePreview?,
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

        InfoSection("Audio details") {
            val streamSpecs = listOf(
                "Codec" to audio?.codec,
                "Sample rate" to audio?.sampleRateHz?.let { "${NumberFormat.getIntegerInstance().format(it)} Hz" },
                "Channels" to audio?.channels?.let { count ->
                    when (count) {
                        1 -> "Mono"
                        2 -> "Stereo"
                        else -> count.toString()
                    }
                },
                "Bitrate" to audio?.bitrateKbps?.let { "$it kbps" },
                "Delivery" to audio?.protocol,
            )
            AnimatedContent(
                targetState = streamSpecs.any { !it.second.isNullOrBlank() },
                label = "audio format availability",
            ) { available ->
                if (available) {
                    InfoRows(streamSpecs)
                } else {
                    Text(
                        if (audioLoading) "Reading the audio format…" else "Audio format unavailable",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            InfoRows(
                listOf(
                    "Encryption" to audio?.encryption,
                    "Availability" to when {
                        track.isGoPlusLocked -> "SoundCloud Go+"
                        !track.streamable -> "Not available to stream"
                        else -> null
                    },
                ),
            )
        }

        key(track.id) {
            if (scrobble != null) {
                ScrobbleThinking(
                    preview = scrobble,
                    onCorrect = { artist, title -> onCorrect(track, artist, title) },
                    onForget = { onForget(track.id) },
                )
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

        InfoSection("Track identifiers") {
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

@Composable
private fun InfoSection(title: String, content: @Composable ColumnScope.() -> Unit) {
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
private fun InfoRows(rows: List<Pair<String, String?>>) {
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
