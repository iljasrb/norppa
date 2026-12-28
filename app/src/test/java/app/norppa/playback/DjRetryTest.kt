package app.norppa.playback

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class DjRetryTest {
    @Test fun oneRetryAcrossAllStages() = runBlocking {
        val retry = DjRetry()
        var calls = 0
        val answer = retry.read({ 11000L }) {
            if (++calls == 1) throw TransientDjRead()
            "ready"
        }
        assertEquals("ready", answer)
        assertNull(retry.read<String>({ 11000L }) { calls++; throw TransientDjRead() })
        assertEquals(3, calls)
    }

    @Test fun permanentFailureAndLateFailureDoNotRetry() = runBlocking {
        var calls = 0
        assertNull(DjRetry().read<String>({ 11000L }) { calls++; null })
        assertNull(DjRetry().read<String>({ 2000L }) { calls++; throw TransientDjRead() })
        assertEquals(2, calls)
    }

    @Test fun seekCancelsBackoff() = runBlocking {
        var calls = 0
        val attempt = launch(start = CoroutineStart.UNDISPATCHED) {
            DjRetry().read<String>({ 9000L }) { calls++; throw TransientDjRead() }
        }
        attempt.cancelAndJoin()
        assertEquals(1, calls)
    }
}
