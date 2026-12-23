package app.norppa.data.stats

import app.norppa.data.local.MixRow
import app.norppa.data.local.NorppaDb
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

private const val DAY_MS = 24 * 60 * 60_000L

/** Lists that fill themselves from what was liked and played on this device. */
enum class SmartMix(val route: String, val title: String, val description: String) {
    MOST_PLAYED("most-played", "Most played", "The tracks you come back to"),
    FORGOTTEN("forgotten", "Forgotten favourites", "Liked, but not played for three months"),
    RECENTLY_LIKED("recently-liked", "Recently liked", "Your likes of the last 30 days"),
    NEVER_PLAYED("never-played", "Never played", "Liked, but not played on this device yet"),
    ;

    /** Without the tracks of blocked artists. */
    fun rows(db: NorppaDb): Flow<List<MixRow>> = combine(all(db), db.blockedTrackIds()) { rows, blocked ->
        if (blocked.isEmpty()) rows else blocked.toHashSet().let { out -> rows.filter { it.id !in out } }
    }

    private fun all(db: NorppaDb, now: Long = System.currentTimeMillis()): Flow<List<MixRow>> = when (this) {
        MOST_PLAYED -> db.mostPlayed()
        FORGOTTEN -> db.likedButNotPlayedSince(now - 90 * DAY_MS)
        RECENTLY_LIKED -> db.likedSince(now - 30 * DAY_MS)
        NEVER_PLAYED -> db.likedButNeverPlayed()
    }

    companion object {
        fun of(route: String?): SmartMix? = entries.firstOrNull { it.route == route }
    }
}
