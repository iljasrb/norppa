package app.norppa.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.ui.platform.LocalContext
import app.norppa.ui.components.openExternal
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.norppa.data.scrobble.ArtistOrigin
import app.norppa.data.scrobble.ChunkRole
import app.norppa.data.scrobble.Decider
import app.norppa.data.scrobble.ScrobblePreview
import app.norppa.data.scrobble.ScrobbleTrace
import app.norppa.data.scrobble.TraceRow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

internal fun creditLabel(label: String, count: Int): String =
    if (count > 1) "$label ($count)" else label

/**
 * What a scrobble of this track says, how that was read out of the upload, and what tipped the
 * reading. The last word is the listener's: a correction is remembered for the track.
 */
@Composable
internal fun ScrobbleInfo(
    preview: ScrobblePreview,
    alternatives: List<Pair<String, String>>,
    onCorrect: (String, String) -> Unit,
    onForget: () -> Unit,
) {
    val trace = preview.trace
    var fixing by remember { mutableStateOf(false) }
    if (fixing) {
        FixDialog(
            alternatives = alternatives,
            artist = preview.artist,
            title = preview.title,
            onDismiss = { fixing = false },
            onSave = { artist, title ->
                fixing = false
                onCorrect(artist, title)
            },
        )
    }

    InfoSection("Scrobble") {
        InfoRows(
            listOf(
                creditLabel("Artist", preview.artistCount) to preview.artist,
                // One artist field and no notion of a credit: a list reaches them as its first name.
                "Artist on Last.fm" to preview.leadArtist.takeIf { it != preview.artist },
                "Title" to preview.title,
                creditLabel("Version", trace?.versionArtists.orEmpty().size) to trace?.version?.let { version ->
                    if (trace.versionArtists.isEmpty()) version
                    else "$version by ${trace.versionArtists.joinToString(" & ")}"
                },
            ),
        )
        noteOf(preview)?.let { Quiet(it) }
        if (trace != null) {
            FilledTonalButton(
                onClick = { if (trace.corrected) onForget() else fixing = true },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (trace.corrected) "Undo your correction" else "Correct artist or title") }

            if (!trace.corrected) {
                Subheading("How it was read")
                Timeline(trace)
                if (trace.rival != null) {
                    Subheading("What decided it")
                    Weights(trace)
                }
            }
        }
    }
}

private fun noteOf(preview: ScrobblePreview): String? = when {
    !preview.connected -> "Nothing is sent: no scrobbling service is switched on. This is what it would get."
    preview.trace?.corrected == true -> "You corrected this track, so this is what gets scrobbled."
    !preview.smart -> "Smart scrobbling is off, so this is the upload’s own artist and title."
    preview.chapters > 0 -> "Scrobbled track by track, from the tracklist in its description. This part has no name there."
    else -> null
}

@Composable
private fun Subheading(text: String) = Text(
    text,
    style = MaterialTheme.typography.titleSmall,
    modifier = Modifier.padding(top = 8.dp).semantics { heading() },
)

