package app.norppa.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.local.NorppaDb
import app.norppa.data.local.PlayRow
import app.norppa.data.model.Track
import app.norppa.data.model.User
import app.norppa.data.repo.MusicRepository
import app.norppa.data.stats.Activity
import app.norppa.data.stats.ListeningStats
import app.norppa.data.stats.Ranked
import app.norppa.data.stats.Recap
import app.norppa.data.stats.Records
import app.norppa.data.stats.StatsRange
import app.norppa.data.stats.Tag
import app.norppa.data.stats.ranked
import app.norppa.data.stats.tagCloud
import app.norppa.data.stats.tagKey
import app.norppa.data.stats.tasteOf
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.WeekFields
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

/** The plays as this phone's calendar sees them. */
fun listeningStats(plays: List<PlayRow>): ListeningStats {
    val zone = ZoneId.systemDefault()
    return ListeningStats(plays, zone, LocalDate.now(zone), WeekFields.of(Locale.getDefault()).firstDayOfWeek)
}

data class StatsUiState(
    val loading: Boolean = true,
    val range: StatsRange = StatsRange.WEEK,
    val activity: Activity? = null,
    val topTracks: List<Ranked<Track>> = emptyList(),
    val topArtists: List<Ranked<User>> = emptyList(),
    val topGenres: List<Ranked<String>> = emptyList(),
    val records: Records? = null,
    val recaps: List<Recap> = emptyList(),
    val tags: List<Tag> = emptyList(),
)

@HiltViewModel
class StatsViewModel @Inject constructor(
    db: NorppaDb,
    private val music: MusicRepository,
) : ViewModel() {

    private val range = MutableStateFlow(StatsRange.WEEK)

    /** Every liked or played track, decoded; the expensive part, so it is only done over for new tracks. */
    private var library: Map<Long, Track> = emptyMap()
    private var liked: Map<Long, Long> = emptyMap()

    val state: StateFlow<StatsUiState> = combine(
        db.plays().distinctUntilChanged().conflate(),
        range,
    ) { plays, range ->
        if (library.isEmpty() || plays.any { it.trackId !in library }) {
            library = db.ownTracks().associate { it.id to music.decodeCached(it) }
                .mapNotNull { (id, track) -> track?.let { id to it } }.toMap()
            liked = db.likedStamps().associate { it.id to it.likedAt }
        }
        val stats = listeningStats(plays)
        val rows = stats.plays(range)
        val heard = stats.plays(StatsRange.ALL).groupingBy { it.trackId }.eachCount()
        val lately = System.currentTimeMillis() - LATELY_MS
        val cloud = tagCloud(library.values.toList()) { track ->
            tasteOf(heard[track.id] ?: 0, track.id in liked, (liked[track.id] ?: 0L) >= lately)
        }
        StatsUiState(
            loading = false,
            range = range,
            activity = stats.activity(range),
            topTracks = rows.ranked { it.trackId }.mapNotNull { top ->
                library[top.item.trackId]?.let { Ranked(it, top.plays) }
            }.take(TOP),
            topArtists = rows.ranked { it.artist }.mapNotNull { top ->
                library[top.item.trackId]?.user?.let { Ranked(it, top.plays) }
            }.take(TOP),
            topGenres = rows.ranked { row -> genreOf(row)?.let(::tagKey) }.mapNotNull { top ->
                genreOf(top.item)?.let { Ranked(it, top.plays) }
            }.take(TOP),
            records = stats.records(),
            recaps = stats.recaps(),
            tags = cloud,
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StatsUiState())

    private fun genreOf(row: PlayRow): String? = library[row.trackId]?.genre?.trim()?.takeIf { it.length > 1 }

    fun setRange(range: StatsRange) {
        this.range.value = range
    }

    private companion object {
        const val TOP = 20
        const val LATELY_MS = 90L * 24 * 60 * 60_000
    }
}
