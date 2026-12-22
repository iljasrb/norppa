package app.norppa.ui.screens

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.data.remote.attempt
import app.norppa.data.stats.Activity
import app.norppa.data.stats.Bar
import app.norppa.data.stats.Recap
import app.norppa.data.stats.Records
import app.norppa.data.stats.StatsRange
import app.norppa.data.stats.Tag
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.LocalPlayback
import app.norppa.ui.components.Artwork
import app.norppa.ui.components.BarChart
import app.norppa.ui.components.ChartBar
import app.norppa.ui.components.ChoiceChips
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.LocalTrackMenu
import app.norppa.ui.components.PageHeader
import app.norppa.ui.components.SectionHeader
import app.norppa.ui.components.TrackListSkeleton
import app.norppa.ui.components.countLabel
import app.norppa.ui.components.formatListened
import app.norppa.ui.theme.Dimens
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** "about" when part of it was never measured. */
fun listenedLabel(ms: Long, estimated: Boolean): String =
    if (estimated && ms >= 60_000) "about ${formatListened(ms)}" else formatListened(ms)

private val CardGap = 16.dp

@Composable
fun StatsScreen(onBack: () -> Unit, viewModel: StatsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val openMenu = LocalTrackMenu.current
    val bottom = LocalBottomInset.current
    val activity = state.activity

    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(bottom = bottom + 24.dp),
        verticalArrangement = Arrangement.spacedBy(CardGap),
    ) {
        item { PageHeader("Your listening", onBack, subtitle = "From the history on this device") }
        if (state.loading || activity == null) {
            item { TrackListSkeleton() }
            return@LazyColumn
        }
        item { ChoiceChips(StatsRange.entries, state.range, { it.label }, viewModel::setRange) }
        item {
            Tiles {
                StatTile(formatListened(activity.listenedMs), if (activity.estimated) "Listened, about" else "Listened")
                StatTile(activity.plays.toString(), if (activity.plays == 1) "Play" else "Plays")
            }
        }
        if (activity.plays == 0) {
            item { EmptyState("Nothing played in this time") }
        } else {
            item { ActivityCard(activity) }
            item {
                TopList("Top tracks", state.topTracks.size, state.range) { index ->
                    val (track, plays) = state.topTracks[index]
                    RankRow(
                        rank = index + 1,
                        artwork = track.artwork_url,
                        title = track.title,
                        subtitle = track.artist,
                        plays = plays,
                        onLongClick = { openMenu(track) },
                        onClick = { actions.play(state.topTracks.map { it.item }, index, false) },
                    )
                }
            }
            item {
                TopList("Top artists", state.topArtists.size, state.range) { index ->
                    val (artist, plays) = state.topArtists[index]
                    RankRow(
                        rank = index + 1,
                        artwork = artist.avatar_url,
                        round = true,
                        icon = Icons.Filled.Person,
                        title = artist.username,
                        plays = plays,
                        onClick = { actions.openArtist(artist.id) },
                    )
                }
            }
            item {
                TopList("Top genres", state.topGenres.size, state.range) { index ->
                    val (genre, plays) = state.topGenres[index]
                    RankRow(rank = index + 1, title = genre, plays = plays, onClick = { actions.openTag(genre) })
                }
            }
        }
        state.records?.takeIf { it.longestStreak > 0 }?.let { records ->
            item { RecordTiles(records) }
        }
        if (state.recaps.isNotEmpty()) {
            item { SectionHeader("Monthly recap") }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = Dimens.screenPadding),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.cardGap),
                ) { items(state.recaps, key = { it.month.toString() }) { RecapCard(it) } }
            }
        }
        if (state.tags.isNotEmpty()) {
            item { SectionHeader("Your tags", subtitle = "From what you liked and played") }
            item { TagCloud(state.tags, actions.openTag) }
        }
    }
}

