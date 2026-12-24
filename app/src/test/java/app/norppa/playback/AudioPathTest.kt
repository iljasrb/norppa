package app.norppa.playback

import app.norppa.cast.CastConnectionStatus
import app.norppa.cast.CastDevice
import app.norppa.cast.CastProtocol
import app.norppa.cast.CastState
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class AudioPathTest {

    private val locale = Locale.getDefault()

    @Before fun english() = Locale.setDefault(Locale.US)

    @After fun restore() = Locale.setDefault(locale)

    private val pcm = Signal("16-bit", 44_100, 2)
    private val reading = AudioPathReading(
        codec = "mp4a.40.2",
        bitrate = 160_000,
        source = Signal(rateHz = 44_100, channels = 2),
        decoder = "c2.android.aac.decoder",
        decoded = pcm,
        trimStart = 0,
        trimEnd = 0,
        speed = 1f,
        volume = 1f,
        track = TrackReading(pcm, 250, 0, "Bluetooth", "Headphones", null),
        mixerRateHz = 48_000,
        mediaVolume = 9,
        mediaVolumeMax = 15,
    )

    private fun List<PathStep>.stage(name: String) = first { it.stage == name }
    private fun PathStep.detail(name: String) = details.toMap()[name]

    @Test
    fun aLocalPathRunsFromTheSourceToTheOutput() {
        val path = localPath(AudioStats(protocol = "HLS"), reading, downloaded = false)
        assertEquals(
            listOf("Source", "Decoder", "Processing", "Player output", "Android mixer", "Output"),
            path.map { it.stage },
        )
        assertEquals("AAC-LC · 160 kbps", path.first().summary)
        assertEquals("HLS", path.first().detail("Delivery"))
        assertEquals("16-bit PCM · 44.1 kHz · Stereo", path.stage("Decoder").summary)
        assertEquals("None", path.stage("Processing").summary)
        assertEquals("44.1 kHz to 48 kHz", path.stage("Android mixer").detail("Resampling"))
        assertEquals("Headphones", path.last().summary)
    }

    @Test
    fun onlyProcessingThatHappensIsListed() {
        val step = localPath(null, reading.copy(trimStart = 1_024, volume = 0.5f), false).stage("Processing")
        assertEquals("Gapless trim · Volume", step.summary)
        assertEquals("1,024 + 0 samples", step.detail("Gapless trim"))
        assertEquals("50%", step.detail("Volume"))
    }

    @Test
    fun aMatchingMixerDoesNotResample() {
        val step = localPath(null, reading.copy(mixerRateHz = 44_100), false).stage("Android mixer")
        assertEquals("None", step.detail("Resampling"))
    }

    @Test
    fun nothingPlayedHasNoPath() {
        assertEquals(emptyList<PathStep>(), localPath(null, null, downloaded = true))
    }

    @Test
    fun aCastPathEndsAtTheReceiver() {
        val cast = CastState(
            status = CastConnectionStatus.CONNECTED,
            device = CastDevice("1", "Living room", CastProtocol.DLNA, "host", 1),
            volume = 0.4f,
        )
        val path = castPath(null, cast, downloaded = false)
        assertEquals(listOf("Source", "Phone", "Receiver"), path.map { it.stage })
        assertEquals("Living room", path.last().summary)
        assertEquals("40%", path.last().detail("Volume"))
    }

    @Test
    fun theAddressNamesTheBitrate() {
        assertEquals(160, nominalKbps("https://host/a/aac_160k/b/playlist.m3u8?x=/mp3_96k/"))
        assertEquals(128, nominalKbps("https://host/playlist/abc.128.mp3/playlist.m3u8"))
        assertNull(nominalKbps("https://host/playlist.m3u8"))
    }
}
