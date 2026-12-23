package app.norppa.data.repo

import app.norppa.data.model.Comment
import app.norppa.data.model.User
import org.junit.Assert.assertEquals
import org.junit.Test

class TimedCommentsTest {
    private fun comment(id: Long, at: Long?, likes: Int = 0, body: String? = "x") =
        Comment(id = id, body = body, timestamp = at, user = User(id = 1), likes = likes)

    @Test fun `one at a time, each for as long as it takes to read`() {
        val bubbles = bubblesOf(listOf(comment(3, 12_000), comment(1, 1_000), comment(2, 4_000), comment(4, null), comment(5, 9_000, body = " ")))
        assertEquals(listOf(1L, 3L), bubbles.map { it.comment.id })
        assertEquals(listOf(null, 1L, 1L, null, 3L), listOf(999L, 1_000L, 5_499L, 5_500L, 12_100L).map { bubbles.at(it)?.id })
    }

    @Test fun `of those made together the most liked`() =
        assertEquals(2L, bubblesOf(listOf(comment(1, 1_000), comment(2, 1_400, likes = 3), comment(3, 1_900, likes = 1))).single().comment.id)
}
