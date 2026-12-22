package app.norppa.data.stats

import app.norppa.data.local.PlayRow
import app.norppa.data.model.Track
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

enum class StatsRange(val label: String) {
    WEEK("This week"),
    MONTH("This month"),
    YEAR("This year"),
    ALL("All time"),
}

/** One line of a chart: what it is, and how often it was played. */
data class Ranked<T>(val item: T, val plays: Int)

/** One bar: the day it stands for, or the first day of the month it stands for. */
data class Bar(val from: LocalDate, val plays: Int)

data class Activity(
    val plays: Int,
    val listenedMs: Long,
    /** Some of the plays are from before the app measured them, and count with the track's length. */
    val estimated: Boolean,
    val bars: List<Bar>,
    val barsAreMonths: Boolean,
    /** Plays in each hour of the day, from midnight. */
    val hours: List<Int>,
)

data class Records(
    val currentStreak: Int,
    val longestStreak: Int,
    val biggestDay: Bar?,
    val mostRepeated: Ranked<PlayRow>?,
)

data class Recap(
    val month: YearMonth,
    val plays: Int,
    val listenedMs: Long,
    val topArtist: Ranked<String>,
    val topTrack: Ranked<PlayRow>,
    /** Acts that were first heard in this month. Null for the first month on file, where everything is new. */
    val newArtists: Int?,
)

/** A play that lasted long enough to say something: half a minute, or half of a short track. */
val PlayRow.counts: Boolean
    get() = listenedMs < 0 || listenedMs >= if (duration > 0) minOf(30_000L, duration / 2) else 30_000L

private val PlayRow.heardMs: Long get() = if (listenedMs < 0) duration else listenedMs

/** All of it is arithmetic on the plays, so it can be tested without a phone. [plays] are oldest first. */
class ListeningStats(
    plays: List<PlayRow>,
    private val zone: ZoneId,
    private val today: LocalDate,
    private val weekStart: DayOfWeek,
) {
    private class Dated(val row: PlayRow, val day: LocalDate, val hour: Int)

    private val dated = plays.map { row ->
        val at = Instant.ofEpochMilli(row.playedAt).atZone(zone)
        Dated(row, at.toLocalDate(), at.hour)
    }
    private val counted = dated.filter { it.row.counts }

    private fun start(range: StatsRange): LocalDate? = when (range) {
        StatsRange.WEEK -> today.with(TemporalAdjusters.previousOrSame(weekStart))
        StatsRange.MONTH -> today.withDayOfMonth(1)
        StatsRange.YEAR -> today.withDayOfYear(1)
        StatsRange.ALL -> null
    }

    private fun List<Dated>.within(range: StatsRange): List<Dated> {
        val from = start(range) ?: return this
        return filter { it.day >= from }
    }

    fun plays(range: StatsRange): List<PlayRow> = counted.within(range).map { it.row }

    fun activity(range: StatsRange): Activity {
        val rows = counted.within(range)
        // A skipped track still took the time it took.
        val time = dated.within(range)
        val months = range == StatsRange.YEAR || range == StatsRange.ALL
        val bars = if (months) {
            val perMonth = rows.groupingBy { YearMonth.from(it.day) }.eachCount()
            val last = YearMonth.from(today)
            val first = if (range == StatsRange.YEAR) YearMonth.of(today.year, 1) else last.minusMonths(11)
            generateSequence(first) { it.plusMonths(1) }.takeWhile { it <= last }
                .map { Bar(it.atDay(1), perMonth[it] ?: 0) }.toList()
        } else {
            val perDay = rows.groupingBy { it.day }.eachCount()
            val first = start(range) ?: today
            val days = if (range == StatsRange.WEEK) 7 else today.lengthOfMonth()
            List(days) { first.plusDays(it.toLong()) }.map { Bar(it, perDay[it] ?: 0) }
        }
        val hours = IntArray(24)
        rows.forEach { hours[it.hour]++ }
        return Activity(
            plays = rows.size,
            listenedMs = time.sumOf { it.row.heardMs },
            estimated = time.any { it.row.listenedMs < 0 },
            bars = bars,
            barsAreMonths = months,
            hours = hours.toList(),
        )
    }

    fun records(): Records {
        val perDay = counted.groupingBy { it.day }.eachCount()
        var longest = 0
        var run = 0
        var previous: LocalDate? = null
        perDay.keys.sorted().forEach { day ->
            run = if (previous?.plusDays(1) == day) run + 1 else 1
            longest = maxOf(longest, run)
            previous = day
        }
        // A day that is not over yet does not break a streak.
        val alive = previous != null && ChronoUnit.DAYS.between(previous, today) <= 1
        return Records(
            currentStreak = if (alive) run else 0,
            longestStreak = longest,
            biggestDay = perDay.entries.maxWithOrNull(compareBy({ it.value }, { it.key }))
                ?.let { Bar(it.key, it.value) },
            mostRepeated = counted.map { it.row }.ranked { it.trackId }.firstOrNull()?.takeIf { it.plays > 1 },
        )
    }

    /** Latest month first. */
    fun recaps(): List<Recap> {
        val firstHeard = HashMap<String, YearMonth>()
        counted.forEach { firstHeard.putIfAbsent(it.row.artist, YearMonth.from(it.day)) }
        val newcomers = firstHeard.values.groupingBy { it }.eachCount()
        val time = dated.groupBy { YearMonth.from(it.day) }
        val months = counted.groupBy { YearMonth.from(it.day) }
        val opening = months.keys.minOrNull()
        return months.entries.sortedByDescending { it.key }.map { (month, plays) ->
            val rows = plays.map { it.row }
            val artist = rows.ranked { it.artist }.first()
            Recap(
                month = month,
                plays = rows.size,
                listenedMs = time.getValue(month).sumOf { it.row.heardMs },
                topArtist = Ranked(artist.item.artist, artist.plays),
                topTrack = rows.ranked { it.trackId }.first(),
                newArtists = if (month == opening) null else newcomers[month] ?: 0,
            )
        }
    }
}

