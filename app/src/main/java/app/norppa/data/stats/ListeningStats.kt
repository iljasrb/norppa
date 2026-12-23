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
    /** Up to five of each, the most played first, and never none. */
    val topArtists: List<Ranked<PlayRow>>,
    val topTracks: List<Ranked<PlayRow>>,
    /** Plays on each day of the month. */
    val days: List<Int>,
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
            val perDay = plays.groupingBy { it.day.dayOfMonth }.eachCount()
            Recap(
                month = month,
                plays = rows.size,
                listenedMs = time.getValue(month).sumOf { it.row.heardMs },
                topArtists = rows.ranked { it.artist }.take(5),
                topTracks = rows.ranked { it.trackId }.take(5),
                days = List(month.lengthOfMonth()) { perDay[it + 1] ?: 0 },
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

/** "Hip-Hop", "hip hop" and "#hiphop" are one tag, and so are the many ways to write drum and bass. */
fun tagKey(tag: String): String {
    val key = tag.lowercase().filter { it.isLetterOrDigit() }.ifEmpty { tag.lowercase() }
    return SAME[key] ?: key
}

private val SAME = mapOf(
    "dnb" to "drumandbass", "drumbass" to "drumandbass", "drumnbass" to "drumandbass", "db" to "drumandbass",
    "hiphoprap" to "hiphop", "raphiphop" to "hiphop",
    "rb" to "rnb", "rbsoul" to "rnb", "rnbsoul" to "rnb", "randb" to "rnb",
    "danceedm" to "edm", "electronicdancemusic" to "edm",
    "ukg" to "ukgarage", "lofihiphop" to "lofi",
)

/** What says nothing about how a track sounds. */
private val JUNK = setOf(
    "soundcloud", "music", "musik", "musica", "song", "songs", "track", "tracks", "new", "newmusic", "audio", "sound",
    "free", "freedownload", "freedl", "dl", "download", "mp3", "wav", "remix", "remixes", "edit", "bootleg", "cover",
    "original", "originalmix", "official", "exclusive", "premiere", "podcast", "mixtape", "playlist", "album", "ep",
    "single", "release", "viral", "tiktok", "fyp", "youtube", "spotify", "instagram", "bandcamp", "beatport", "live",
    "dj", "djs", "producer", "artist", "label", "records", "other", "unknown", "allmusicgenres", "allgenres", "genre", "or", "and", "the", "what", "feat", "ft", "prod", "na", "none", "repost", "follow",
)

private val TAG = Regex(""""([^"]*)"|(\S+)""")

/** [weight] is how much of the listening it stands for, [tracks] how many tracks carry it. */
data class Tag(val name: String, val tracks: Int, val weight: Double = tracks.toDouble()) {
    val key: String get() = tagKey(name)
}

private const val OLD_LIKE = 0.3
private const val LIKE = 1.0

/**
 * How much a track says about what is listened to: plays first, though a track on repeat must not drown
 * the rest, and a like counts for less once it is [likedLately] no more.
 */
fun tasteOf(plays: Int, liked: Boolean, likedLately: Boolean): Double =
    2 * kotlin.math.ln(1.0 + plays) + if (likedLately) LIKE else if (liked) OLD_LIKE else 0.0

/**
 * The tags of [tracks], the ones listened to most first, each spelled the way most uploaders do. A tag
 * that only names its own uploader or track, or that only one act uses, is left out.
 */
fun tagCloud(tracks: List<Track>, limit: Int = 24, taste: (Track) -> Double = { 1.0 }): List<Tag> {
    class Use(val name: String, val track: Track, val weight: Double)
    val uses = tracks.flatMap { track ->
        val own = setOf(tagKey(track.artist), tagKey(track.title), tagKey(track.user?.displayName.orEmpty()))
        val tags = tagsOf(track).filter { tag ->
            val key = tagKey(tag)
            key !in own && key !in JUNK && key.any(Char::isLetter)
        }
        val worth = taste(track)
        // The first is the genre. Whoever lists thirty more was fishing, and each of those counts for less.
        tags.mapIndexed { at, tag -> Use(tag, track, if (at == 0) worth else worth * minOf(0.6, 3.0 / tags.size)) }
    }
    val all = uses.groupBy { tagKey(it.name) }.values
    val shared = all.filter { same -> same.distinctBy { it.track.user?.id ?: it.track.artist }.size > 1 }
    // A library too small for that is shown as it is.
    return (if (shared.size >= 6) shared else all)
        .map { same -> Tag(same.groupingBy { it.name }.eachCount().maxBy { it.value }.key, same.size, same.sumOf { it.weight }) }
        .filter { it.weight > 0 }
        .sortedWith(compareByDescending<Tag> { it.weight }.thenBy { it.key })
        .take(limit)
}
