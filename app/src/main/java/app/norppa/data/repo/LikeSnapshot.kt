package app.norppa.data.repo

import app.norppa.data.local.LikedStamp
import app.norppa.data.model.Collection
import app.norppa.data.model.LikeItem
import app.norppa.data.remote.attempt

/** A missing page says nothing about likes on that page. Only the server can signal the end. */
internal class LikeSnapshot(val items: List<LikeItem>, val complete: Boolean) {
    fun removed(local: List<LikedStamp>, staleBefore: Long): List<Long> {
        if (!complete) return emptyList()
        val remote = items.mapNotNullTo(HashSet()) { it.track?.id }
        return local.filter { it.likedAt < staleBefore && it.id !in remote }.map { it.id }
    }
}

internal suspend fun readLikes(
    first: suspend () -> Collection<LikeItem>,
    next: suspend (String) -> Collection<LikeItem>?,
): LikeSnapshot? {
    var page = attempt { first() } ?: return null
    val items = page.collection.toMutableList()
    repeat(4) {
        val url = page.next_href ?: return LikeSnapshot(items, complete = true)
        page = attempt { next(url) } ?: return LikeSnapshot(items, complete = false)
        items += page.collection
    }
    return LikeSnapshot(items, complete = page.next_href == null)
}