/** Most played first, and of those played equally often the one heard last. The item is its latest play. */
fun <K> List<PlayRow>.ranked(by: (PlayRow) -> K?): List<Ranked<PlayRow>> =
    groupBy(by).filterKeys { it != null }.values
        .map { Ranked(it.last(), it.size) }
        .sortedWith(compareByDescending<Ranked<PlayRow>> { it.plays }.thenByDescending { it.item.playedAt })

/** What a track is tagged with, its genre first, as the uploader wrote it. */
fun tagsOf(track: Track): List<String> {
    val listed = TAG.findAll(track.tag_list.orEmpty()).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }
    return (sequenceOf(track.genre.orEmpty()) + listed)
        .map { it.trim().trimStart('#').trim() }
        // `soundcloud:source=…` and its like are notes between machines.
        .filter { it.length in 2..28 && ':' !in it && '=' !in it }
        .distinctBy(::tagKey)
        .toList()
}

/** "Hip-Hop", "hip hop" and "#hiphop" are one tag. */
fun tagKey(tag: String): String =
    tag.lowercase().filter { it.isLetterOrDigit() }.ifEmpty { tag.lowercase() }

private val TAG = Regex(""""([^"]*)"|(\S+)""")

data class Tag(val name: String, val tracks: Int) {
    val key: String get() = tagKey(name)
}

/** The tags of [tracks], the most common first, each spelled the way most uploaders do. */
fun tagCloud(tracks: List<Track>, limit: Int = 40): List<Tag> = tracks
    .flatMap(::tagsOf)
    .groupBy(::tagKey)
    .values
    .map { same -> Tag(same.groupingBy { it }.eachCount().maxBy { it.value }.key, same.size) }
    .sortedWith(compareByDescending<Tag> { it.tracks }.thenBy { it.key })
    .take(limit)
