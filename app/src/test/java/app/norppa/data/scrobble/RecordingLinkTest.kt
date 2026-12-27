package app.norppa.data.scrobble

import org.junit.Assert.*
import org.junit.Test

class RecordingLinkTest {
    @Test fun linksOnlyValidatedRecordingIds() {
        val id = "90909090-1234-5678-abcd-123456789abc"
        val hit = CatalogueVerdict("Artist", "Song", id)
        assertEquals("https://musicbrainz.org/recording/$id", hit.recordingUrl)
        for (value in listOf(null, "", "names", "$id/other")) {
            assertFalse(hit.copy(recordingId = value).recording)
            assertNull(hit.copy(recordingId = value).recordingUrl)
        }
    }
}
