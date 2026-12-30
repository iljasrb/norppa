package app.norppa.cast

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class GoogleCastDrmTest {
    private val media = CastMedia(1, "Song", null, null, 120000, "upstream", "application/vnd.apple.mpegurl", true)

    @Test fun inlineInitializationDataStaysInThePlaylist() {
        val key = "#EXT-X-KEY:METHOD=SAMPLE-AES-CTR,URI=\"data:text/plain;base64,AAAA\""
        val mapped = mutableListOf<String>()
        val result = rewriteManifest("$key\n#EXT-X-MAP:URI=\"init.mp4\"\nsegment.m4s", "https://example.org/a.m3u8") {
            mapped.add(it)
            "proxy"
        }
        assertEquals(listOf("https://example.org/init.mp4", "https://example.org/segment.m4s"), mapped)
        assertEquals("$key\n#EXT-X-MAP:URI=\"proxy\"\nproxy", result)
    }

    @Test fun rejectionKeepsTheReceiverConnectedForTheNextItem() {
        val failed = CastSessionState().withGoogleCastMedia(5000, 0, true).licensedFailure()
        assertTrue(failed.connected && failed.licensedLoadFailed && failed.hasEnded)
        assertFalse(failed.isPlaying || failed.isBuffering)
        val next = failed.withGoogleCastMedia(4000, 0, true)
        assertTrue(next.isPlaying)
        assertFalse(next.hasEnded || next.licensedLoadFailed)
    }

    @Test fun licensedHlsUsesGoogleReceiverConfigOnlyForProtectedMedia() {
        val license = "https://example.org/license?ticket=abc"
        val payload = googleCastMediaInformation("proxy", media.copy(licenseUri = license))
        val config = payload.getValue("customData").jsonObject.getValue("exoPlayerConfig").jsonObject
        assertEquals("widevine", config.getValue("protectionSystem").jsonPrimitive.content)
        assertEquals(license, config.getValue("licenseUrl").jsonPrimitive.content)
        assertEquals("false", config.getValue("withCredentials").jsonPrimitive.content)
        assertEquals("proxy", payload.getValue("contentId").jsonPrimitive.content)
        assertFalse(payload.toString().contains("upstream"))
        assertFalse(googleCastMediaInformation("proxy", media).containsKey("customData"))
    }
}
