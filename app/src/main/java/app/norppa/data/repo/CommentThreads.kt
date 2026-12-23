package app.norppa.data.repo

import app.norppa.data.model.Comment

enum class CommentSort { NEWEST, TOP, MOMENT }

/** Newest first is how they arrive, with what was just posted in front. */
fun List<Comment>.sortedFor(sort: CommentSort): List<Comment> = when (sort) {
    CommentSort.NEWEST -> this
    CommentSort.TOP -> sortedByDescending { it.likes }
    // Without a moment they belong to the track as a whole, and come last.
    CommentSort.MOMENT -> sortedBy { comment -> comment.timestamp?.takeIf { it > 0L } ?: Long.MAX_VALUE }
}

/** The comment or reply with this [id], changed. */
fun List<Comment>.changing(id: Long, change: (Comment) -> Comment): List<Comment> = map { comment ->
    when {
        comment.id == id -> change(comment)
        comment.replies.any { it.id == id } -> comment.copy(replies = comment.replies.changing(id, change))
        else -> comment
    }
}

/** Without the comment or reply with this [id]. */
fun List<Comment>.without(id: Long): List<Comment> = filterNot { it.id == id }.map { comment ->
    if (comment.replies.none { it.id == id }) comment
    else comment.copy(replies = comment.replies.filterNot { it.id == id }, replyCount = (comment.replyCount - 1).coerceAtLeast(0))
}

/** With [reply] at the end of the thread under [parentId]. */
fun List<Comment>.replying(parentId: Long, reply: Comment): List<Comment> = changing(parentId) {
    it.copy(replies = it.replies + reply, replyCount = it.replyCount + 1)
}
