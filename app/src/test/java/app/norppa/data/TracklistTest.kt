package app.norppa.data

import app.norppa.data.model.Track
import app.norppa.data.model.User
import app.norppa.data.scrobble.chapterTracks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TracklistTest {
    private val hour = 60 * 60_000L

    private fun read(text: String, length: Long = 2 * hour) = tracklistOf(text, length).map { it.startMs / 1000 to it.title }

    @Test fun `times in front`() {
        assertEquals(
            listOf(0L to "Maker - Song", 225L to "Other - Tune", 3_730L to "Third - Last"),
            read("Recorded live.\n00:00 Maker - Song\n[03:45] Other - Tune\n1:02:10 - Third - Last\nFollow me!"),
        )
    }

    @Test fun `numbered lines, ranges, and minutes past the hour`() {
        assertEquals(
            listOf(0L to "Maker - Song", 225L to "Other - Tune", 4_510L to "Third - Last"),
            read("1. 00:00 - 03:45 Maker - Song\n2. 03:45 - 75:10 Other - Tune\n3. 75:10 Third - Last"),
        )
    }

    @Test fun `times behind`() {
        assertEquals(
            listOf(0L to "Maker - Song", 225L to "Other - Tune", 500L to "Third - Last"),
            read("01. Maker - Song 0:00\n02. Other - Tune (3:45)\n03. Third - Last - 8:20"),
        )
    }

    @Test fun `what only mentions times is not a tracklist`() {
        assertTrue(read("Doors 20:00\nStart 21:30").isEmpty())
        assertTrue(read("10:00 Maker\n05:00 Other\n12:00 Third").isEmpty())
        assertTrue(read("00:00 Maker\n03:00 Other\n30:00 Third", length = 10 * 60_000).isEmpty())
        assertTrue(tracklistOf(null, hour).isEmpty())
    }

    @Test fun `the chapter at a position`() {
        val list = tracklistOf("0:10 A\n1:00 B\n2:00 C", hour)
        assertEquals(listOf(-1, 0, 1, 2), listOf(0L, 10_000L, 119_000L, hour).map(list::at))
    }

    @Test fun `chapters become tracks, and what is not named does not`() {
        val mix = Track(id = 7, duration = hour, user = User(id = 1, username = "Zzchan"),
            description = "00:00 Maker - Song\n10:00 ID - ID\n20:00 Just a name\n30:00 Other - Tune")
        val parts = chapterTracks(mix)
        assertEquals(listOf("Maker - Song", null, null, "Other - Tune"), parts.map { it.second?.title })
        assertEquals(10 * 60_000L, parts[0].second?.duration)
        assertEquals(30 * 60_000L, parts[3].second?.duration)
        assertTrue(parts.mapNotNull { it.second?.id }.let { ids -> ids.all { it < 0 } && ids.distinct().size == 2 })
    }

    @Test fun `a remark is not a missing name`() {
        fun named(line: String) = chapterTracks(
            Track(id = 7, duration = hour, description = "00:00 $line\n10:00 Maker - Song\n20:00 Other - Tune"),
        ).first().second?.title
        assertEquals("Vexlorn - Lantern", named("Vexlorn - Lantern (unreleased)"))
        assertEquals("Vexlorn - Lantern (Dormund Edit)", named("Vexlorn - Lantern (Dormund Edit) (Unreleased) [ID]"))
        assertEquals("Vexlorn - My ID", named("Vexlorn - My ID"))
        listOf("Vexlorn - ID", "ID - Lantern", "Vexlorn - ID (Unreleased)", "Vexlorn - ???", "Unknown Artist - Lantern", "Lantern (unreleased)")
            .forEach { assertEquals(null, named(it)) }
    }
}
