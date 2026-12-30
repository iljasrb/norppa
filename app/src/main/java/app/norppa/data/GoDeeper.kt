package app.norppa.data

import android.content.Context
import app.norppa.data.local.NorppaDb
import app.norppa.data.model.Track
import app.norppa.data.remote.SessionStore
import app.norppa.data.remote.attempt
import app.norppa.data.remote.profileKey
import app.norppa.data.repo.MusicRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.scopes.ActivityRetainedScoped
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal fun deeperTrack(uploads: List<Track>, artist: Long, known: Set<Long>): Track? =
    uploads.filter { track ->
        track.id > 0 && track.user?.id == artist && track.id !in known && track.title.isNotBlank() &&
            track.streamable && !track.isGoPlusLocked && track.media?.transcodings.orEmpty().any {
                it.snipped != true && !it.url.contains("/preview/") &&
                    it.format.protocol in setOf("hls", "progressive", "ctr-encrypted-hls")
            }
    }.distinctBy { it.id }.randomOrNull()

internal fun rememberPick(previous: List<Long>, id: Long): List<Long> =
    (listOf(id) + previous).distinct().take(20)

@Singleton
class PickHistory @Inject constructor(@ApplicationContext context: Context) {
    // Keep the old file so the last daily recommendation also counts on upgrade.
    private val prefs = context.getSharedPreferences("daily_pick", Context.MODE_PRIVATE)

    fun recent(profile: Long): List<Long> {
        val saved = prefs.getString(profileKey("recent", profile), null)
        if (saved != null) return saved.split(',').mapNotNull(String::toLongOrNull)
        return listOf(prefs.getLong(profileKey("track", profile), 0)).filter { it > 0 }
    }

    fun save(profile: Long, ids: List<Long>) {
        prefs.edit().putString(profileKey("recent", profile), ids.joinToString(","))
            .remove(profileKey("day", profile)).remove(profileKey("track", profile)).apply()
    }

    fun erase(profile: Long) {
        prefs.edit().remove(profileKey("recent", profile))
            .remove(profileKey("day", profile)).remove(profileKey("track", profile)).apply()
    }
}

/** Survives navigation and configuration changes, but a fresh app launch starts a new pick. */
@ActivityRetainedScoped
class GoDeeper @Inject constructor(
    private val session: SessionStore,
    private val history: PickHistory,
    private val db: NorppaDb,
    private val music: MusicRepository,
) {
    private val lock = Mutex()
    private val current = mutableMapOf<Long, Track>()

    suspend fun pick(profile: Long, recent: List<Track>, blocked: Set<Long>, rotate: Boolean): Track? =
        withContext(Dispatchers.IO) {
            lock.withLock {
                if (session.profile.value != profile) return@withLock null
                val previous = history.recent(profile)
                val shown = current[profile]?.takeIf { it.id == previous.firstOrNull() && it.user?.id !in blocked }
                if (!rotate && shown != null) return@withLock shown
                val artists = recent.mapNotNull { it.user?.id }.distinct().filter { it > 0 && it !in blocked }.take(5)
                if (artists.isNotEmpty()) {
                    val known = db.familiarTrackIds(profile).toHashSet()
                    known.addAll(previous)
                    recent.mapTo(known) { it.id }
                    // Bound discovery to three catalog requests, even for an exhausted library.
                    for (artist in artists.shuffled().take(3)) {
                        if (session.profile.value != profile) return@withLock null
                        val uploads = attempt { music.userTracks(artist) } ?: continue
                        val pick = deeperTrack(uploads, artist, known) ?: continue
                        music.cacheTracks(listOf(pick))
                        if (session.profile.value != profile) return@withLock null
                        history.save(profile, rememberPick(previous, pick.id))
                        current[profile] = pick
                        return@withLock pick
                    }
                }
                // A failed refresh should leave the existing card intact. Retry on reconnect.
                shown ?: previous.firstOrNull()?.let { db.track(it) }?.let(music::decodeCached)
                    ?.takeIf { it.user?.id !in blocked }
            }
        }
}
