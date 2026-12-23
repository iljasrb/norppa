package app.norppa.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class AudioKeyTest {
    private val part = "https://playback.media-streaming.soundcloud.cloud/x/aac_160k/y/data000.m4s"

    @Test fun `the same audio signed twice is the same audio`() {
        assertEquals(part, audioKey("$part?Policy=a&Signature=b"))
        assertEquals(audioKey("$part?Policy=a"), audioKey("$part?Policy=c"))
    }

    @Test fun `playlists and other hosts keep their address`() {
        listOf("https://playback.media-streaming.soundcloud.cloud/x/playlist.m3u8?Policy=a", "https://elsewhere.org/a.mp3?id=1", "https://evilsndcdn.com/a?b")
            .forEach { assertEquals(it, audioKey(it)) }
    }
}