@Composable
private fun StatsCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.screenPadding),
    ) { Column(Modifier.padding(vertical = 16.dp), content = content) }
}

private fun Bar.name(months: Boolean): String =
    from.format(DateTimeFormatter.ofPattern(if (months) "MMMM yyyy" else "EEE d MMM"))

@Composable
private fun ActivityCard(activity: Activity) {
    val bars = remember(activity) {
        val locale = Locale.getDefault()
        activity.bars.map { bar ->
            val axis = when {
                activity.barsAreMonths -> bar.from.month.getDisplayName(TextStyle.NARROW_STANDALONE, locale)
                activity.bars.size <= 7 -> bar.from.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
                bar.from.dayOfMonth == 1 || bar.from.dayOfMonth % 7 == 1 -> bar.from.dayOfMonth.toString()
                else -> null
            }
            ChartBar(bar.plays, bar.name(activity.barsAreMonths), axis)
        }
    }
    val hours = remember(activity) {
        activity.hours.mapIndexed { hour, plays ->
            ChartBar(plays, "%02d:00".format(hour), if (hour % 6 == 0) "%02d".format(hour) else null)
        }
    }
    StatsCard {
        BarChart(
            if (activity.barsAreMonths) "Plays per month" else "Plays per day",
            bars,
            Modifier.padding(horizontal = 16.dp),
        )
        BarChart("Time of day", hours, Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp))
    }
}

private const val SHORT_LIST = 5

/** Five of them, and the rest on request. */
@Composable
private fun TopList(title: String, size: Int, range: StatsRange, row: @Composable (Int) -> Unit) {
    if (size == 0) return
    var whole by rememberSaveable(range) { mutableStateOf(false) }
    StatsCard {
        Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp))
        repeat(if (whole) size else minOf(size, SHORT_LIST)) { row(it) }
        if (size > SHORT_LIST) {
            TextButton(onClick = { whole = !whole }, modifier = Modifier.padding(start = 4.dp)) {
                Text(if (whole) "Show less" else "Show more")
            }
        }
    }
}

@Composable
private fun RankRow(
    rank: Int,
    title: String,
    plays: Int,
    onClick: () -> Unit,
    subtitle: String? = null,
    artwork: String? = null,
    round: Boolean = false,
    /** What stands in for a missing picture; without one, a row that has no picture shows none. */
    icon: ImageVector? = if (artwork != null) Icons.Filled.Album else null,
    onLongClick: (() -> Unit)? = null,
) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(rank.toString(), style = MaterialTheme.typography.labelLarge, color = quiet, modifier = Modifier.width(20.dp))
        if (icon != null || subtitle != null) {
            Artwork(artwork, 44.dp, radius = if (round) 22.dp else 10.dp, icon = icon ?: Icons.Filled.Album)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(countLabel(plays, "play"), style = MaterialTheme.typography.bodySmall, color = quiet)
    }
}

/** Two tiles of the same height, side by side. */
@Composable
private fun Tiles(content: @Composable TileScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Max).padding(horizontal = Dimens.screenPadding),
        horizontalArrangement = Arrangement.spacedBy(Dimens.cardGap),
    ) { TileScope { Modifier.weight(1f).fillMaxHeight() }.content() }
}

private class TileScope(val share: () -> Modifier)

