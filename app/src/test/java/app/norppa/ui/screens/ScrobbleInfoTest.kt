package app.norppa.ui.screens

import app.norppa.data.scrobble.ScrobblePreview
import org.junit.Assert.assertEquals
import org.junit.Test

class ScrobbleInfoTest {
    @Test fun creditLabelsOnlyCountCollaborations() {
        val preview = ScrobblePreview("Dr Donk & Invaderz", "NUMBA", smart = true)
        assertEquals("Artist (2)", creditLabel("Artist", preview.artistCount))
        assertEquals("Artist", creditLabel("Artist", 1))
        assertEquals("Version", creditLabel("Version", 0))
        assertEquals("Version", creditLabel("Version", 1))
        assertEquals("Version (3)", creditLabel("Version", 3))
    }
}
