package app.norppa.ui.components

import java.time.OffsetDateTime

/**
 * How long ago something was posted, in the compact form the rest of the app uses: `now`, `5m`, `3h`,
 * `2d`, `3w`, `5mo`, `2y`.
 *
 * SoundCloud states a comment's `createdAt` as `2026-11-30T20:54:23.000Z`, and its api-v2 twin as
 * `created_at` in the same shape, so one parser reads either. Null comes back when the date is
 * missing or unreadable, and the caller shows nothing: a comment with no date is better than one
 * claiming a wrong date.
 */
fun formatAge(iso: String?, now: Long = System.currentTimeMillis()): String? {
    val at = iso
        ?.takeIf { it.isNotBlank() }
        ?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }
        ?: return null
    return ageAt(at, now)
}

/**
 * The same compact age for a moment the app recorded itself — a play in the history, in milliseconds
 * since the epoch. No parsing, so there is nothing to fail.
 */
fun ageAt(epochMs: Long, now: Long = System.currentTimeMillis()): String {
    // A clock that moved backwards would otherwise print a negative age.
    val seconds = ((now - epochMs) / 1000).coerceAtLeast(0)
    return when {
        seconds < 60 -> "now"
        seconds < 3_600 -> "${seconds / 60}m"
        seconds < 86_400 -> "${seconds / 3_600}h"
        seconds < 604_800 -> "${seconds / 86_400}d"
        seconds < 2_592_000 -> "${seconds / 604_800}w"
        seconds < 31_536_000 -> "${seconds / 2_592_000}mo"
        else -> "${seconds / 31_536_000}y"
    }
}
