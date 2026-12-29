package app.norppa.playback

import app.norppa.data.model.Track
import app.norppa.data.repo.PlayableStream
import app.norppa.data.repo.StreamLookup
import app.norppa.data.repo.streamBeforeNetwork
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class PlaybackRequestsTest {
    private val ready = StreamLookup.Ready(PlayableStream("cached", false))
    private val tracks = listOf(Track(1), Track(2), Track(3))
    private val queue = PlaybackQueue().also { it.start(tracks, 0, null, false, false) }

    @Test fun rateLimitAllowsDownloadsButStillEnforcesTrackRestrictions() = runBlocking {
        val track = tracks[1]
        val result = queue.resolveAt(1, { streamBeforeNetwork(it, ready.stream, null, limited = true)!! })
        assertSame(ready.stream, result?.stream)
        assertEquals(StreamLookup.RetryLater, streamBeforeNetwork(track, null, null, limited = true))
        assertEquals(StreamLookup.Unavailable, streamBeforeNetwork(track.copy(policy = "SNIP"), ready.stream, null, true))
        assertNull(streamBeforeNetwork(track, null, null, limited = false))
    }

    @Test fun delayedTapCannotReplaceNewerSelection() = runBlocking {
        val requests = PlaybackRequests(this)
        val delayed = CompletableDeferred<Int>()
        val played = mutableListOf<Int>()
        requests.launch { played.add(delayed.await()) }
        yield()
        requests.launch { played.add(2) }
        delayed.complete(1)
        yield()
        assertEquals(listOf(2), played)
        assertFalse(requests.pending)
    }

    @Test fun temporaryFailurePreservesQueueAndAllowsRetry() = runBlocking {
        val original = queue.tracks
        var calls = 0
        assertNull(queue.resolveAt(1, { calls++; StreamLookup.RetryLater }))
        assertSame(original, queue.tracks)
        assertEquals(1, calls)
        assertEquals(2L, queue.resolveAt(1, { ready })?.track?.id)
    }

    @Test fun staleFailureCannotRemoveNewQueueEntry() = runBlocking {
        assertNull(queue.resolveAt(1, { StreamLookup.Unavailable }, stillCurrent = { false }))
        assertEquals(tracks, queue.tracks)
    }

    @Test fun confirmedUnavailableItemIsSkippedWithoutLosingItsSuccessor() = runBlocking {
        val result = queue.resolveAt(1, { if (it.id == 2L) StreamLookup.Unavailable else ready })
        assertEquals(3L, result?.track?.id)
        assertEquals(1, result?.at)
        assertEquals(listOf(tracks.first(), tracks.last()), queue.tracks)
    }
}
