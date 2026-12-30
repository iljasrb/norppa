package app.norppa.data

import app.norppa.data.model.Format
import app.norppa.data.model.Media
import app.norppa.data.model.Track
import app.norppa.data.model.Transcoding
import app.norppa.data.model.User
import org.junit.Assert.*
import org.junit.Test

class DailyPickTest {
    private val source = Transcoding(url = "audio", format = Format(protocol = "hls"))
    private val track = Track(1, title = "Song", user = User(id = 10), media = Media(listOf(source)))

    @Test fun noKnownBlockedOrPreviewOnlyTracks() {
        val excluded = listOf(track, track.copy(id = 2, policy = "SNIP"), track.copy(id = 3, streamable = false),
            track.copy(id = 4, user = User(id = 11)), track.copy(id = 5, policy = "BLOCK"),
            track.copy(id = 6, media = Media(listOf(source.copy(snipped = true)))))
        assertNull(deeperTrack(excluded, 10, setOf(1L), 5))
        val fresh = track.copy(id = 7)
        assertEquals(fresh, deeperTrack(excluded + fresh, 10, setOf(1L), 5))
    }

    @Test fun rotatesAcrossDays() {
        val uploads = listOf(track, track.copy(id = 2))
        assertEquals(1L, deeperTrack(uploads, 10, emptySet(), 4)?.id)
        assertEquals(2L, deeperTrack(uploads, 10, emptySet(), 5)?.id)
    }
}
