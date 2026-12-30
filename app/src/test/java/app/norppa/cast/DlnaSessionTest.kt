package app.norppa.cast

import app.norppa.data.model.Format
import app.norppa.data.model.Transcoding
import app.norppa.data.repo.PlayableStream
import app.norppa.data.repo.dlnaRank
import app.norppa.data.repo.matchesStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory

class DlnaSessionTest {
    private val location = URI("http://192.168.1.10:8000/descriptions/root.xml")
    private fun xml(text: String) = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
    }.newDocumentBuilder().parse(text.byteInputStream())

    private fun service(type: String, path: String) = """
        <service>
            <serviceType> urn:schemas-upnp-org:service:$type:2 </serviceType>
            <controlURL>$path</controlURL>
        </service>
    """

    private fun bridge(base: String = "", manufacturer: String = "Example") = xml("""
        <root xmlns="urn:schemas-upnp-org:device-1-0">
            $base
            <device>
                <manufacturer>$manufacturer</manufacturer>
                <friendlyName>Bridge</friendlyName><UDN>uuid:root</UDN><roomName>Kitchen</roomName>
                <serviceList>
                    ${service("AVTransport", "/wrong")}
                    ${service("RenderingControl", "/wrong")}
                </serviceList>
                <deviceList><device>
                    <deviceType>urn:schemas-upnp-org:device:MediaRenderer:2</deviceType>
                    <friendlyName>Speaker</friendlyName><UDN>uuid:speaker</UDN>
                    <serviceList>${service("AVTransport", "control")}</serviceList>
                </device></deviceList>
            </device>
        </root>
    """)

    @Test fun embeddedRendererUsesItsOwnServicesAndUrlBase() {
        val device = parseDlnaDescriptor(location, bridge("<URLBase>http://192.168.1.10:9000/upnp/</URLBase>"))
        assertEquals("Speaker", device.name)
        assertEquals("uuid:speaker", device.id)
        assertEquals("http://192.168.1.10:9000/upnp/control", device.avTransportUrl)
        assertEquals("urn:schemas-upnp-org:service:AVTransport:2", device.avTransportType)
        assertNull(device.renderingControlUrl)
    }

    @Test fun sonosKeepsRootIdentityAndResolvesFromDescriptorByDefault() {
        val device = parseDlnaDescriptor(location, bridge(manufacturer = "Sonos, Inc."))
        assertEquals("Kitchen", device.name)
        assertEquals("uuid:root", device.id)
        assertEquals("http://192.168.1.10:8000/descriptions/control", device.avTransportUrl)
    }

    @Test(expected = IllegalArgumentException::class)
    fun nonLocalBaseIsRejected() {
        parseDlnaDescriptor(location, bridge("<URLBase>http://203.0.113.8/</URLBase>"))
    }

    @Test fun metadataRoundTripsSpecialCharactersAndOnlyExposesProxyAudio() {
        val url = "http://192.168.1.2/song.mp3?a=1&b=2"
        val media = CastMedia(1, "A < B", "R&B", "https://example.org/a?x=1&y=2", 61000, "private", "audio/mpeg", false)
        val text = dlnaMetadata(url, media)
        val doc = xml(text)
        assertEquals(media.artist, doc.getElementsByTagNameNS("*", "artist").item(0).textContent)
        assertEquals(media.artworkUrl, doc.getElementsByTagNameNS("*", "albumArtURI").item(0).textContent)
        assertEquals(url, doc.getElementsByTagName("res").item(0).textContent)
        assertTrue(text.contains("00:01:01"))
        assertFalse(text.contains("private"))
        assertFalse(dlnaMetadata(url, media.copy(durationMs = 0)).contains("duration="))
    }

    @Test fun seekCanRequirePlaying() = runBlocking {
        val actions = mutableListOf<String>()
        val position = startDlnaPlayback(45000, true, {
            actions.add("seek")
            check("play" in actions)
        }, { actions.add("play") })
        assertEquals(listOf("seek", "play", "seek"), actions)
        assertEquals(45000L, position)
    }

    @Test fun unsupportedSeekDoesNotAbortOrForcePlayback() = runBlocking {
        var plays = 0
        for (autoplay in listOf(false, true)) {
            assertEquals(0L, startDlnaPlayback(45000, autoplay, { error("unsupported") }, { plays++ }))
            assertEquals(if (autoplay) 1 else 0, plays)
        }
    }

    @Test(expected = CancellationException::class)
    fun cancelledSeekDoesNotStartPlayback() {
        runBlocking { startDlnaPlayback(45000, true, { throw CancellationException() }, { fail() }) }
    }

    @Test fun fileFirstThenClearHlsAndRefreshPreservesProtocol() {
        val file = Transcoding(format = Format("progressive", "audio/mpeg"))
        val playlist = Transcoding(format = Format("hls", "audio/mp4"))
        val protected = Transcoding(format = Format("ctr-encrypted-hls", "audio/mp4"))
        assertEquals(listOf(file, playlist, protected), listOf(protected, playlist, file).sortedBy { it.dlnaRank() })
        val stream = PlayableStream("https://example.org/file", false)
        assertTrue(file.matchesStream(stream))
        assertFalse(playlist.matchesStream(stream))
        assertFalse(protected.matchesStream(stream.copy(hls = true)))
        assertTrue(playlist.matchesStream(stream.copy(hls = true)))
        assertFalse(playlist.copy(preset = "other").matchesStream(stream.copy(hls = true, preset = "aac_160k")))
    }

    @Test fun clearedPositionAtEndUsesLastPlayingSample() {
        val playing = CastSessionState(isPlaying = true)
        assertTrue(playing.dlnaEnded(true, "OK", 0, 60000, 59000, 1000))
        assertFalse(playing.dlnaEnded(true, "OK", 0, 60000, 30000, 1000))
        assertFalse(playing.dlnaEnded(true, "ERROR_OCCURRED", 0, 60000, 59000, 1000))
        assertFalse(playing.dlnaEnded(false, "OK", 0, 60000, 59000, 1000))
        assertTrue(playing.dlnaEnded(true, "OK", 0, 0, 59000, 1000))
        assertFalse(playing.dlnaEnded(true, "OK", 0, 0, null, 1000))
    }
}