@Composable
private fun TileScope.StatTile(value: String, label: String, detail: String? = null) {
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = share().semantics(mergeDescendants = true) {},
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail != null) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun RecordTiles(records: Records) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.cardGap)) {
        SectionHeader("Records")
        Tiles {
            StatTile(countLabel(records.currentStreak, "day"), "Current streak")
            StatTile(countLabel(records.longestStreak, "day"), "Longest streak")
        }
        Tiles {
            records.biggestDay?.let { StatTile(countLabel(it.plays, "play"), "Biggest day", it.name(months = false)) }
            records.mostRepeated?.let { StatTile(countLabel(it.plays, "play"), "Most repeated", it.item.title) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagCloud(tags: List<Tag>, onOpen: (String) -> Unit) {
    val most = tags.maxOf { it.tracks }
    val least = tags.minOf { it.tracks }
    val colors = MaterialTheme.colorScheme
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = Dimens.screenPadding - 8.dp),
        horizontalArrangement = Arrangement.Center,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        // By name rather than by size, which the size already says.
        tags.sortedBy { it.key }.forEach { tag ->
            val weight = if (most == least) 0.5f else (tag.tracks - least).toFloat() / (most - least)
            Text(
                tag.name,
                fontSize = (14 + 18 * kotlin.math.sqrt(weight)).sp,
                fontWeight = if (weight > 0.4f) FontWeight.SemiBold else FontWeight.Normal,
                color = if (weight > 0.15f) colors.primary else colors.onSurfaceVariant,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { onOpen(tag.name) }
                    .semantics { contentDescription = "${tag.name}, ${countLabel(tag.tracks, "track")}" }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun RecapCard(recap: Recap) {
    val context = LocalContext.current
    val playback = LocalPlayback.current
    val scope = rememberCoroutineScope()
    val picture = rememberGraphicsLayer()
    val colors = MaterialTheme.colorScheme
    val title = recap.month.format(DateTimeFormatter.ofPattern("LLLL yyyy"))
        .replaceFirstChar { it.titlecase(Locale.getDefault()) }
    val now = LocalDate.now()
    val soFar = recap.month.year == now.year && recap.month.month == now.month
    Box {
        Column(
            Modifier
                .width(300.dp)
                .drawWithContent {
                    picture.record { this@drawWithContent.drawContent() }
                    drawLayer(picture)
                }
                .clip(MaterialTheme.shapes.extraLarge)
                .background(colors.primaryContainer)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(Modifier.padding(end = 48.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, color = colors.onPrimaryContainer)
                Text(
                    if (soFar) "So far, on norppa" else "On norppa",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onPrimaryContainer.copy(alpha = 0.7f),
                )
            }
            RecapLine("Top track", recap.topTrack.item.title, recap.topTrack.item.artist)
            RecapLine("Top artist", recap.topArtist.item, countLabel(recap.topArtist.plays, "play"))
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                RecapLine("Listened", formatListened(recap.listenedMs))
                RecapLine("Plays", recap.plays.toString())
                recap.newArtists?.let { RecapLine("New artists", it.toString()) }
            }
        }
        // Over the card and not in it, so that it is not in the picture either.
        FilledTonalIconButton(
            onClick = {
                scope.launch {
                    val shared = attempt {
                        shareImage(context, picture.toImageBitmap().asAndroidBitmap(), "recap-${recap.month}.png")
                    }
                    if (shared == null) playback.showMessage("Could not make the picture")
                }
            },
            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
        ) { Icon(Icons.Filled.Share, contentDescription = "Share $title") }
    }
}

@Composable
private fun RecapLine(label: String, value: String, detail: String? = null) {
    val ink = MaterialTheme.colorScheme.onPrimaryContainer
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = ink.copy(alpha = 0.7f))
        Text(value, style = MaterialTheme.typography.titleMedium, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (detail != null) {
            Text(detail, style = MaterialTheme.typography.bodySmall, color = ink.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private suspend fun shareImage(context: Context, image: Bitmap, name: String) {
    val uri = withContext(Dispatchers.IO) {
        val folder = File(context.cacheDir, "shared").apply { mkdirs() }
        val file = File(folder, name)
        file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        FileProvider.getUriForFile(context, "${context.packageName}.shared", file)
    }
    val send = Intent(Intent.ACTION_SEND)
        .setType("image/png")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // The chooser previews the picture, and needs the same permission for it.
    send.clipData = android.content.ClipData.newRawUri(null, uri)
    context.startActivity(Intent.createChooser(send, null))
}
