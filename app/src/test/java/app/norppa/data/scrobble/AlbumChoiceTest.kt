package app.norppa.data.scrobble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlbumChoiceTest {

    private var next = 0
    private fun release(
        title: String,
        type: String = "Album",
        vararg secondary: String,
        status: String = "Official",
        artist: String = "",
        group: String = title,
        date: String = "2001",
    ) = MbReleaseInfo("id-${next++}", title, group, type, secondary.toList(), status, artist, date)

    private fun album(vararg releases: MbReleaseInfo) = albumFor("Maker & Other", releases.toList())?.title

    @Test fun `the album wins over the compilations and mixes around it`() {
        assertEquals("Real", album(
            release("Chartmix 1", "Album", "Compilation", "DJ-mix", date = "1998"),
            release("Hits", artist = "Various Artists", date = "1999"),
            release("Real"),
            release("Live There", "Album", "Live"),
            release("The Single", "Single", date = "2000"),
        ))
    }

    @Test fun `editions of one album are one album and the first names it`() {
        assertEquals("Real", album(
            release("Real (Deluxe)", group = "g", date = "2011"),
            release("Real", group = "g", date = "2001"),
            release("Real (Undated)", group = "g", date = ""),
        ))
    }

    @Test fun `two albums are a doubt, and so are two singles`() {
        assertNull(album(release("One"), release("Two")))
        assertNull(album(release("One", "Single"), release("Two", "EP")))
    }

    @Test fun `a song on no album takes its only single`() {
        assertEquals("Song", album(release("Song", "Single", artist = "Maker")))
    }

    @Test fun `unofficial, untyped and other people's releases do not count`() {
        assertNull(album(release("Boot", status = "Bootleg"), release("Odd", type = ""), release("Tribute", artist = "Somebody")))
        assertNull(album())
    }
}
