package app.norppa.data

import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PlayStartTest {
    @Test fun delayedHistoryUsesTheSamePlayAfterSwitchingProfiles() = runBlocking {
        var active = 11L
        val track = Track(id = 7)
        val start = PlayStart(active, track, Playlist(id = 8, tracks = listOf(track)), at = 42L)
        val write = async(start = CoroutineStart.LAZY) { start.history }
        active = 12L
        val row = write.await()
        assertNotEquals(active, row.owner)
        assertEquals(11L, row.owner)
        assertEquals(start.last.at, row.playedAt)
        assertEquals(start.last.track.id, row.trackId)
        assertEquals(8L, start.last.playlist?.id)
        assertNull(start.last.playlist?.tracks)
    }
}