@Composable
private fun Quiet(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

// ---------------------------------------------------------------------------------------------
// Timeline
// ---------------------------------------------------------------------------------------------

private enum class Mark { DECIDED, SOURCE, STEP, ASKING }

private data class Stop(val mark: Mark, val label: String, val value: String, val url: String? = null)

/** The upload title, every piece of it in the order it was typed, and then the catalogue. */
private fun stopsOf(trace: ScrobbleTrace): List<Stop> = buildList {
    add(
        Stop(
            if (trace.decidedBy == Decider.TITLE) Mark.DECIDED else Mark.SOURCE,
            "Upload title",
            when {
                trace.undecided -> "Reads both ways"
                trace.confidence >= 0.9 -> "Clear"
                trace.confidence >= 0.75 -> "Likely"
                trace.confidence >= 0.5 -> "Unsure"
                else -> "A guess"
            },
        ),
    )
    trace.chunks.forEach { chunk ->
        val label = when (chunk.role) {
            ChunkRole.ACT -> "Artist"
            ChunkRole.SONG -> "Title"
            ChunkRole.VERSION -> "Version"
            ChunkRole.FEATURED -> "Guest artist"
            ChunkRole.JUNK -> "Left out"
        }
        add(Stop(Mark.STEP, label, chunk.text))
    }
    trace.artistFrom?.let { origin ->
        val source = when (origin) {
            ArtistOrigin.RELEASE_INFO -> "From the release info"
            ArtistOrigin.UPLOADER -> "The uploader"
            ArtistOrigin.VERSION_MAKER -> "Whoever made the version"
        }
        add(Stop(Mark.STEP, "Artist", source))
    }
    val verdict = trace.verdict
    add(
        Stop(
            when {
                trace.asking -> Mark.ASKING
                trace.decidedBy == Decider.CATALOGUE -> Mark.DECIDED
                else -> Mark.SOURCE
            },
            "MusicBrainz",
            when {
                verdict != null -> if (verdict.recording) "Matched the recording" else "Matched the names"
                trace.asking -> "Checking…"
                trace.onFile -> "No match"
                trace.wantsCatalogue -> "Not checked yet"
                else -> "Not needed"
            },
            url = verdict?.recordingUrl,
        ),
    )
}

private val RailWidth = 14.dp
private val MarkRadius = 5.dp

/** Half a line of text, so a mark sits level with the first line of its row. */
private val MarkCentre = 10.dp

@Composable
private fun Timeline(trace: ScrobbleTrace) {
    val stops = remember(trace) { stopsOf(trace) }
    Column(Modifier.fillMaxWidth()) {
        stops.forEachIndexed { index, stop -> TimelineRow(stop, first = index == 0, last = index == stops.lastIndex) }
    }
}

@Composable
private fun TimelineRow(stop: Stop, first: Boolean, last: Boolean) {
    val context = LocalContext.current
    val link = stop.url?.let { url ->
        Modifier.clickable(onClickLabel = "Open recording on MusicBrainz") {
            if (!openExternal(context, url)) Toast.makeText(context, "Could not open browser", Toast.LENGTH_SHORT).show()
        }
    } ?: Modifier
    // A taller touch target, inside the rail so that the line stays whole.
    val space = if (stop.url != null) 12.dp else 0.dp
    val rail = MaterialTheme.colorScheme.outlineVariant
    val accent = MaterialTheme.colorScheme.primary
    Row(
        Modifier
            .fillMaxWidth()
            .then(link)
            .drawBehind {
                val x = RailWidth.toPx() / 2
                val centre = (MarkCentre + space).toPx()
                val radius = MarkRadius.toPx()
                val stroke = 2.dp.toPx()
                // The rail stops at the edge of each mark: through a hollow ring it reads as a scratch.
                if (!first) drawLine(rail, Offset(x, 0f), Offset(x, centre - radius), stroke)
                if (!last) drawLine(rail, Offset(x, centre + radius), Offset(x, size.height), stroke)
                when (stop.mark) {
                    Mark.DECIDED -> drawCircle(accent, radius, Offset(x, centre))
                    Mark.SOURCE -> drawCircle(accent, radius - 1.dp.toPx(), Offset(x, centre), style = Stroke(stroke))
                    Mark.STEP -> drawCircle(rail, radius - 1.dp.toPx(), Offset(x, centre), style = Stroke(stroke))
                    Mark.ASKING -> Unit
                }
            }
            .padding(top = space, bottom = if (last) space else 10.dp),
    ) {
        Box(Modifier.width(RailWidth)) { if (stop.mark == Mark.ASKING) AskingWave() }
        Spacer(Modifier.width(12.dp))
        Text(
            stop.label,
            style = if (stop.mark == Mark.STEP) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.labelLarge,
            color = if (stop.mark == Mark.STEP) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(0.42f),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            if (stop.url != null) "${stop.value} ↗" else stop.value,
            style = MaterialTheme.typography.bodyMedium,
            color = if (stop.url != null) accent else if (stop.mark == Mark.STEP) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(0.58f),
        )
    }
}

/** The rail itself, flowing, for as long as MusicBrainz is being asked. */
@Composable
private fun AskingWave() {
    val color = MaterialTheme.colorScheme.primary
    val phase = rememberInfiniteTransition(label = "Asking").animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(durationMillis = 1400, easing = LinearEasing)),
        label = "Phase",
    )
    Canvas(Modifier.width(RailWidth).height(MarkCentre * 2)) {
        val path = Path()
        var y = 0f
        while (y <= size.height) {
            val along = y / size.height
            // Pinned at both ends, so it meets the rail above it exactly.
            val x = size.width / 2 + (size.width / 2 - 3.dp.toPx()) * sin(PI.toFloat() * along) *
                sin(along * 3f * PI.toFloat() + phase.value)
            if (y == 0f) path.moveTo(x, y) else path.lineTo(x, y)
            y += 2f
        }
        drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
    }
}

