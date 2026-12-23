package app.norppa.data.repo

import app.norppa.data.model.Comment
import org.junit.Assert.assertEquals
import org.junit.Test

class CommentThreadsTest {
    private val thread = Comment(id = 2, timestamp = 500, likes = 4, replies = listOf(Comment(id = 20), Comment(id = 21)), replyCount = 5)
    private val all = listOf(Comment(id = 1, timestamp = 900, likes = 1), thread, Comment(id = 3, likes = 9))

    private fun ids(sort: CommentSort) = all.sortedFor(sort).map { it.id }

    @Test fun orders() {
        assertEquals(listOf(1L, 2L, 3L), ids(CommentSort.NEWEST))
        assertEquals(listOf(3L, 2L, 1L), ids(CommentSort.TOP))
        assertEquals(listOf(2L, 1L, 3L), ids(CommentSort.MOMENT))
    }

    @Test fun `replies are changed, removed and added in their thread`() {
        assertEquals(7, all.changing(21) { it.copy(likes = 7) }[1].replies[1].likes)
        assertEquals(9, all.changing(1) { it.copy(likes = 9) }[0].likes)
        val fewer = all.without(20)[1]
        assertEquals(listOf(21L) to 4, fewer.replies.map { it.id } to fewer.replyCount)
        assertEquals(listOf(1L, 3L), all.without(2).map { it.id })
        val more = all.replying(2, Comment(id = -1))[1]
        assertEquals(listOf(20L, 21L, -1L) to 6, more.replies.map { it.id } to more.replyCount)
    }
}
