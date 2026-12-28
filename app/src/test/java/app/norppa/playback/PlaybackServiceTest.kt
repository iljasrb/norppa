package app.norppa.playback

import app.norppa.cast.CastConnectionStatus
import app.norppa.cast.CastDevice
import app.norppa.cast.CastProtocol
import app.norppa.cast.CastState
import org.junit.Assert.*
import org.junit.Test

class PlaybackServiceTest {
    @Test fun receiverKeepsServiceDuringConnectionAndBuffering() {
        val connecting = CastState(status = CastConnectionStatus.CONNECTING)
        val connected = CastState(status = CastConnectionStatus.CONNECTED,
            device = CastDevice("id", "TV", CastProtocol.FCAST, "localhost", 46899))
        assertTrue(connecting.keepsPlaybackService())
        assertTrue(connected.copy(isBuffering = true).keepsPlaybackService())
        assertTrue(connected.copy(isPlaying = true).keepsPlaybackService())
        assertFalse(connected.keepsPlaybackService())
        assertFalse(CastState().keepsPlaybackService())
    }
}
