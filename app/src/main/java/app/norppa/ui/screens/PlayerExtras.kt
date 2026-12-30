package app.norppa.ui.screens

import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.ui.semantics.contentDescription
import kotlinx.coroutines.flow.asStateFlow
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.LongState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.util.lerp
import kotlin.math.abs
import android.text.format.DateFormat
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.BlockedArtists
import app.norppa.data.Chapter
import app.norppa.data.SettingsStore
import app.norppa.data.lyrics.Lyrics
import app.norppa.data.lyrics.LyricsRepository
import app.norppa.data.model.Comment
import app.norppa.data.model.Track
import app.norppa.data.repo.CommentBubble
import app.norppa.data.repo.CommentRepository
import app.norppa.data.repo.bubblesOf
import app.norppa.data.scrobble.RecordingResolver
import app.norppa.data.tracklistOf
import app.norppa.playback.PlaybackConnection
import app.norppa.playback.SleepOptions
import app.norppa.playback.SleepPlan
import app.norppa.playback.SleepTimer
import app.norppa.ui.components.Artwork
import app.norppa.ui.components.ChoiceChips
import app.norppa.ui.components.Haptic
import app.norppa.ui.components.fadedEdges
import app.norppa.ui.components.formatDuration
import app.norppa.ui.components.rememberHaptics
import app.norppa.ui.theme.Dimens
import app.norppa.ui.theme.Motion
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Date
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest

/** Something found for one track, so that it is never shown with another. */
data class ForTrack<T>(val trackId: Long, val value: T)

internal data class LyricsKey(val id: Long, val artist: String, val title: String, val durationMs: Long, val album: String?)

@OptIn(ExperimentalCoroutinesApi::class)
internal fun lyricsRequests(
    tracks: Flow<Track?>, open: Flow<Boolean>, wanted: Flow<Boolean?>, changes: Flow<Unit>,
    resolve: suspend (Track) -> LyricsKey,
) = combine(tracks, open, wanted, changes) { track, visible, words, _ ->
    if (track == null || !visible || words == null) null else track to words
}.mapLatest { request -> request?.let { (track, words) -> resolve(track) to words } }.distinctUntilChanged()

