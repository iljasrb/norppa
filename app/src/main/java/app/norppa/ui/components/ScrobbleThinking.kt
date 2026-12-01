package app.norppa.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.norppa.data.scrobble.ScrobbleTrace
import app.norppa.data.scrobble.TraceReading
import app.norppa.data.scrobble.TraceRow
import app.norppa.data.scrobble.TraceStage
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

/**
 * What smart scrobbling decided, and why, drawn as a small pipeline.
 *
 * Three marks say where the answer came from — the seal for what the title itself says, the wave for
 * the work of settling it, the catalogue for MusicBrainz — and the winning evidence is listed under
 * the stage that used it, each row with a bar as long as the weight it carried. Readings that lost are
 * printed too: a wrong artist is easier to accept when the alternative is visible one line below.
 */
@Composable
fun ScrobbleThinking(
    trace: ScrobbleTrace,
    artist: String,
    title: String,
    onCorrect: (String, String) -> Unit,
    onForget: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        PipelineRow(decidedBy = trace.decidedBy, asking = trace.asking)
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Smart scrobble",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            Confidence(trace.confidence)
        }
        trace.version?.let { version ->
            Spacer(Modifier.height(8.dp))
            VersionLine(version = version, artists = trace.versionArtists)
        }
        trace.stages.forEach { stage ->
            Spacer(Modifier.height(12.dp))
            Stage(stage)
        }
        if (trace.rejected.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Rejected(trace.rejected)
        }
        Spacer(Modifier.height(6.dp))
        Correction(trace = trace, artist = artist, title = title, onCorrect = onCorrect, onForget = onForget)
    }
}

/**
 * The last line of the argument: "wrong?".
 *
 * A reading can be wrong in a way no amount of evidence settles — a private edit, a joke credit. The
 * listener is the one who can hear it, so they get the final word: two fields, prefilled with what the
 * scrobble would say, and one button. What they type is remembered against the track and never
 * expires; it is offered back as "undo" rather than hidden, so a mistake is also repairable.
 */
@Composable
private fun Correction(
    trace: ScrobbleTrace,
    artist: String,
    title: String,
    onCorrect: (String, String) -> Unit,
    onForget: () -> Unit,
) {
    var editing by remember(trace.corrected) { mutableStateOf(false) }
    var typedArtist by remember(artist) { mutableStateOf(artist) }
    var typedTitle by remember(title) { mutableStateOf(title) }

    if (!editing) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (trace.corrected) "You named this track." else "Wrong?",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { if (trace.corrected) onForget() else editing = true }) {
                Text(
                    if (trace.corrected) "Undo" else "Fix it",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        return
    }

    Column(Modifier.padding(top = 4.dp)) {
        Field("Artist", typedArtist) { typedArtist = it }
        Spacer(Modifier.height(6.dp))
        Field("Title", typedTitle) { typedTitle = it }
        Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
            TextButton(onClick = {
                editing = false
                typedArtist = artist
                typedTitle = title
            }) {
                Text("Cancel", style = MaterialTheme.typography.labelSmall)
            }
            TextButton(
                enabled = typedArtist.isNotBlank() && typedTitle.isNotBlank(),
                onClick = {
                    onCorrect(typedArtist, typedTitle)
                    editing = false
                },
            ) {
                Text(
                    "Remember",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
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
 * Whose answer this is: the local read, the work of settling it, the catalogue. Written as three
 * names with a wave between them, since "norppa" and "MusicBrainz" are words and the middle one is
 * the thing that moves.
 */
@Composable
private fun PipelineRow(decidedBy: String, asking: Boolean) {
    val inactive = MaterialTheme.colorScheme.outlineVariant
    val active = MaterialTheme.colorScheme.primary
    val line = MaterialTheme.colorScheme.outlineVariant

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "norppa",
            style = MaterialTheme.typography.labelSmall,
            // The listener's own answer is still norppa's answer — just typed by hand.
            color = if (decidedBy == ScrobbleTrace.TRACE_SEAL ||
                decidedBy == ScrobbleTrace.TRACE_LISTENER
            ) active else inactive,
        )
        Connector(line)
        WaveMark(if (asking) active else line, active = asking)
        Connector(line)
        Text(
            "MusicBrainz",
            style = MaterialTheme.typography.labelSmall,
            color = if (decidedBy == ScrobbleTrace.TRACE_BRAINZ) active else inactive,
        )
    }
}

@Composable
private fun Connector(color: Color) {
    Canvas(Modifier.width(24.dp).height(1.dp)) {
        drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = size.height)
    }
}

/** A wave that breathes while the answer is still being worked out. */
@Composable
private fun WaveMark(color: Color, active: Boolean) {
    val phase = if (!active) 0f else {
        val transition = rememberInfiniteTransition(label = "wave")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = (2 * Math.PI).toFloat(),
            animationSpec = infiniteRepeatable(tween(durationMillis = 2600), RepeatMode.Restart),
            label = "phase",
        ).value
    }
    Canvas(Modifier.size(18.dp)) {
        val path = Path()
        val middle = size.height / 2
        val amplitude = size.height * 0.22f
        val steps = 40
        for (step in 0..steps) {
            val x = size.width * step / steps
            val y = middle + amplitude * sin(step / steps.toFloat() * 3f * Math.PI.toFloat() + phase)
            if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(width = size.minDimension * 0.09f, cap = StrokeCap.Round))
    }
}

