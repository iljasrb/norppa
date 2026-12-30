package app.norppa.playback

import app.norppa.cast.CastState
import app.norppa.cast.CastConnectionStatus
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.model.User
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

    @Test fun turningShuffleOffRestoresTheOrderAndKeepsAdditions() {
        val tracks = (1L..12L).map { a.copy(id = it) }
        queue.start(tracks, 2, null, station = false, shuffle = true)
        val added = a.copy(id = 99)
        queue.insert(3, QueueEntry(added))
        queue.unshuffleUpcoming()
        assertEquals(tracks.take(3) + added + tracks.drop(3), queue.tracks)
        queue.start(tracks, 0, null, station = false, shuffle = false)
        queue.unshuffleUpcoming()
        assertEquals(tracks, queue.tracks)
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

    @Test fun delayedHandoffRejectsAnotherPlayOrRouteButAllowsPausesAndSeeks() {
        val requested = QueueEntry(a)
        val before = CastState(isPlaying = true)
        val paused = before.copy(isPlaying = false, positionMs = 18000L)
        assertTrue(canHandOff(requested, requested, before, paused, false))
        assertFalse(canHandOff(requested, QueueEntry(a), before, paused, false))
        assertFalse(canHandOff(requested, requested, before, paused, true))
        assertFalse(canHandOff(requested, requested, before, paused.copy(mediaGeneration = 2L), false))
        assertFalse(canHandOff(requested, requested, before, paused.copy(status = CastConnectionStatus.CONNECTING), false))
    }

    @Test fun upcomingEditsNeverReplaceThePlayingOccurrenceOrPast() {
        val random = kotlin.random.Random(917)
        val original = List(48) { Track(id = it.toLong()) }
        queue.start(original, 10, null, false, false)
        val current = queue.current
        repeat(2000) {
            val from = random.nextInt(11, original.size)
            val to = random.nextInt(11, original.size)
            when (random.nextInt(3)) {
                0 -> queue.move(from, to)
                1 -> queue.insert(to, queue.remove(from))
                else -> queue.shuffleUpcoming()
            }
            assertSame(current, queue.current)
            assertEquals(original.take(11), queue.tracks.take(11))
            assertEquals(original, queue.tracks.sortedBy { it.id })
        }
    }

    @Test fun aStationKeepsTracksOfOneUploaderApart() {
        fun by(id: Long, user: Long) = Track(id = id, user = User(id = user))
        val tracks = listOf(by(1, 7), by(2, 7), by(3, 8), by(4, 8), by(5, 9))
        val spread = spreadArtists(tracks, after = by(0, 7))
        assertEquals(tracks.toSet(), spread.toSet())
        assertEquals(listOf(8L, 7L, 8L, 7L, 9L), spread.map { it.user?.id })
        assertEquals(tracks.take(2), spreadArtists(tracks.take(2), after = by(0, 7)))
    }
}
