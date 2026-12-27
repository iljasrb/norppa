package app.norppa.data.repo

import app.norppa.data.model.Track
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DevicePlaylistTest {
    private val first = SavedTrack(1, "One", url = "https://soundcloud.com/test/one")
    private val two = SavedTrack(2, "Two")
    private val old = DeviceList("Warm up", listOf(two, first), "original")

    @Test fun mergePreservesOrderAndKeysAndIsIdempotent() {
        val lists = listOf(DeviceList(" warm UP ", listOf(first.copy(title = "Other"), SavedTrack(3, "Three"))),
            DeviceList("Next", listOf(first, first), "original"))
        val (result, stats) = PlaylistFiles.merge(listOf(old), lists)
        assertEquals(Imported(1, 2, 2), stats)
        assertEquals(old.copy(tracks = old.tracks + SavedTrack(3, "Three")), result.first())
        assertNotEquals(old.key, result.last().key)
        assertEquals(result, PlaylistFiles.merge(result, lists).first)
    }

    @Test fun backupStripsSecretsAndRejectsFutureFormats() {
        val track = Track(1, title = "Song", track_authorization = "secret",
            permalink_url = first.url + "?token=secret", artwork_url = "https://example.org/secret")
        val backup = PlaylistFiles.encode(listOf(old.copy(tracks = listOf(SavedTrack.from(track))))).decodeToString()
        assertFalse(backup.contains("secret"))
        assertFalse(backup.contains(old.key))
        assertEquals(first.url, PlaylistFiles.decode(backup).single().tracks.single().url)
        assertTrue(runCatching { PlaylistFiles.decode(backup.replace("\"version\":1", "\"version\":9")) }.isFailure)
        assertTrue(runCatching { PlaylistFiles.decode(backup.replace("\"id\":1", "\"id\":-1")) }.isFailure)
    }

    @Test fun m3uAndPlainLinksOnlyResolveSoundCloudTracks() = runBlocking {
        val m3u = PlaylistFiles.m3u(old)
        val (list, skipped) = importLinks(m3u + "https://other.invalid/example/song\n", "test.m3u") {
            if (it.url == first.url) first else two
        }
        assertEquals(old.copy(key = ""), list)
        assertEquals(1, skipped)
        var calls = 0
        val (plain, _) = importLinks("One ${first.url}\n${first.url}?tracking=1", "Songs.txt") { calls++; first }
        assertEquals("Songs", plain.name)
        assertEquals(1, calls)
        assertEquals(1, PlaylistFiles.merge(emptyList(), listOf(plain)).second.duplicates)
    }
}