@Composable
private fun Confidence(value: Double) {
    val label = when {
        value >= 0.9 -> "sure"
        value >= 0.75 -> "likely"
        value >= 0.5 -> "maybe"
        else -> "guessing"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .width(54.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(value.toFloat().coerceIn(0.02f, 1f))
                    .height(3.dp)
                    .background(
                        if (value >= 0.75) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.tertiary,
                    ),
            )
        }
        Spacer(Modifier.width(6.dp))
        Text(
            "$label ${(value * 100).toInt()}%",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The version this audio is, and who made it — the part that stays in the title. */
@Composable
private fun VersionLine(version: String, artists: List<String>) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(5.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(MaterialTheme.colorScheme.tertiary),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            buildString {
                append(version)
                if (artists.isNotEmpty()) {
                    append(" · ")
                    append(artists.joinToString(" & "))
                }
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.width(6.dp))
        Text(
            if (artists.isEmpty()) "stays in the title" else "in the title, not the artist",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Stage(stage: TraceStage) {
    val mark = if (stage.stage == ScrobbleTrace.TRACE_BRAINZ) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.secondary
    }
    Row(Modifier.fillMaxWidth()) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(18.dp)) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(mark),
            )
            Box(
                Modifier
                    .width(1.dp)
                    .height(if (stage.rows.isEmpty()) 0.dp else (14 + stage.rows.size * 22).dp)
                    .background(MaterialTheme.colorScheme.outlineVariant),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                stage.headline,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            stage.rows.forEach { row -> EvidenceRow(row) }
        }
    }
}

@Composable
private fun EvidenceRow(row: TraceRow) {
    val positive = row.weight >= 0
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            row.label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        EvidenceBar(row.weight, positive)
        Spacer(Modifier.width(6.dp))
        Text(
            "%+.2f".format(row.weight),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = if (positive) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
        )
    }
}

/** A bar as long as the weight it carried, so the argument is visible at a glance. */
@Composable
private fun EvidenceBar(weight: Double, positive: Boolean) {
    val width = (44 * (abs(weight) / WEIGHT_SCALE)).coerceIn(2.0, 44.0).dp
    Box(
        Modifier
            .width(44.dp)
            .height(4.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Box(
            Modifier
                .width(width)
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(
                    if (positive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                ),
        )
    }
}

@Composable
private fun Rejected(readings: List<TraceReading>) {
    Text(
        "Also considered",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    readings.forEach { reading ->
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "'${reading.artist}' as the act",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                "%+.2f".format(reading.score),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.outline,
            )
        }
    }
}

/** The largest weight the bars are scaled against: one full bar is a decisive piece of evidence. */
private const val WEIGHT_SCALE = 2.8

/** Kept for the layout maths above; the bar never grows past its track. */
private fun clampWidth(value: Double): Double = max(2.0, value)
