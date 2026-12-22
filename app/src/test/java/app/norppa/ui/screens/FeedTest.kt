package app.norppa.ui.screens

import app.norppa.data.model.FeedPost
import app.norppa.data.model.Playlist
import app.norppa.data.model.StreamItem
import app.norppa.data.model.Track
import app.norppa.data.model.User
import app.norppa.data.model.asPosts
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FeedTest {

    private val zone = ZoneId.of("Europe/Helsinki")
    private val today = LocalDate.of(2026, 3, 18)

    private fun age(at: String?) = feedAge(at, zone, today)

    @Test fun `days are the listener's, not the server's`() {
        assertEquals(FeedAge.TODAY, age("2026-03-17T22:30:00Z"))
        assertEquals(FeedAge.YESTERDAY, age("2026-03-17T21:30:00Z"))
    }

    @Test fun `older posts fall under wider headings`() {
        assertEquals(FeedAge.THIS_WEEK, age("2026-03-12T12:00:00Z"))
        assertEquals(FeedAge.THIS_MONTH, age("2026-03-11T12:00:00Z"))
        assertEquals(FeedAge.EARLIER, age("2026-02-18T12:00:00Z"))
        assertEquals(FeedAge.EARLIER, age("no date"))
        assertEquals(FeedAge.EARLIER, age(null))
    }

    @Test fun `headings come newest first and the empty ones not at all`() {
        val old = FeedPost(track = Track(id = 1), postedAt = "2025-01-01T00:00:00Z")
        val new = FeedPost(track = Track(id = 2), postedAt = "2026-03-18T08:00:00Z")
        assertEquals(
            listOf(FeedAge.TODAY to listOf(new), FeedAge.EARLIER to listOf(old)),
            listOf(old, new).byAge(zone, today),
        )
    }

    @Test fun `only a repost names who posted it`() {
        val by = User(id = 9, username = "reposter")
        val posts = listOf(
            StreamItem(type = "track", user = by, track = Track(id = 1)),
            StreamItem(type = "playlist-repost", user = by, playlist = Playlist(id = 2)),
            StreamItem(type = "something-new", user = by),
        ).asPosts()
        assertEquals(2, posts.size)
        assertNull(posts[0].repostedBy)
        assertEquals(by, posts[1].repostedBy)
    }

    @Test fun `a mix is known by its urn, whatever number is in it`() {
        val mix = Playlist(id = 1, urn = "soundcloud:system-playlists:your-moods:42:1")
        assertEquals("soundcloud:system-playlists:your-moods:42:1", mix.likeKey)
        assertEquals("soundcloud:playlists:1", Playlist(id = 1).likeKey)
        assertEquals(Playlist(id = 1).likeKey, Playlist(id = 1, urn = "soundcloud:playlists:1").likeKey)
    }
}
