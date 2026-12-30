package app.norppa.data

import app.norppa.data.model.Format
import app.norppa.data.model.Media
import app.norppa.data.model.Track
import app.norppa.data.model.Transcoding
import app.norppa.data.model.User
import org.junit.Assert.*
import org.junit.Test

class GoDeeperTest {
    private val source = Transcoding(url = "audio", format = Format(protocol = "hls"))
    private val track = Track(1, title = "Song", user = User(id = 10), media = Media(listOf(source)))

    @Test fun noKnownBlockedOrPreviewOnlyTracks() {
        val excluded = listOf(track, track.copy(id = 2, policy = "SNIP"), track.copy(id = 3, streamable = false),
            track.copy(id = 4, user = User(id = 11)), track.copy(id = 5, policy = "BLOCK"),
            track.copy(id = 6, media = Media(listOf(source.copy(snipped = true)))))
        assertNull(deeperTrack(excluded, 10, setOf(1L)))
        val fresh = track.copy(id = 7)
        assertEquals(fresh, deeperTrack(excluded + fresh, 10, setOf(1L)))
    }

    @Test fun excludesTheLastTwentyPicksAndRetiresTheOldest() {
        val history = (1L..21L).fold(emptyList<Long>(), ::rememberPick)
        assertEquals((21L downTo 2L).toList(), history)
        val uploads = (1L..21L).map { track.copy(id = it) }
        assertEquals(1L, deeperTrack(uploads, 10, history.toSet())?.id)
        assertNull(deeperTrack(uploads.drop(1), 10, history.toSet()))
    }

    @Test fun duplicatesNeverConsumeHistorySlots() {
        assertEquals(listOf(2L, 3L, 1L), rememberPick(listOf(3L, 2L, 1L), 2L))
    }
}
