package app.norppa.data.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `/search/albums` was measured against api-v2 while adding the Albums tab, and it answers with
 * playlist resources rather than a shape of their own: `set_type` is what separates an album from an
 * EP or a compilation, and a few keys (`label_name`, `public`, `purchase_url`) have no place in
 * [Playlist]. This is one real album, cut down to the fields the app reads, so a field whose type
 * drifts away from the resource fails here instead of emptying the tab at runtime.
 */
class PlaylistJsonTest {

    private val json = Json { ignoreUnknownKeys = true }

    private val album = """
        {
          "artwork_url": "https://i1.sndcdn.com/artworks-000678408265-9ekk0d-large.jpg",
          "created_at": "2020-02-01T21:48:00Z",
          "description": "",
          "duration": 3967450,
          "genre": "Techno",
          "id": 979441696,
          "is_album": true,
          "kind": "playlist",
          "label_name": "",
          "likes_count": 6649,
          "permalink_url": "https://soundcloud.com/lil-fiji/aphex-twin-selected-ambient-works",
          "public": true,
          "purchase_url": null,
          "release_date": "1992-11-06T00:00:00Z",
          "set_type": "album",
          "sharing": "public",
          "title": "Aphex Twin - Selected Ambient Works 85-92",
          "track_count": 1,
          "tracks": [
            { "id": 1924529201, "kind": "track", "title": "Xtal", "duration": 547178 }
          ],
          "user": { "id": 12345, "username": "LIL Fiji", "followers_count": 246114 }
        }
    """.trimIndent()

    @Test
    fun anAlbumIsAPlaylist() {
        val playlist = json.decodeFromString<Playlist>(album)

        assertEquals(979441696L, playlist.id)
        assertEquals("Aphex Twin - Selected Ambient Works 85-92", playlist.title)
        assertTrue(playlist.isAlbum)
        assertEquals(3967450L, playlist.duration)
        assertEquals(6649L, playlist.likes_count)
        assertEquals("1992-11-06T00:00:00Z", playlist.release_date)
        assertEquals("LIL Fiji", playlist.user?.username)
    }

    /** An album carries its whole track list, so the row can show a count without a second request. */
    @Test
    fun anAlbumCarriesItsTracks() {
        val playlist = json.decodeFromString<Playlist>(album)

        assertEquals(listOf("Xtal"), playlist.tracks?.map { it.title })
    }

    /** Album ids arrive as plain numbers; only generated playlists need the urn, and albums never do. */
    @Test
    fun anAlbumIsAddressedByItsId() {
        assertEquals("979441696", json.decodeFromString<Playlist>(album).routeKey)
    }
}
