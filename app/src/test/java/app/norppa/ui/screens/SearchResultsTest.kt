package app.norppa.ui.screens

import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.model.User
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tab row is the site's rather than ours, so its order and its labels are part of the feature;
 * and the four tabs load one at a time, so an answer has to land in the list its own tab draws and
 * leave the other three where they were.
 */
class SearchResultsTest {

    @Test
    fun theTabsAreTheSitesFourInItsOrder() {
        assertEquals(
            listOf("Tracks", "People", "Albums", "Playlists"),
            SearchCategory.entries.map { it.label },
        )
    }

    /** The tab row selects by `ordinal`, so the order above is also what a tab tap reports. */
    @Test
    fun eachTabHasItsOwnIndex() {
        assertEquals(listOf(0, 1, 2, 3), SearchCategory.entries.map { it.ordinal })
    }

    @Test
    fun anAnswerFillsTheListItsTabDraws() {
        val track = Track(id = 1, title = "Xtal")
        val person = User(id = 2, username = "aphextwin")
        val album = Playlist(id = 3, title = "Syro", isAlbum = true)
        val playlist = Playlist(id = 4, title = "Aphex Twin, a fan's picks")

        val state = SearchUiState()
            .withResults(SearchResults.Tracks(listOf(track)))
            .withResults(SearchResults.People(listOf(person)))
            .withResults(SearchResults.Albums(listOf(album)))
            .withResults(SearchResults.Playlists(listOf(playlist)))

        assertEquals(listOf(track), state.tracks)
        assertEquals(listOf(person), state.people)
        assertEquals(listOf(album), state.albums)
        assertEquals(listOf(playlist), state.playlists)
    }

    @Test
    fun oneTabLoadingLeavesTheOthersAlone() {
        val tracks = listOf(Track(id = 1), Track(id = 2))

        val state = SearchUiState(tracks = tracks).withResults(SearchResults.Playlists(emptyList()))

        assertEquals(tracks, state.tracks)
        assertTrue(state.playlists.isEmpty())
    }

    /** A tab that came back empty still knows which tab it is, or the screen would draw the wrong list. */
    @Test
    fun theAnswerDoesNotMoveTheUserOffTheirTab() {
        val state = SearchUiState(category = SearchCategory.ALBUMS)
            .withResults(SearchResults.Albums(emptyList()))

        assertEquals(SearchCategory.ALBUMS, state.category)
        assertTrue(state.albums.isEmpty())
    }
}