/** What the player shows about a track beyond the track: its words, its comments, its chapters. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PlayerExtrasViewModel @Inject constructor(
    playback: PlaybackConnection,
    private val settings: SettingsStore,
    private val lyricsRepository: LyricsRepository,
    private val comments: CommentRepository,
    private val recordings: RecordingResolver,
    private val blocked: BlockedArtists,
    private val sleep: SleepTimer,
) : ViewModel() {

    private val open = MutableStateFlow(false)

    /** The player stays composed behind the bar; only an open one is worth a request. */
    fun setOpen(open: Boolean) {
        this.open.value = open
    }

    private val track = playback.state.map { it.current }.distinctUntilChangedBy { it?.id }

    /** Asks once the player is open and the track has stayed for a moment. An answer outlives closing it. */
    private fun <T> whileOpen(wanted: StateFlow<Boolean>, find: suspend (Track) -> T?): StateFlow<ForTrack<T>?> {
        var last: ForTrack<T>? = null
        return combine(track, open, wanted) { track, open, on -> Triple(track, open, on) }
            .transformLatest { (track, open, on) ->
                val known = last?.takeIf { on && it.trackId == track?.id }
                emit(known)
                if (known != null || !open || !on || track == null) return@transformLatest
                delay(SETTLED_MS)
                last = find(track)?.let { ForTrack(track.id, it) }
                emit(last)
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    }

    /** Whether lyrics are wanted word by word. The page itself can change it. */
    val wordLyrics: StateFlow<Boolean> = settings.wordLyrics
    fun setWordLyrics(byWord: Boolean) = settings.setWordLyrics(byWord)

    private val lyricsWanted = combine(settings.lyrics, settings.wordLyrics) { on, byWord -> if (on) byWord else null }
    private val _wordsMissing = MutableStateFlow(false)

    /** Timed words were asked for and are not there, so what is shown is timed by line. */
    val wordsMissing: StateFlow<Boolean> = _wordsMissing.asStateFlow()

    /** The track whose search for lyrics is over. Until it is the current one, there may still be some. */
    private val _lyricsSettled = MutableStateFlow<Long?>(null)
    val lyricsSettled: StateFlow<Long?> = _lyricsSettled.asStateFlow()
    val lyricsOn: StateFlow<Boolean> = settings.lyrics

    private class Kept(val key: LyricsKey, val lyrics: ForTrack<Lyrics>, val byWord: Boolean)
    private var kept: Kept? = null

    val lyrics: StateFlow<ForTrack<Lyrics>?> = lyricsRequests(track, open, lyricsWanted, recordings.changes) { track ->
        if (kept?.key?.id != track.id) delay(SETTLED_MS)
        val names = recordings.preview(track)
        LyricsKey(track.id, names?.artist ?: track.artist, names?.title ?: track.title,
            track.full_duration ?: track.duration, track.publisher_metadata?.album_title)
    }.transformLatest { request ->
        _wordsMissing.value = false
        _lyricsSettled.value = null
        if (request == null) return@transformLatest emit(null)
        val (key, byWord) = request
        val known = kept?.takeIf { it.key == key }
        emit(known?.lyrics)
        if (known?.byWord != byWord || (byWord && !known.lyrics.value.byWord)) {
            val found = lyricsRepository.of(key.id, key.artist, key.title, key.durationMs, key.album, byWord) {
                emit(ForTrack(key.id, it))
            }?.let { ForTrack(key.id, it) }
            if (found != null) kept = Kept(key, found, byWord)
            emit(found ?: known?.lyrics)
        }
        _wordsMissing.value = byWord && kept?.takeIf { it.key == key }?.lyrics?.value?.byWord == false
        _lyricsSettled.value = key.id
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val timedComments: StateFlow<Boolean> = settings.timedComments

    val bubbles: StateFlow<ForTrack<List<CommentBubble>>?> = whileOpen(settings.timedComments) { track ->
        if ((track.comment_count ?: 0L) == 0L) return@whileOpen null
        val first = comments.page(track.id)
        val second = first.cursor?.let { comments.page(track.id, after = it) }
        bubblesOf(first.comments + second?.comments.orEmpty()).takeIf { it.isNotEmpty() }
    }

    val chapters: StateFlow<ForTrack<List<Chapter>>?> = combine(track, settings.tracklists) { track, on ->
        track?.takeIf { on }?.let { ForTrack(it.id, tracklistOf(it.description, it.full_duration ?: it.duration)) }
            ?.takeIf { it.value.isNotEmpty() }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val coverColour: StateFlow<Boolean> = settings.coverColour

    val sleepPlan: StateFlow<SleepPlan?> = sleep.plan
    val sleepOptions: StateFlow<SleepOptions> = sleep.options
    val canShake: Boolean = sleep.canShake
    fun startSleep(options: SleepOptions) = sleep.start(options)
    fun cancelSleep() = sleep.cancel()

    val blockedIds: StateFlow<Set<Long>> = blocked.ids

    suspend fun otherReadings(track: Track): List<Pair<String, String>> = recordings.alternatives(track)

    private companion object {
        /** Skipping through a queue must not ask about every track passed on the way. */
        const val SETTLED_MS = 700L
    }
}

// ---------------------------------------------------------------------------------------------
// Sleep timer
// ---------------------------------------------------------------------------------------------

/** "12 min left", "This track", "3 tracks left" */
internal fun SleepPlan.label(now: Long): String = when {
    timed -> "${((endsAtMs - now) / 60_000f).toInt() + 1} min left"
    tracksLeft == 1 -> "This track"
    else -> "$tracksLeft tracks left"
}

private const val MINUTE_STEP = 5
private const val MOST_MINUTES = 120
private const val MOST_TRACKS = 20

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SleepTimerSheet(
    options: SleepOptions,
    plan: SleepPlan?,
    canShake: Boolean,
    onStart: (SleepOptions) -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) {
    var chosen by remember { mutableStateOf(options) }
    val haptics = rememberHaptics()
    val context = LocalContext.current
    fun choose(next: SleepOptions) {
        if (next != chosen) haptics(Haptic.STEP)
        chosen = next
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp),
        ) {
            Text(
                "Sleep timer",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = Dimens.screenPadding).semantics { heading() },
            )
            ChoiceChips(
                listOf(false, true),
                chosen.byTracks,
                { if (it) "Tracks" else "Minutes" },
                { choose(chosen.copy(byTracks = it)) },
            )
            Column(
                Modifier.fillMaxWidth().padding(horizontal = Dimens.screenPadding, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    when {
                        !chosen.byTracks -> "${chosen.minutes} min"
                        chosen.tracks == 1 -> "This track"
                        else -> "${chosen.tracks} tracks"
                    },
                    style = MaterialTheme.typography.displaySmall,
                )
                if (!chosen.byTracks) Text(
                    "Until " + DateFormat.getTimeFormat(context).format(Date(System.currentTimeMillis() + chosen.minutes * 60_000L)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (chosen.byTracks) {
                    Slider(
                        value = chosen.tracks.toFloat(),
                        onValueChange = { choose(chosen.copy(tracks = it.roundToInt())) },
                        valueRange = 1f..MOST_TRACKS.toFloat(),
                    )
                } else {
                    Slider(
                        value = chosen.minutes.toFloat(),
                        onValueChange = {
                            choose(chosen.copy(minutes = ((it / MINUTE_STEP).roundToInt() * MINUTE_STEP).coerceAtLeast(MINUTE_STEP)))
                        },
                        valueRange = MINUTE_STEP.toFloat()..MOST_MINUTES.toFloat(),
                    )
                }
            }
            SettingSwitch(
                title = "Let the last track finish",
                checked = chosen.finishTrack || chosen.byTracks,
                enabled = !chosen.byTracks,
                onCheckedChange = { chosen = chosen.copy(finishTrack = it) },
            )
            SettingSwitch(
                title = "Fade out",
                description = "Over the last 30 seconds.",
                checked = chosen.fade,
                onCheckedChange = { chosen = chosen.copy(fade = it) },
            )
            if (canShake) {
                SettingSwitch(
                    title = "Shake for more",
                    description = if (chosen.byTracks) "Another track, near the end." else "10 more minutes, near the end.",
                    checked = chosen.shake,
                    onCheckedChange = { chosen = chosen.copy(shake = it) },
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Dimens.screenPadding).padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (plan != null) {
                    OutlinedButton(
                        onClick = {
                            haptics(Haptic.OFF)
                            onCancel()
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f).height(52.dp),
                    ) { Text("Turn off") }
                }
                Button(
                    onClick = {
                        haptics(Haptic.ON)
                        onStart(chosen)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f).height(52.dp),
                ) { Text(if (plan != null) "Start again" else "Start") }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Lyrics
// ---------------------------------------------------------------------------------------------

/** Positions arrive twice a second, and a line that lights up early reads better than a late one. */
private const val AHEAD_MS = 300L

/** How long the words stay where a finger left them. */
private const val HANDS_OFF_MS = 4_000L

@Composable
internal fun LyricsPane(lyrics: Lyrics, positionMs: Long, isPlaying: Boolean, onSeek: (Long) -> Unit, modifier: Modifier = Modifier) {
    val list = rememberLazyListState()
    val time = rememberSongTime(positionMs, running = isPlaying && lyrics.byWord)
    val current by remember(lyrics) {
        // Timed words need no head start.
        derivedStateOf { lyrics.at(time.longValue + if (lyrics.byWord) 0L else AHEAD_MS) }
    }
    var touchedAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(list) {
        list.interactionSource.interactions.collect { if (it is DragInteraction) touchedAt = System.currentTimeMillis() }
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val third = maxHeight / 3
        LaunchedEffect(current, touchedAt) {
            val wait = touchedAt + HANDS_OFF_MS - System.currentTimeMillis()
            if (wait > 0) delay(wait)
            // The line stands a third down, which the padding above the list already allows for.
            val index = current.coerceAtLeast(0)
            val shown = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
            if (shown != null) list.animateScrollBy(shown.offset.toFloat(), Motion.spatial()) else list.scrollToItem(index)
        }
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize().fadedEdges(top = 0.12f, bottom = 0.12f),
            contentPadding = PaddingValues(top = third, bottom = third * 2),
        ) {
            itemsIndexed(lyrics.lines) { index, line ->
                val lit by animateFloatAsState(if (index == current) 1f else 0f, Motion.effects(), label = "Lyric line")
                val ink = MaterialTheme.colorScheme.onSurface
                var layout by remember(line) { mutableStateOf<TextLayoutResult?>(null) }
                Text(
                    line.text.ifEmpty { "♪" },
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = ink.copy(alpha = if (line.words.isEmpty()) lerp(0.36f, 1f, lit) else 0.36f),
                    onTextLayout = { layout = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClickLabel = "Play from here") { onSeek(line.atMs) }
                        .padding(horizontal = 24.dp, vertical = 8.dp)
                        .drawWithContent {
                            drawContent()
                            val text = layout ?: return@drawWithContent
                            if (line.words.isNotEmpty() && lit > 0f) {
                                val sung = if (index < current) line.text.length.toFloat() else line.sung(time.longValue)
                                clipPath(text.sungPath(sung)) { drawText(text, color = ink, alpha = lit) }
                            }
                        },
                )
            }
        }
    }
}

/**
 * The position of the song on every frame. It is only reported twice a second, which is too seldom for
 * words; in between it is counted on, and a report that disagrees a little is approached, not jumped to.
 */
@Composable
private fun rememberSongTime(positionMs: Long, running: Boolean): LongState {
    val time = remember { mutableLongStateOf(positionMs) }
    LaunchedEffect(positionMs, running) {
        val off = time.longValue - positionMs
        if (!running) {
            time.longValue = positionMs
            return@LaunchedEffect
        }
        val catchUp = if (abs(off) < REPORT_MS / 2) off else 0L
        val start = withFrameNanos { it }
        var passed = 0L
        // A song that has stopped reporting is not counted on for long.
        while (passed < REPORT_MS * 3) {
            time.longValue = positionMs + passed + catchUp * (REPORT_MS - passed).coerceAtLeast(0L) / REPORT_MS
            passed = (withFrameNanos { it } - start) / 1_000_000
        }
    }
    return time
}

private const val REPORT_MS = 500L

/** The area of the first [sung] characters, the last of which may be there in part. */
private fun TextLayoutResult.sungPath(sung: Float): Path {
    val length = layoutInput.text.length
    val whole = sung.toInt().coerceIn(0, length)
    val path = getPathForRange(0, whole)
    if (whole < length) {
        val box = getBoundingBox(whole)
        val part = box.width * (sung - whole)
        val rightToLeft = getBidiRunDirection(whole) == ResolvedTextDirection.Rtl
        path.addRect(if (rightToLeft) box.copy(left = box.right - part) else box.copy(right = box.left + part))
    }
    return path
}

/** Where the lyrics come from, at the foot of their page. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun LyricsSource(byWord: Boolean, missing: Boolean, onPick: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val haptics = rememberHaptics()
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
            listOf(false to "LRCLIB", true to "Better Lyrics").forEach { (words, label) ->
                ToggleButton(
                    checked = (byWord && !missing) == words,
                    enabled = !(words && missing),
                    onCheckedChange = {
                        if (byWord != words) {
                            haptics(Haptic.STEP)
                            onPick(words)
                        }
                    },
                    shapes = if (words) ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else ButtonGroupDefaults.connectedLeadingButtonShapes(),
                    colors = ToggleButtonDefaults.colors(
                        containerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        disabledContainerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
                        disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    modifier = Modifier.height(36.dp).semantics {
                        contentDescription = if (words) "$label, word by word" else "$label, line by line"
                    },
                ) { Text(label, style = MaterialTheme.typography.labelMedium) }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Comments and chapters
// ---------------------------------------------------------------------------------------------

/** What somebody wrote at this moment of the track. Takes the room it is given whether or not it speaks. */
@Composable
internal fun CommentBubbleRow(comment: Comment?, onOpen: (Comment) -> Unit, modifier: Modifier = Modifier) {
    AnimatedContent(
        comment,
        modifier = modifier.fillMaxWidth().height(CommentBubbleHeight),
        contentAlignment = Alignment.Center,
        contentKey = { it?.id },
        transitionSpec = { Motion.words() },
        label = "Comment",
    ) { shown ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (shown != null) {
                Surface(
                    onClick = { onOpen(shown) },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ) {
                    Row(
                        Modifier.widthIn(max = 420.dp).padding(start = 4.dp, end = 14.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Artwork(shown.user?.avatar_url, 28.dp, radius = 14.dp)
                        Text(
                            shown.body.orEmpty().trim().replace('\n', ' '),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChaptersSheet(chapters: List<Chapter>, current: Int, onPick: (Chapter) -> Unit, onDismiss: () -> Unit) {
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (current - 2).coerceAtLeast(0))
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text(
            "Tracklist",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = Dimens.screenPadding).padding(bottom = 8.dp).semantics { heading() },
        )
        LazyColumn(state = list, contentPadding = PaddingValues(bottom = 24.dp)) {
            itemsIndexed(chapters) { index, chapter ->
                val now = index == current
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(onClickLabel = "Play from here") { onPick(chapter) }
                        .padding(horizontal = Dimens.screenPadding, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        formatDuration(chapter.startMs),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (now) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(68.dp),
                    )
                    Text(
                        chapter.title,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (now) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        fontWeight = if (now) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

/** The chapter playing, between the two times. Tapping it opens the whole list. */
@Composable
internal fun ChapterLabel(title: String, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    AnimatedContent(title, modifier = modifier, transitionSpec = { Motion.words() }, contentAlignment = Alignment.Center, label = "Chapter") { shown ->
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                shown,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClickLabel = "Open tracklist", onClick = onOpen)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}
