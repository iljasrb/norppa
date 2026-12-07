package app.norppa.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.norppa.data.scrobble.ChunkRole
import app.norppa.data.scrobble.ScrobblePreview
import app.norppa.data.scrobble.ScrobbleTrace
import app.norppa.data.scrobble.TitleChunk
import app.norppa.data.scrobble.TraceRow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * The scrobbling section of the player's info sheet, in the sheet's own table language: the names a
 * service will receive, then the journey that chose them, then the weights it was chosen on.
 *
 * The last word stays with the listener — a private edit or a joke credit is wrong in a way no
 * evidence settles — so the table ends with the row that opens the correction dialog. Nothing moves
 * unless something is happening: only the wave, while MusicBrainz is being asked.
 */
@Composable
fun ScrobbleThinking(
    preview: ScrobblePreview,
    onCorrect: (String, String) -> Unit,
    onForget: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val trace = preview.trace
    Column(modifier.fillMaxWidth()) {
        DetailSection("Scrobbling")
        DetailRow("Smart scrobbling", if (preview.smart) "on" else "off")
        DetailRow("Title", preview.title)
        DetailRow(artistsLabel(preview.artist), preview.artist)
        // Last.fm and Libre.fm hold one artist field and no notion of a credit, so a list reaches them
        // as its first act. Shown only when it differs from the row above, which otherwise states the
        // credit and leaves the reader to assume the service got all of it.
        if (preview.leadArtist != preview.artist) DetailRow("First act", preview.leadArtist)
        trace?.version?.let { version ->
            DetailRow(versionLabel(trace.versionArtists), versionValue(version, trace.versionArtists))
        }
        // The last row of the table is the listener's own word on it: the same row shape as the
        // fields above, so a correction is something you edit, not something you hunt for.
        if (trace != null) {
            ManualEdit(
                trace = trace,
                artist = preview.artist,
                title = preview.title,
                onCorrect = onCorrect,
                onForget = onForget,
            )
        }
        // Only what the listener needs warning about. That the reading was rewritten goes without
        // saying — it is rewritten in front of them.
        statusOf(preview)?.let { warning ->
            Text(
                warning,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        if (trace != null) {
            DetailSection("Timeline")
            Spacer(Modifier.height(6.dp))
            Journey(trace)
            // A correction is an answer, not an argument: nothing was weighed, and a graph of one
            // person's word would be decoration.
            val evidence = if (trace.corrected) {
                emptyList()
            } else {
                trace.stages.firstOrNull { it.rows.isNotEmpty() }?.rows.orEmpty()
            }
            if (evidence.isNotEmpty()) {
                DetailSection("Weight graph")
                Spacer(Modifier.height(4.dp))
                WeightGraph(evidence)
            }
        }
    }
}

/** Whose work a row of the journey was: the phone, or the catalogue. */
private enum class Side { LOCAL, CATALOGUE }

/** What a row of the rail is: a source, a piece of the title, or the live catalogue ask. */
private enum class Kind { SOURCE, STEP, WAVE }

private data class JourneyRow(
    val kind: Kind,
    val side: Side,
    /** A source node is a dot: filled when that source had the last word, hollow when it did not. */
    val filled: Boolean = false,
    val pill: String? = null,
    val pillActive: Boolean = false,
    /** The source's standing note, set against the right edge like the table's values. */
    val note: String? = null,
    /** A step: what this piece of the title became, and the piece itself. */
    val action: String? = null,
    val text: String? = null,
)

/** What each piece of an upload title became, said in the sheet's own vocabulary. */
private fun actionOf(role: ChunkRole): String = when (role) {
    ChunkRole.ACT -> "Act"
    ChunkRole.SONG -> "Song"
    ChunkRole.VERSION -> "Version kept"
    ChunkRole.FEATURED -> "Moved to artist"
    ChunkRole.JUNK -> "Dropped"
}

/**
 * The journey as rows, in the order it happened: who read it, every piece of the upload title it used
 * — in the order the uploader typed them — and where the catalogue stands. The catalogue's own stage
 * is not one more step; it is where the rail ends.
 */
private fun journeyOf(trace: ScrobbleTrace): List<JourneyRow> {
    val corrected = trace.decidedBy == ScrobbleTrace.TRACE_LISTENER
    val byBrainz = trace.decidedBy == ScrobbleTrace.TRACE_BRAINZ
    val rows = mutableListOf(
        JourneyRow(
            kind = Kind.SOURCE,
            side = Side.LOCAL,
            filled = !corrected && !byBrainz,
            pill = if (corrected) "you" else "norppa",
            pillActive = !corrected && !byBrainz,
            note = if (corrected) {
                null
            } else {
                "${confidenceWord(trace.confidence)} ${(trace.confidence * 100).toInt()}%"
            },
        ),
    )
    // The upload's own words, one step per piece the parser took. A trace with no cut recorded still
    // says what it did with the title, so the rail never reads as an empty list between two pills.
    val pieces = trace.chunks
    if (pieces.isNotEmpty()) {
        pieces.forEach { chunk -> rows += stepOf(chunk) }
    } else {
        trace.reasons.forEach { line -> rows += JourneyRow(Kind.STEP, Side.LOCAL, action = sentence(line)) }
    }
    val verdict = trace.stages.firstOrNull { it.stage == ScrobbleTrace.TRACE_BRAINZ }
    when {
        // The listener answered from outside the argument; the catalogue was never consulted.
        corrected -> Unit
        verdict != null -> rows += JourneyRow(
            kind = Kind.SOURCE,
            side = Side.CATALOGUE,
            filled = byBrainz,
            pill = "MusicBrainz",
            pillActive = byBrainz,
            note = verdict.headline,
        )
        trace.asking -> rows += JourneyRow(
            kind = Kind.WAVE,
            side = Side.CATALOGUE,
            pill = "MusicBrainz",
            note = "asking…",
        )
        else -> rows += JourneyRow(
            kind = Kind.SOURCE,
            side = Side.CATALOGUE,
            pill = "MusicBrainz",
            note = "no verdict",
        )
    }
    return rows
}

private fun stepOf(chunk: TitleChunk) = JourneyRow(
    kind = Kind.STEP,
    side = Side.LOCAL,
    action = actionOf(chunk.role),
    text = chunk.text,
)

/**
 * The rail: every row on one line, read top to bottom. Each row draws its own segment, from its node
 * down to its last pixel and — below the first row — from its first pixel up to its node, so the
 * line runs unbroken into whatever height the words need and touches every node edge it meets.
 */
@Composable
private fun Journey(trace: ScrobbleTrace) {
    val rows = remember(trace) { journeyOf(trace) }
    Column(Modifier.fillMaxWidth()) {
        rows.forEachIndexed { index, row ->
            JourneyRowView(
                row = row,
                isFirst = index == 0,
                isLast = index == rows.lastIndex,
            )
        }
    }
}

@Composable
private fun JourneyRowView(row: JourneyRow, isFirst: Boolean, isLast: Boolean) {
    val tint = when (row.side) {
        Side.CATALOGUE -> MaterialTheme.colorScheme.primary
        Side.LOCAL -> MaterialTheme.colorScheme.secondary
    }
    val rail = MaterialTheme.colorScheme.outlineVariant
    Row(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                // The wave is its own connector: a line behind it would only muddy the stroke.
                if (row.kind == Kind.WAVE) return@drawBehind
                val x = RAIL_X.toPx()
                val stroke = 2.dp.toPx()
                // Segments stop at the node's edge: a line drawn through a hollow ring reads as a
                // scratch across it, not as a rail.
                if (!isFirst) {
                    drawLine(rail, Offset(x, 0f), Offset(x, NODE_TOP.toPx()), stroke)
                }
                if (!isLast) {
                    drawLine(rail, Offset(x, NODE_BOTTOM.toPx()), Offset(x, size.height), stroke)
                }
            }
            .padding(bottom = if (isLast) 0.dp else ROW_GAP),
    ) {
        Box(
            Modifier
                .width(NODE_COLUMN)
                .padding(top = if (row.kind == Kind.WAVE) 0.dp else NODE_TOP),
            contentAlignment = Alignment.TopCenter,
        ) {
            when (row.kind) {
                Kind.WAVE -> WaveMark(tint)
                Kind.STEP -> StepMark(rail)
                Kind.SOURCE -> SourceMark(tint = tint, filled = row.filled, rail = rail)
            }
        }
        Spacer(Modifier.width(12.dp))
        when (row.kind) {
            Kind.SOURCE -> SourceBody(row, tint, active = row.pillActive)
            Kind.STEP -> StepBody(row)
            Kind.WAVE -> SourceBody(row, tint, active = false)
        }
    }
}

/** The dot that starts and ends the rail: filled when this source decided, hollow when it did not. */
@Composable
private fun SourceMark(tint: Color, filled: Boolean, rail: Color) {
    Box(
        Modifier
            .size(MARK_SIZE)
            .clip(CircleShape)
            .background(if (filled) tint else Color.Transparent)
            .border(1.5.dp, if (filled) tint else rail, CircleShape),
    )
}

/** A piece of the title on the way: a quiet ring, so the two sources stay the loudest marks. */
@Composable
private fun StepMark(rail: Color) {
    Box(
        Modifier
            .size(MARK_SIZE)
            .clip(CircleShape)
            .border(1.5.dp, rail, CircleShape),
    )
}

/**
 * The one moving thing in the section: the rail itself, flowing, while MusicBrainz is being asked.
 * The wave is pinned to the rail at both ends and breathes in between, so the ask reads as part of
 * the journey rather than a spinner beside it.
 */
@Composable
private fun WaveMark(tint: Color) {
    val phase by rememberInfiniteTransition(label = "asking").animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(durationMillis = 1400, easing = LinearEasing)),
        label = "phase",
    )
    Canvas(
        Modifier
            .width(NODE_COLUMN)
            .height(WAVE_HEIGHT),
    ) {
        val middle = size.width / 2f
        val amplitude = (size.width / 2f) - 3.dp.toPx()
        val path = Path()
        var y = 0f
        while (y <= size.height) {
            val along = y / size.height
            // Pinned at both ends so the stroke meets the segments above and below exactly.
            val taper = sin(PI.toFloat() * along)
            val x = middle + amplitude * taper * sin(along * 2f * PI.toFloat() * 1.5f + phase)
            if (y == 0f) path.moveTo(x, y) else path.lineTo(x, y)
            y += 2f
        }
        drawPath(
            path = path,
            color = tint,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

/**
 * A source row: the pill naming whose work this is, and its standing note set against the right edge —
 * the same place the table above puts its values, so the block reads as one column of information.
 */
@Composable
private fun RowScope.SourceBody(row: JourneyRow, tint: Color, active: Boolean) {
    Row(
        Modifier.weight(1f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Pill(row.pill.orEmpty(), active = active, tint = tint)
        row.note?.let { note ->
            Spacer(Modifier.weight(1f))
            Text(
                note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * A piece of the upload title: what it became on the left, the text itself on the right, in the same
 * column the table above uses for its values.
 */
@Composable
private fun RowScope.StepBody(row: JourneyRow) {
    Row(
        Modifier.weight(1f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            row.action.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        Text(
            row.text.orEmpty(),
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * A pill naming a source — norppa, MusicBrainz, you. The one that decided the answer is lit; the
 * one that was asked nothing stays quiet.
 */
@Composable
private fun Pill(label: String, active: Boolean, tint: Color) {
    Surface(
        shape = CircleShape,
        color = if (active) tint.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surface,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) tint else MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
        )
    }
}

/**
 * The weights behind the winning reading, as they were first drawn: each one a bar growing from a
 * centre axis — right for what argued for this reading, left for what argued against it — scaled
 * against the strongest single weight, with the argument set out above it and the legend below.
 *
 * Refined in three places: the axis now runs once through the whole graph instead of restarting at
 * every row, the numbers use the app's own face with tabular figures instead of the platform's
 * monospaced one, and the bars stay still — this is a record of a decision, not a performance.
 */
@Composable
private fun WeightGraph(rows: List<TraceRow>) {
    val ordered = rows.sortedByDescending { abs(it.weight) }.take(CHART_ROWS)
    val scale = ordered.maxOf { abs(it.weight) }.coerceAtLeast(0.5)
    val net = rows.sumOf { it.weight }
    val axis = MaterialTheme.colorScheme.outlineVariant

    Column(Modifier.fillMaxWidth()) {
        Text(
            "net ${"%+.2f".format(net)}",
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth()) {
            Canvas(Modifier.matchParentSize()) {
                val x = size.width - AXIS_FROM_RIGHT.toPx()
                drawLine(axis, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
            }
            Column {
                ordered.forEach { row -> WeightRow(row, scale) }
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth()) {
            Text(
                "against",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                "for this reading",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun WeightRow(row: TraceRow, scale: Double) {
    val positive = row.weight >= 0
    val fraction = (abs(row.weight) / scale).toFloat().coerceIn(0.04f, 1f)
    val barColor = if (positive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error

    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            row.label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(10.dp))
        Canvas(
            Modifier
                .width(BAR_WIDTH)
                .height(BAR_HEIGHT),
        ) {
            val middle = size.width / 2f
            val reach = middle - 1.dp.toPx()
            val width = reach * fraction
            if (width <= 0f) return@Canvas
            val top = 1.dp.toPx()
            val height = size.height - 2.dp.toPx()
            val left = if (positive) middle + 1.dp.toPx() else middle - 1.dp.toPx() - width
            drawRoundRect(
                color = barColor,
                topLeft = Offset(left, top),
                size = Size(width, height),
                cornerRadius = CornerRadius(height / 2f),
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            "%+.2f".format(row.weight),
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = if (positive) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.error
            },
            textAlign = TextAlign.End,
            modifier = Modifier.width(WEIGHT_COLUMN),
        )
    }
}

/**
 * The listener's own word on the reading, as the last row of the table: "Manual edit", and what you
 * can do about it. A dialog asks for the two fields, prefilled with what the scrobble would say;
 * what is typed is remembered against the track and never expires, and it is offered back as "Undo"
 * rather than hidden, so a mistake stays repairable.
 */
@Composable
private fun ManualEdit(
    trace: ScrobbleTrace,
    artist: String,
    title: String,
    onCorrect: (String, String) -> Unit,
    onForget: () -> Unit,
) {
    var showingDialog by remember(trace.corrected) { mutableStateOf(false) }
    if (showingDialog) {
        FixDialog(
            artist = artist,
            title = title,
            onDismiss = { showingDialog = false },
            onRemember = { fixedArtist, fixedTitle ->
                onCorrect(fixedArtist, fixedTitle)
                showingDialog = false
            },
        )
    }
    // The row is the field itself: the label in the table's label column, the action where a value
    // would be, so it reads as one more thing about the scrobble rather than a call to action.
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { if (trace.corrected) onForget() else showingDialog = true }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Manual edit",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.42f),
        )
        Text(
            if (trace.corrected) "Undo" else "Fix it",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(0.58f),
        )
    }
}

@Composable
private fun FixDialog(
    artist: String,
    title: String,
    onDismiss: () -> Unit,
    onRemember: (String, String) -> Unit,
) {
    var typedArtist by remember(artist) { mutableStateOf(artist) }
    var typedTitle by remember(title) { mutableStateOf(title) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Fix the scrobble") },
        text = {
            Column {
                Text(
                    "What this track should be scrobbled as. Your answer is remembered for this track and never expires.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Field("Artist", typedArtist) { typedArtist = it }
                Spacer(Modifier.height(8.dp))
                Field("Title", typedTitle) { typedTitle = it }
            }
        },
        confirmButton = {
            TextButton(
                enabled = typedArtist.isNotBlank() && typedTitle.isNotBlank(),
                onClick = { onRemember(typedArtist.trim(), typedTitle.trim()) },
            ) { Text("Remember") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodySmall,
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * The one honest sentence about what will actually happen to this reading. It sits with the reading
 * rather than at the bottom of the sheet, so it is read before the steps are trusted.
 */
private fun statusOf(preview: ScrobblePreview): String? = when {
    preview.trace?.corrected == true ->
        "Your correction is remembered — this is what will be scrobbled."
    !preview.connected -> "No service connected — this is the reading that would be sent."
    !preview.smart -> "Sent as uploaded — smart scrobbling is off."
    preview.pending -> "MusicBrainz settles this when it is scrobbled — the sheet cannot wait for it."
    else -> null
}

/** The word for a calibrated confidence; the number beside it says how much to trust the word. */
private fun confidenceWord(value: Double): String = when {
    value >= 0.9 -> "sure"
    value >= 0.75 -> "likely"
    value >= 0.5 -> "maybe"
    else -> "guessing"
}

/** The version this audio is, and who made it — the part that stays in the title. */
private fun versionValue(version: String, artists: List<String>): String =
    if (artists.isEmpty()) version else "$version · ${artists.joinToString(" & ")}"

/** `Artist` for one credit, `Artists (3)` when the row holds a list — the label carries the count. */
private fun artistsLabel(artist: String): String {
    val count = artist.split(CREDITS).count { it.isNotBlank() }
    return if (count > 1) "Artists ($count)" else "Artist"
}

/**
 * The version row's label, counted the way the artist row's is: a version credit usually names one
 * maker, and when it names several ("A & B Edit") the label says how many rather than leaving
 * the reader to count the names in the value.
 */
private fun versionLabel(artists: List<String>): String {
    val count = artists.count { it.isNotBlank() }
    return if (count > 1) "Version artists ($count)" else "Version"
}

/** A decision is written for a log ("dash: …"); on the rail it starts like a sentence. */
private fun sentence(text: String): String =
    text.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }

/** Where the rail and its nodes sit, so the drawn line and the composed marks agree. */
private val RAIL_X = 7.dp
private val NODE_TOP = 5.dp
private val NODE_COLUMN = 14.dp
private val MARK_SIZE = 10.dp
private val NODE_BOTTOM = NODE_TOP + MARK_SIZE
private val ROW_GAP = 12.dp

/** The live wave's height: as tall as a node row, so the rail keeps its rhythm while it flows. */
private val WAVE_HEIGHT = 26.dp

/** The graph's fixed furniture: bar, number column, and the axis they share. */
private val BAR_WIDTH = 92.dp
private val BAR_HEIGHT = 9.dp
private val WEIGHT_COLUMN = 44.dp
private val AXIS_FROM_RIGHT = WEIGHT_COLUMN + 8.dp + (BAR_WIDTH / 2)
private const val CHART_ROWS = 8

/** How a credit list is cut when counting acts: the separators an uploader actually types. */
private val CREDITS = Regex(
    "\\s+(?:x|×|&|\\+|/)\\s+|\\s+(?:ft|feat|featuring)\\.?\\s+",
    RegexOption.IGNORE_CASE,
)