// ---------------------------------------------------------------------------------------------
// Weights
// ---------------------------------------------------------------------------------------------

private const val MAX_BARS = 4
private val BarArea = 112.dp

/**
 * What separated this reading from the next best one. Every bar is a difference between the two, so
 * right argues for the reading that won and left for the other, and right always adds up to more.
 */
@Composable
private fun Weights(trace: ScrobbleTrace) {
    val (artist, title) = trace.rival ?: return
    Quiet("Next best reading: " + if (artist.isBlank()) "“$title”, with no artist" else "“$title” by $artist")
    if (trace.clues.isEmpty()) {
        Quiet("Nothing told the two apart.")
        return
    }
    val shown = trace.clues.take(MAX_BARS).toMutableList()
    val rest = trace.clues.drop(MAX_BARS).sumOf { it.weight }
    if (abs(rest) > 0.005) shown += TraceRow("Everything else", rest)
    val scale = shown.maxOf { abs(it.weight) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        shown.forEach { WeightRow(it, scale) }
        Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.weight(1f))
            Row(Modifier.width(BarArea), horizontalArrangement = Arrangement.SpaceBetween) {
                Legend("Against")
                Legend("For")
            }
        }
    }
}

@Composable
private fun Legend(text: String) = Text(
    text,
    style = MaterialTheme.typography.labelSmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
private fun WeightRow(clue: TraceRow, scale: Double) {
    val supports = clue.weight >= 0
    val fraction = (abs(clue.weight) / scale).toFloat()
    val bar = if (supports) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val axis = MaterialTheme.colorScheme.outline
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            contentDescription = "${clue.label}, ${if (supports) "for" else "against"} this reading"
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            clue.label,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 12.dp),
        )
        Canvas(Modifier.width(BarArea).height(12.dp)) {
            val round = CornerRadius(size.height / 2)
            val middle = size.width / 2
            drawRoundRect(track, cornerRadius = round)
            // Never shorter than it is tall, or the smallest clues round away to nothing.
            val length = (middle * fraction).coerceAtLeast(size.height)
            drawRoundRect(
                bar,
                topLeft = Offset(if (supports) middle else middle - length, 0f),
                size = Size(length, size.height),
                cornerRadius = round,
            )
            drawLine(axis, Offset(middle, 0f), Offset(middle, size.height), 1.5.dp.toPx())
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Correcting
// ---------------------------------------------------------------------------------------------

@Composable
internal fun FixDialog(
    artist: String,
    title: String,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
    note: String = "Used every time this track is scrobbled.",
    /** Other ways to read the upload, one tap away. */
    alternatives: List<Pair<String, String>> = emptyList(),
    /** The names are a guess, so leaving them as they are is an answer too. */
    doubtful: Boolean = false,
) {
    var typedArtist by remember { mutableStateOf(artist) }
    var typedTitle by remember { mutableStateOf(title) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Correct scrobble") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(note, style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(typedArtist, { typedArtist = it }, label = { Text("Artist") }, singleLine = true)
                OutlinedTextField(typedTitle, { typedTitle = it }, label = { Text("Title") }, singleLine = true)
                if (alternatives.isNotEmpty()) {
                    Text("Or is it one of these?", style = MaterialTheme.typography.titleSmall)
                    alternatives.forEach { (otherArtist, otherTitle) ->
                        Surface(
                            onClick = {
                                typedArtist = otherArtist
                                typedTitle = otherTitle
                            },
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                Text(otherTitle, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Quiet(otherArtist)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = typedArtist.isNotBlank() && typedTitle.isNotBlank(),
                onClick = { onSave(typedArtist.trim(), typedTitle.trim()) },
            ) { Text(if (doubtful && typedArtist == artist && typedTitle == title) "Looks right" else "Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
