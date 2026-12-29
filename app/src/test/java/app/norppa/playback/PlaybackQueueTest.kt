package app.norppa.playback

import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import org.junit.Assert.*
import org.junit.Test

class PlaybackQueueTest {
    private val a = Track(id = 1)
    private val b = Track(id = 2)
    private val queue = PlaybackQueue()

    @Test fun manualReinsertionDoesNotInheritStationOrigin() {
        queue.start(listOf(a, b), 0, null, station = true, shuffle = false)
        val before = queue.tracks
        queue.remove(1)
        queue.insert(1, QueueEntry(b))
        assertNotSame(before, queue.tracks)
        assertFalse(queue.dropBlocked { false })
        assertEquals(listOf(a, b), queue.tracks)
    }

    @Test fun recommendationKeepsItsOriginThroughMoveUndoAndShuffle() {
        val album = Playlist(id = 3)
        queue.start(listOf(a, b), 0, album, station = false, shuffle = false)
        val playing = queue.current
        queue.appendRecommendations(listOf(a))
        queue.move(2, 1)
        assertNull(queue.sourceAt(1))
        queue.insert(2, queue.remove(1))
        queue.shuffleUpcoming()
        assertTrue(queue.dropBlocked { false })
        assertSame(playing, queue.current)
        assertEquals(listOf(a, b), queue.tracks)
        assertSame(album, queue.sourceAt(1))
    }

    @Test fun replacingQueueWithSameTrackStartsADifferentPlay() {
        queue.start(listOf(a, a), 0, null, false, false)
        val first = queue.current
        queue.index = 1
        assertNotSame(first, queue.current)
        queue.start(listOf(a), 0, null, false, false)
        assertNotSame(first, queue.current)
    }

    @Test fun rebindRestoresOnlyTheOriginalPlayOnce() {
        queue.start(listOf(a, b), 1, null, false, false)
        val paused = PlaybackUiState(queue = queue.tracks, index = 1, positionMs = 42_500L)
        val entry = queue.current!!
        assertEquals(42_500L, queue.resume(entry, paused))
        assertTrue(queue.resumed("2"))
        assertFalse(queue.resumed("2"))
        queue.start(listOf(b), 0, null, false, false)
        assertNull(queue.resume(entry, paused))
        assertFalse(queue.resumed("2"))
    }
}
