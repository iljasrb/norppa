package app.norppa.data.repo

import app.norppa.data.local.LikedStamp
import app.norppa.data.model.Collection
import app.norppa.data.model.LikeItem
import app.norppa.data.model.Track
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LikeSnapshotTest {
    private val local = listOf(LikedStamp(1, 1), LikedStamp(2, 1), LikedStamp(3, 10))
    private fun page(next: String?) = Collection(listOf(LikeItem(track = Track(id = 1))), next)

    @Test fun failedFirstPageHasNoSnapshot() = runBlocking {
        assertNull(readLikes({ error("offline") }, { error("unexpected") }))
    }

    @Test fun timeoutKeepsUnseenLikes() = runBlocking {
        val partial = readLikes({ page("next") }, { error("timeout") })!!
        assertEquals(1, partial.items.size)
        assertTrue(partial.removed(local, 10).isEmpty())
    }

    @Test fun onlyAnActualEndOnPageFiveAllowsDeletion() = runBlocking {
        for (more in listOf(false, true)) {
            var count = 1
            val result = readLikes({ page("next") }) {
                count++
                page(if (count < 5 || more) "next" else null)
            }!!
            assertEquals(5, count)
            assertEquals(if (more) emptyList() else listOf(2L), result.removed(local, 10))
        }
    }

    @Test fun emptyLibraryStillRespectsRecentWrites() = runBlocking {
        val result = readLikes({ Collection() }) { error("unexpected") }!!
        assertEquals(listOf(1L, 2L), result.removed(local, 10))
    }
}
