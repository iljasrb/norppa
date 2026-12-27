package app.norppa.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.norppa.data.stats.Recap
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

val RecapWidth = 328.dp
private val Inset = 20.dp
private val Large = 188.dp
private val CollageGap = 6.dp

fun recapTitle(recap: Recap): String = recap.month.format(DateTimeFormatter.ofPattern("LLLL yyyy"))
    .replaceFirstChar { it.titlecase(Locale.getDefault()) }

/** A month as a card: its covers, what was played most, and the days it was played on. */
@Composable
fun RecapContent(recap: Recap, weekStart: DayOfWeek, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val ink = colors.onPrimaryContainer
    Column(
        modifier.width(RecapWidth).background(colors.primaryContainer).padding(Inset),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            recapTitle(recap),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(end = 48.dp),
        )
        RecapCovers(remember(recap) { recap.topTracks.map { it.item.artworkUrl }.distinct() })
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            TopFive("Tracks", recap.topTracks.map { it.item.title }, Modifier.weight(1f))
            TopFive("Artists", recap.topArtists.map { it.item.artist }, Modifier.weight(1f))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            MonthGrid(recap, weekStart)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Figure(formatListened(recap.listenedMs), "listened")
                Figure(recap.plays.toString(), if (recap.plays == 1) "play" else "plays")
                recap.newArtists?.takeIf { it > 0 }?.let { Figure(it.toString(), if (it == 1) "new artist" else "new artists") }
            }
        }
        Text("norppa", style = MaterialTheme.typography.labelMedium, color = ink.copy(alpha = 0.7f))
    }
}

/** The most played large, and the others in a column beside it. */
@Composable
private fun RecapCovers(covers: List<String?>) {
    val small = (Large - CollageGap) / 2
    val rest = covers.drop(1).take(2)
    Row(horizontalArrangement = Arrangement.spacedBy(CollageGap)) {
        Artwork(covers.firstOrNull(), if (rest.isEmpty()) RecapWidth - Inset * 2 else Large, radius = 20.dp)
        if (rest.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(CollageGap)) {
                rest.forEach { Artwork(it, small, radius = 14.dp) }
            }
        }
    }
}

@Composable
private fun TopFive(title: String, names: List<String>, modifier: Modifier) {
    val ink = MaterialTheme.colorScheme.onPrimaryContainer
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = ink.copy(alpha = 0.7f))
        names.forEachIndexed { index, name ->
            Row {
                Text(
                    "${index + 1}",
                    style = MaterialTheme.typography.bodySmall,
                    color = ink.copy(alpha = 0.7f),
                    modifier = Modifier.width(14.dp),
                )
                Text(
                    name,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (index == 0) FontWeight.Bold else FontWeight.Medium,
                    color = ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun Figure(value: String, label: String) {
    val ink = MaterialTheme.colorScheme.onPrimaryContainer
    Column {
        Text(value, style = MaterialTheme.typography.titleMedium, color = ink, maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelSmall, color = ink.copy(alpha = 0.7f), maxLines = 1)
    }
}

/** A square a day, in weeks, the darker the more was played. */
@Composable
private fun MonthGrid(recap: Recap, weekStart: DayOfWeek) {
    val ink = MaterialTheme.colorScheme.onPrimaryContainer
    val lead = remember(recap, weekStart) {
        Math.floorMod(LocalDate.of(recap.month.year, recap.month.month, 1).dayOfWeek.value - weekStart.value, 7)
    }
    val most = recap.days.maxOrNull()?.coerceAtLeast(1) ?: 1
    val weeks = (lead + recap.days.size + 6) / 7
    val cell = 17.dp
    val gap = 4.dp
    val paper = MaterialTheme.colorScheme.primaryContainer
    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
        repeat(weeks) { week ->
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                repeat(7) { weekday ->
                    val day = week * 7 + weekday - lead
                    val plays = recap.days.getOrNull(day)
                    if (plays == null) {
                        Spacer(Modifier.size(cell))
                    } else {
                        val alpha = if (plays == 0) 0.1f else 0.3f + 0.6f * plays / most
                        val fill = ink.copy(alpha = alpha).compositeOver(paper)
                        Box(Modifier.size(cell).background(fill, RoundedCornerShape(5.dp)), Alignment.Center) {
                            Text(
                                (day + 1).toString(), fontSize = 10.sp, lineHeight = 12.sp,
                                color = if (fill.luminance() > 0.18f) androidx.compose.ui.graphics.Color.Black
                                    else androidx.compose.ui.graphics.Color.White,
                            )
                        }
                    }
                }
            }
        }
    }
}
