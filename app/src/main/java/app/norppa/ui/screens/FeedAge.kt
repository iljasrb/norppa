package app.norppa.ui.screens

import app.norppa.data.model.FeedPost
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

enum class FeedAge(val label: String) {
    TODAY("Today"),
    YESTERDAY("Yesterday"),
    THIS_WEEK("Past week"),
    THIS_MONTH("Past month"),
    EARLIER("Earlier"),
}

fun feedAge(postedAt: String?, zone: ZoneId, today: LocalDate): FeedAge {
    val day = postedAt?.let { runCatching { OffsetDateTime.parse(it).atZoneSameInstant(zone).toLocalDate() }.getOrNull() }
        ?: return FeedAge.EARLIER
    return when {
        // A phone whose clock is behind the server's still calls it today.
        day >= today -> FeedAge.TODAY
        day == today.minusDays(1) -> FeedAge.YESTERDAY
        day > today.minusDays(7) -> FeedAge.THIS_WEEK
        day > today.minusMonths(1) -> FeedAge.THIS_MONTH
        else -> FeedAge.EARLIER
    }
}

/** The posts under their headings. The order within one is the order they came in. */
fun List<FeedPost>.byAge(
    zone: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zone),
): List<Pair<FeedAge, List<FeedPost>>> =
    groupBy { feedAge(it.postedAt, zone, today) }.toSortedMap().map { it.key to it.value }
