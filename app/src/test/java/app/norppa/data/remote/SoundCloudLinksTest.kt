package app.norppa.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Every shape SoundCloud hands out, and the shapes it does not: the intent filter registers for the
 * whole of soundcloud.com, so this parser is the only thing standing between the chooser and a
 * screen that could never fill.
 */
class SoundCloudLinksTest {

    @Test
    fun readsATrack() {
        assertEquals(
            SoundCloudLink.Track("https://soundcloud.com/odesza/muzak-kier-hymn-odesza"),
            SoundCloudLinks.parse("https://soundcloud.com/odesza/muzak-kier-hymn-odesza"),
        )
    }

    @Test
    fun readsAnArtist() {
        assertEquals(
            SoundCloudLink.User("https://soundcloud.com/odesza"),
            SoundCloudLinks.parse("https://soundcloud.com/odesza"),
        )
    }

    @Test
    fun readsAPlaylistAndAnAlbumTheSameWay() {
        // SoundCloud files an album under /sets/ too; only the payload's is_album tells them apart,
        // and both open the same screen.
        assertEquals(
            SoundCloudLink.Playlist("https://soundcloud.com/odesza/sets/in-return-10-year-anniversary"),
            SoundCloudLinks.parse("https://soundcloud.com/odesza/sets/in-return-10-year-anniversary"),
        )
    }

    @Test
    fun readsAShortLink() {
        assertEquals(
            SoundCloudLink.ShortLink("https://on.soundcloud.com/AbCdEf123"),
            SoundCloudLinks.parse("https://on.soundcloud.com/AbCdEf123"),
        )
    }

    @Test
    fun acceptsThePrefixedHostsAndPlainHttp() {
        assertEquals(
            SoundCloudLink.User("https://soundcloud.com/odesza"),
            SoundCloudLinks.parse("http://www.soundcloud.com/odesza"),
        )
        assertEquals(
            SoundCloudLink.Track("https://soundcloud.com/odesza/muzak-kier-hymn-odesza"),
            SoundCloudLinks.parse("https://m.soundcloud.com/odesza/muzak-kier-hymn-odesza"),
        )
        assertEquals(
            SoundCloudLink.Track("https://soundcloud.com/odesza/muzak-kier-hymn-odesza"),
            SoundCloudLinks.parse("http://soundcloud.com/odesza/muzak-kier-hymn-odesza"),
        )
    }

    @Test
    fun acceptsTheSoundCloudScheme() {
        assertEquals(
            SoundCloudLink.User("https://soundcloud.com/odesza"),
            SoundCloudLinks.parse("soundcloud://soundcloud.com/odesza"),
        )
    }

    @Test
    fun dropsTrackingAndTheFragment() {
        // The clipboard button in the web player appends ?si=…, and the player itself adds #t=….
        assertEquals(
            SoundCloudLink.Track("https://soundcloud.com/odesza/muzak-kier-hymn-odesza"),
            SoundCloudLinks.parse(
                "https://soundcloud.com/odesza/muzak-kier-hymn-odesza?si=abc123&utm_source=clipboard#t=30",
            ),
        )
    }

    @Test
    fun ignoresATrailingSlashAndSurroundingSpace() {
        assertEquals(
            SoundCloudLink.User("https://soundcloud.com/odesza"),
            SoundCloudLinks.parse("  https://soundcloud.com/odesza/  "),
        )
    }

    @Test
    fun keepsThePathCaseAndEncoding() {
        assertEquals(
            SoundCloudLink.Playlist("https://soundcloud.com/odesza/sets/My%20Set"),
            SoundCloudLinks.parse("https://soundcloud.com/odesza/sets/My%20Set"),
        )
    }

    @Test
    fun rejectsOtherHosts() {
        assertNull(SoundCloudLinks.parse("https://example.com/odesza"))
        assertNull(SoundCloudLinks.parse("https://soundcloud.com.evil.example/odesza"))
        assertNull(SoundCloudLinks.parse("https://notsoundcloud.com/odesza"))
        // api-v2 and the CDN are not the site.
        assertNull(SoundCloudLinks.parse("https://api-v2.soundcloud.com/tracks/2068581260"))
        assertNull(SoundCloudLinks.parse("https://i1.sndcdn.com/artworks-abc-large.jpg"))
    }

    @Test
    fun rejectsOtherSchemes() {
        assertNull(SoundCloudLinks.parse("javascript:alert(1)"))
        assertNull(SoundCloudLinks.parse("file:///sdcard/music.mp3"))
        assertNull(SoundCloudLinks.parse("content://media/external/audio/1"))
        assertNull(SoundCloudLinks.parse("intent://soundcloud.com/odesza#Intent;end"))
        // No scheme at all: a bare host is not a VIEW data URI.
        assertNull(SoundCloudLinks.parse("soundcloud.com/odesza"))
        assertNull(SoundCloudLinks.parse("//soundcloud.com/odesza"))
    }

    @Test
    fun rejectsNothingAtAll() {
        assertNull(SoundCloudLinks.parse(""))
        assertNull(SoundCloudLinks.parse("   "))
        assertNull(SoundCloudLinks.parse("not a link"))
        assertNull(SoundCloudLinks.parse("https://soundcloud.com"))
        assertNull(SoundCloudLinks.parse("https://soundcloud.com/"))
    }

    @Test
    fun rejectsPagesWithNoObjectBehindThem() {
        assertNull(SoundCloudLinks.parse("https://soundcloud.com/you/likes"))
        assertNull(SoundCloudLinks.parse("https://soundcloud.com/discover"))
        assertNull(SoundCloudLinks.parse("https://soundcloud.com/search?q=odesza"))
        assertNull(SoundCloudLinks.parse("https://soundcloud.com/odesza/tracks"))
        assertNull(SoundCloudLinks.parse("https://soundcloud.com/odesza/sets"))
        assertNull(SoundCloudLinks.parse("https://soundcloud.com/odesza/albums"))
    }

    @Test
    fun rejectsShapesSoundCloudDoesNotUse() {
        assertNull(SoundCloudLinks.parse("https://soundcloud.com/odesza/muzak/extra"))
        assertNull(SoundCloudLinks.parse("https://soundcloud.com/odesza/sets/a/b"))
        assertNull(SoundCloudLinks.parse("https://on.soundcloud.com/"))
        assertNull(SoundCloudLinks.parse("https://on.soundcloud.com/a/b"))
    }
}
