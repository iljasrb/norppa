package app.norppa.playback

import app.norppa.data.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * `PlaybackUiState.current` is the app's only answer to "which track is playing", and four screens ask
 * it while another coroutine is replacing the queue and the index. The pair can therefore be seen out
 * of step for a frame — an index past the end of a queue that just shrank is the normal case, not an
 * exotic one — so what it does then is worth stating: the nearest real track, never a crash.
 */
class PlaybackUiStateTest {

    private val first = Track(id = 1L, title = "first")
    private val second = Track(id = 2L, title = "second")
    private val queue = listOf(first, second)

    @Test
    fun readsTheTrackAtTheIndex() {
        assertEquals(first, PlaybackUiState(queue = queue, index = 0).current)
        assertEquals(second, PlaybackUiState(queue = queue, index = 1).current)
    }

    @Test
    fun anIndexPastTheEndFallsBackToTheLastTrack() {
        assertEquals(second, PlaybackUiState(queue = queue, index = 2).current)
        assertEquals(second, PlaybackUiState(queue = queue, index = Int.MAX_VALUE).current)
    }

    @Test
    fun aNegativeIndexFallsBackToTheFirstTrack() {
        assertEquals(first, PlaybackUiState(queue = queue, index = -1).current)
    }

    @Test
    fun anEmptyQueueHasNoCurrentTrack() {
        assertNull(PlaybackUiState().current)
        assertNull(PlaybackUiState(queue = emptyList(), index = 3).current)
    }
}
