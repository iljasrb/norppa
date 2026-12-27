package app.norppa.ui.components

import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import org.junit.Assert.*
import org.junit.Test

class PlaylistSelectionTest {
    private val selection = PlaylistSelection(42)
    private val local = PlaylistTarget(true, Playlist(urn = "device:a", title = "Mix"))
    private val remote = PlaylistTarget(false, Playlist(id = 7, title = "Mix"))

    @Test fun matchingTitlesAcrossTabsStayIndependent() {
        val draft = Playlist(title = "Next")
        listOf(local, remote, PlaylistTarget(true, draft, true), PlaylistTarget(false, draft, true))
            .forEach { selection.select(it, true) }
        assertEquals(2, selection.count(true))
        assertEquals(2, selection.count(false))
        val snapshot = selection.snapshot()
        selection.select(remote, false)
        assertTrue(selection.checked(local))
        assertFalse(selection.checked(remote))
        assertEquals(3, selection.size)
        assertEquals(4, snapshot.size)
    }

    @Test fun duplicatesAndKnownMembershipAreExcluded() {
        selection.select(local, true)
        selection.select(local, true)
        selection.select(remote.copy(playlist = remote.playlist.copy(tracks = listOf(Track(42)))), true)
        assertEquals(listOf(local), selection.snapshot())
    }
}
