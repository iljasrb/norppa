package app.norppa.data

import android.content.Context
import app.norppa.data.local.NorppaDb
import app.norppa.data.model.Track
import app.norppa.data.remote.SessionStore
import app.norppa.data.remote.profileKey
import app.norppa.data.repo.MusicRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal fun deeperTrack(uploads: List<Track>, artist: Long, known: Set<Long>, day: Long): Track? {
    val candidates = uploads.filter { track ->
        track.id > 0 && track.user?.id == artist && track.id !in known && track.title.isNotBlank() &&
            track.streamable && !track.isGoPlusLocked && track.media?.transcodings.orEmpty().any {
                it.snipped != true && !it.url.contains("/preview/") &&
                    it.format.protocol in setOf("hls", "progressive", "ctr-encrypted-hls")
            }
    }.distinctBy { it.id }
    return if (candidates.isEmpty()) null else candidates[Math.floorMod(day, candidates.size.toLong()).toInt()]
}

/** Remember only the chosen id and local date. The ordinary track cache owns the metadata. */
@Singleton
class DailyPick @Inject constructor(
    @ApplicationContext context: Context,
    private val session: SessionStore,
    private val db: NorppaDb,
    private val music: MusicRepository,
) {
    private val prefs = context.getSharedPreferences("daily_pick", Context.MODE_PRIVATE)
    private val lock = Mutex()

    fun erase(profile: Long) {
        prefs.edit().remove(profileKey("day", profile)).remove(profileKey("track", profile)).apply()
    }

    suspend fun forDay(date: LocalDate, recent: List<Track>, blocked: Set<Long>): Track? = withContext(Dispatchers.IO) {
        val profile = session.profile.value
        val day = date.toEpochDay()
        val dayKey = profileKey("day", profile)
        val trackKey = profileKey("track", profile)
        lock.withLock {
            val previous = prefs.getLong(trackKey, 0)
            if (prefs.getLong(dayKey, -1) == day) {
                val saved = db.track(previous)?.let(music::decodeCached)
                if (saved != null && saved.user?.id !in blocked) return@withLock saved
            }
            val artists = recent.mapNotNull { it.user?.id }.distinct().filter { it > 0 && it !in blocked }.take(5)
            if (artists.isEmpty()) return@withLock null
            val known = db.familiarTrackIds(profile).toHashSet()
            known.add(previous)
            recent.mapTo(known) { it.id }
            // Bound discovery to three catalog requests, even for an exhausted library.
            for (artist in artists.shuffled(kotlin.random.Random(day xor profile)).take(3)) {
                if (session.profile.value != profile) return@withLock null
                val pick = deeperTrack(music.userTracks(artist), artist, known, day) ?: continue
                music.cacheTracks(listOf(pick))
                if (session.profile.value != profile) return@withLock null
                prefs.edit().putLong(dayKey, day).putLong(trackKey, pick.id).apply()
                return@withLock pick
            }
            null
        }
    }
}
