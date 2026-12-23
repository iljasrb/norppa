package app.norppa.data.repo

import app.norppa.data.model.Comment

/** A comment and the moment it comes up while the track plays. */
data class CommentBubble(val atMs: Long, val comment: Comment)

/** Long enough to read a line, and never two at once. */
private const val SHOWN_MS = 4_500L

/** Comments made at nearly the same moment share it, and the most liked gets it. */
private const val TOGETHER_MS = 1_000L

fun bubblesOf(comments: List<Comment>): List<CommentBubble> {
    val timed = comments
        .filter { (it.timestamp ?: 0L) > 0L && !it.body.isNullOrBlank() && it.user != null }
        .sortedBy { it.timestamp }
    val bubbles = mutableListOf<CommentBubble>()
    var free = 0L
    timed.forEach { first ->
        val at = first.timestamp ?: return@forEach
        if (at < free) return@forEach
        val together = timed.filter { (it.timestamp ?: 0L) in at..at + TOGETHER_MS }
        bubbles += CommentBubble(at, together.maxBy { it.likes })
        free = at + SHOWN_MS
    }
    return bubbles
}

fun List<CommentBubble>.at(positionMs: Long): Comment? =
    lastOrNull { it.atMs <= positionMs }?.takeIf { positionMs < it.atMs + SHOWN_MS }?.comment
