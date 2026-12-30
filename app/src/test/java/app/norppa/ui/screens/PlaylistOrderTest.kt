package app.norppa.ui.screens

import org.junit.Assert.*
import org.junit.Test
import app.norppa.data.repo.checkedPlaylistOrder

class PlaylistOrderTest {
    @Test fun remoteEditsRejectStaleAndIncompleteOrders() {
        val current = listOf(1L, 2L, 3L)
        val moved = listOf(2L, 1L, 3L)
        assertEquals(moved, checkedPlaylistOrder(current, current, moved))
        assertNull(checkedPlaylistOrder(current.reversed(), current, moved))
        assertNull(checkedPlaylistOrder(current, current, moved.dropLast(1)))
        assertNull(checkedPlaylistOrder(current, current, listOf(2L, 1L, 1L)))
    }

    @Test fun longDragPreservesHiddenSlots() {
        val all = listOf(1L, 9L, 2L, 3L, 4L)
        val visible = listOf(1L, 2L, 3L, 4L)
        assertEquals(listOf(2L, 9L, 3L, 4L, 1L), movedTrackIds(all, visible, 0, 3))
        assertEquals(listOf(4L, 9L, 1L, 2L, 3L), movedTrackIds(all, visible, 3, -3))
    }

    @Test fun hiddenTracksAndDuplicatesStayInThePlaylist() {
        val all = listOf(1L, 9L, 2L, 1L)
        val rows = listOf(1L, 2L, 1L)
        assertEquals(listOf(2L, 9L, 1L, 1L), movedTrackIds(all, rows, 0, 1))
        assertEquals(listOf(1L, 9L, 1L, 2L), movedTrackIds(all, rows, 2, -1))
        assertNull(movedTrackIds(all, rows, 0, -1))
        assertNull(movedTrackIds(all, rows, 2, 1))
        assertNull(movedTrackIds(all, listOf(2L, 1L, 1L), 0, 1))
    }
}
