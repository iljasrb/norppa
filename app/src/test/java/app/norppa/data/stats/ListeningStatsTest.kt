package app.norppa.data.stats

import app.norppa.data.local.PlayRow
import app.norppa.data.model.Track
import app.norppa.data.model.User
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeningStatsTest {

    private val zone = ZoneId.of("Europe/Helsinki")

    /** A Wednesday. */
    private val today = LocalDate.of(2026, 3, 18)

    private fun play(at: String, track: Long = 1, artist: String = "A", listened: Long = 200_000, length: Long = 200_000) =
        PlayRow(
            trackId = track,
            playedAt = LocalDateTime.parse(at).atZone(zone).toInstant().toEpochMilli(),
            listenedMs = listened,
            title = "t$track",
            artist = artist,
            artworkUrl = null,
            duration = length,
        )

    private fun stats(vararg plays: PlayRow) =
        ListeningStats(plays.sortedBy { it.playedAt }, zone, today, DayOfWeek.MONDAY)

    @Test fun `a week starts on its first day`() {
        val week = stats(play("2026-03-15T23:59"), play("2026-03-16T00:00"), play("2026-03-18T10:00"))
            .activity(StatsRange.WEEK)
        assertEquals(2, week.plays)
        assertEquals(listOf(1, 0, 1, 0, 0, 0, 0), week.bars.map { it.plays })
    }

    @Test fun `a skipped track is time but not a play`() {
        val week = stats(play("2026-03-18T10:00", listened = 5_000), play("2026-03-18T10:01", listened = 60_000))
            .activity(StatsRange.WEEK)
        assertEquals(1, week.plays)
        assertEquals(65_000, week.listenedMs)
        assertFalse(week.estimated)
    }

    @Test fun `half of a short track is a play`() {
        assertTrue(play("2026-03-18T10:00", listened = 10_000, length = 20_000).counts)
        assertFalse(play("2026-03-18T10:00", listened = 9_000, length = 20_000).counts)
    }

    @Test fun `a play nobody measured counts with its length`() {
        val week = stats(play("2026-03-18T10:00", listened = -1)).activity(StatsRange.WEEK)
        assertEquals(200_000, week.listenedMs)
        assertTrue(week.estimated)
    }

    @Test fun `a year is drawn by month up to this one`() {
        val year = stats(play("2025-12-31T12:00"), play("2026-02-01T12:00")).activity(StatsRange.YEAR)
        assertEquals(listOf(0, 1, 0), year.bars.map { it.plays })
        assertEquals(1, year.plays)
    }

    @Test fun `a month has a bar for each day, across the change to summer time`() {
        val month = stats(play("2026-03-01T00:30")).activity(StatsRange.MONTH)
        assertEquals(31, month.bars.size)
        assertEquals(1, month.bars.first().plays)
        assertEquals(1, month.hours[0])
    }

    @Test fun `yesterday keeps a streak alive and the day before does not`() {
        val alive = stats(play("2026-03-15T10:00"), play("2026-03-16T10:00"), play("2026-03-17T10:00")).records()
        assertEquals(3, alive.currentStreak)
        val over = stats(play("2026-03-14T10:00"), play("2026-03-15T10:00"), play("2026-03-16T10:00")).records()
        assertEquals(0, over.currentStreak)
        assertEquals(3, over.longestStreak)
    }

    @Test fun `nothing played has no records`() {
        val none = stats().records()
        assertEquals(0, none.longestStreak)
        assertNull(none.biggestDay)
        assertNull(none.mostRepeated)
        assertTrue(stats().recaps().isEmpty())
    }

    @Test fun `a recap counts who was new, except where the history starts`() {
        val recaps = stats(
            play("2026-02-10T10:00", artist = "A"),
            play("2026-03-02T10:00", artist = "A"),
            play("2026-03-03T10:00", track = 2, artist = "B"),
            play("2026-03-04T10:00", track = 2, artist = "B"),
        ).recaps()
        assertEquals(listOf(YearMonth.of(2026, 3), YearMonth.of(2026, 2)), recaps.map { it.month })
        assertEquals(1, recaps[0].newArtists)
        assertEquals(listOf("B" to 2, "A" to 1), recaps[0].topArtists.map { it.item.artist to it.plays })
        assertEquals(listOf(0, 1, 1, 1, 0), recaps[0].days.take(5))
        assertEquals(31, recaps[0].days.size)
        assertNull(recaps[1].newArtists)
    }

    @Test fun `tags are read with their quotes, and without what machines wrote`() {
        val track = Track(genre = "Techno", tag_list = "techno \"Deep House\" #dub soundcloud:source=web x")
        assertEquals(listOf("Techno", "Deep House", "dub"), tagsOf(track))
    }

    @Test fun `spellings of one tag are one tag`() {
        val cloud = tagCloud(
            listOf(Track(genre = "Hip-Hop"), Track(genre = "hip hop"), Track(genre = "Hip-Hop"), Track(genre = "Jazz"), Track()),
        )
        assertEquals(listOf(Tag("Hip-Hop", 3), Tag("Jazz", 1)), cloud)
    }

    private fun tagged(by: String, tags: String, title: String = "", id: Long = 0) =
        Track(id = id, title = title, tag_list = tags, user = User(id = by.hashCode().toLong(), username = by))

    @Test fun `tags that say nothing about the sound are left out`() {
        val cloud = tagCloud(listOf(tagged("Maker", "techno maker song 2024 \"free download\" remix", title = "Song")))
        assertEquals(listOf("techno"), cloud.map { it.name })
    }

    @Test fun `ways to write drum and bass`() =
        assertEquals(1, listOf("dnb", "Drum & Bass", "drum and bass", "Drum n Bass", "D&B").map(::tagKey).distinct().size)

    @Test fun `what is played outweighs what was liked long ago`() {
        val cloud = tagCloud(
            listOf(tagged("A", "ambient", id = 1), tagged("B", "ambient", id = 2), tagged("C", "house", id = 3)),
        ) { track -> if (track.id == 3L) tasteOf(4, liked = false, likedLately = false) else tasteOf(0, liked = true, likedLately = false) }
        assertEquals(listOf("house", "ambient"), cloud.map { it.name })
        assertTrue(tasteOf(100, true, true) < 10 * tasteOf(1, false, false))
    }

    @Test fun `a blocked uploader is found by how a track is written down`() {
        val json = kotlinx.serialization.json.Json { explicitNulls = false }
        val written = json.encodeToString(Track.serializer(), Track(id = 9, user = User(id = 5, username = "A")))
        assertTrue(written, "\"user\":{\"id\":5," in written)
    }
}
