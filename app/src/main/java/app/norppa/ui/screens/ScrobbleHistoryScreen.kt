package app.norppa.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.norppa.data.local.NorppaDb
import app.norppa.data.local.ScrobbleLogRow
import app.norppa.data.repo.MusicRepository
import app.norppa.data.scrobble.ScrobbleOutbox
import app.norppa.data.scrobble.ScrobbleService
import app.norppa.data.scrobble.ScrobbleStatus
import app.norppa.data.scrobble.ScrobbleTrack
import app.norppa.data.scrobble.Scrobbler
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.components.Artwork
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.PageHeader
import app.norppa.ui.components.TrackListSkeleton
import app.norppa.ui.components.ageAt
import app.norppa.ui.components.countLabel
import app.norppa.ui.theme.Dimens
import app.norppa.ui.theme.itemMotion
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/** One play, however many services it went to. */
data class ScrobbledPlay(
    val trackId: Long,
    val startedAt: Long,
    val artist: String,
    val title: String,
    val artworkUrl: String?,
    val deliveries: List<Delivery>,
) {
    data class Delivery(val service: String, val status: ScrobbleStatus, val note: String)

    val waiting: Boolean get() = deliveries.any { it.status == ScrobbleStatus.WAITING }
    val rejected: Boolean
        get() = deliveries.any { it.status == ScrobbleStatus.REFUSED || it.status == ScrobbleStatus.IGNORED }

    /** "Last.fm sent · ListenBrainz waiting: no connection" */
    val summary: String
        get() = deliveries.joinToString("  ·  ") { delivery ->
            val status = when (delivery.status) {
                ScrobbleStatus.SENT -> "sent"
                ScrobbleStatus.WAITING -> "waiting"
                ScrobbleStatus.IGNORED, ScrobbleStatus.REFUSED -> "refused"
            }
            val why = delivery.note.takeIf { it.isNotBlank() && delivery.status != ScrobbleStatus.SENT }
            "${delivery.service} $status" + (why?.let { ": ${it.replaceFirstChar(Char::lowercase)}" } ?: "")
        }
}

@HiltViewModel
class ScrobbleHistoryViewModel @Inject constructor(
    private val outbox: ScrobbleOutbox,
    private val scrobbler: Scrobbler,
    private val db: NorppaDb,
    private val music: MusicRepository,
    private val json: Json,
) : ViewModel() {

    /** Null until the first read. */
    val plays: StateFlow<List<ScrobbledPlay>?> = outbox.log(LIMIT)
        .map { rows ->
            rows.groupBy { it.entry.trackId to it.entry.startedAt }.values.map(::playOf)
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun playOf(rows: List<ScrobbleLogRow>): ScrobbledPlay {
        val first = rows.first()
        // The payload holds the whole credit; the row's artist is what its service was given.
        val sent = runCatching { json.decodeFromString(ScrobbleTrack.serializer(), first.entry.payload) }.getOrNull()
        return ScrobbledPlay(
            trackId = first.entry.trackId,
            startedAt = first.entry.startedAt,
            artist = sent?.artist ?: first.entry.artist,
            title = first.entry.title,
            artworkUrl = first.artworkUrl,
            deliveries = rows.map { row ->
                ScrobbledPlay.Delivery(
                    service = ScrobbleService.valueOf(row.entry.service).label,
                    status = ScrobbleStatus.valueOf(row.entry.status),
                    note = row.entry.note,
                )
            },
        )
    }

    fun sendNow() = outbox.retryNow()

    fun correct(play: ScrobbledPlay, artist: String, title: String) {
        viewModelScope.launch {
            val track = db.track(play.trackId)?.let(music::decodeCached) ?: return@launch
            scrobbler.correct(track, artist, title)
        }
    }

    private companion object {
        const val LIMIT = 300
    }
}

/** What was scrobbled lately and how each service answered. Tapping one corrects the track. */
@Composable
fun ScrobbleHistoryScreen(
    onBack: () -> Unit,
    viewModel: ScrobbleHistoryViewModel = hiltViewModel(),
) {
    val loaded by viewModel.plays.collectAsStateWithLifecycle()
    val plays = loaded
    val waiting = plays.orEmpty().count { it.waiting }
    var fixing by remember { mutableStateOf<ScrobbledPlay?>(null) }

    fixing?.let { play ->
        FixDialog(
            artist = play.artist,
            title = play.title,
            note = if (play.waiting) "Used for this scrobble and every later one of this track."
            else "Used from the next play on. Scrobbles already sent stay as they are.",
            onDismiss = { fixing = null },
            onSave = { artist, title ->
                viewModel.correct(play, artist, title)
                fixing = null
            },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(bottom = LocalBottomInset.current + 24.dp),
    ) {
        item(key = "header") {
            PageHeader(
                title = "Scrobble history",
                subtitle = if (waiting > 0) "${countLabel(waiting, "play")} waiting to be sent" else null,
                onBack = onBack,
            ) {
                if (waiting > 0) TextButton(onClick = viewModel::sendNow) { Text("Send now") }
            }
        }
        when {
            plays == null -> item { TrackListSkeleton() }
            plays.isEmpty() -> item { EmptyState("Nothing scrobbled yet") }
            else -> items(plays, key = { "${it.trackId}:${it.startedAt}" }) { play ->
                PlayRow(play, itemMotion()) { fixing = play }
            }
        }
    }
}

@Composable
private fun PlayRow(play: ScrobbledPlay, modifier: Modifier, onClick: () -> Unit) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "Correct artist or title", onClick = onClick)
            .heightIn(min = Dimens.listRowHeight)
            .padding(horizontal = Dimens.screenPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Artwork(play.artworkUrl, Dimens.thumbnail, radius = Dimens.thumbnailRadius)
        Column(Modifier.weight(1f)) {
            Text(play.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                play.artist,
                style = MaterialTheme.typography.bodyMedium,
                color = quiet,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                play.summary,
                style = MaterialTheme.typography.bodySmall,
                color = when {
                    play.rejected -> MaterialTheme.colorScheme.error
                    play.waiting -> MaterialTheme.colorScheme.primary
                    else -> quiet
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(ageAt(play.startedAt * 1000), style = MaterialTheme.typography.bodySmall, color = quiet)
    }
}
