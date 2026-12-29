package app.norppa.playback

import android.util.Log
import app.norppa.data.LastPlayedStore
import app.norppa.data.PlayStart
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.remote.SessionStore
import app.norppa.data.remote.attempt
import app.norppa.data.repo.MusicRepository
import app.norppa.di.ApplicationScope
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Files every play in the listening history and counts how much of it was heard.
 *
 * Touched from the main thread only, like the scrobbler it stands beside; only the writing is not.
 */
@Singleton
class PlayLog @Inject constructor(
    private val music: MusicRepository,
    private val session: SessionStore,
    private val lastPlayed: LastPlayedStore,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private class Play(val trackId: Long) {
        /** Null when the play could not be filed. */
        val row = CompletableDeferred<Long?>()
        var listenedMs = 0L
        var savedMs = 0L
        var positionMs = 0L
    }

    private var current: Play? = null

    /** [from] is the playlist, album or mix the track was played from. */
    fun started(track: Track, from: Playlist?, positionMs: Long = 0L) {
        save()
        val play = Play(track.id).also { it.positionMs = positionMs }
        current = play
        val started = PlayStart(session.profile.value, track, from)
        lastPlayed.remember(started)
        scope.launch(Dispatchers.IO) {
            val row = attempt { music.markPlayed(started) }
            if (row == null) Log.w("NorppaPlays", "play of ${track.id} was not filed")
            play.row.complete(row)
        }
    }

    fun sample(track: Track?, positionMs: Long) {
        val play = current?.takeIf { it.trackId == track?.id } ?: return
        val step = positionMs - play.positionMs
        play.positionMs = positionMs
        // A longer step is a seek, not listening.
        if (step in 1..MAX_STEP_MS) play.listenedMs += step
        // Seldom: every save wakes up whatever is showing the history.
        val due = if (play.savedMs == 0L) FIRST_SAVE_MS else SAVE_EVERY_MS
        if (play.listenedMs - play.savedMs >= due) save()
    }

    /** Also called when playback pauses, which may be the last this process hears of it. */
    fun save() {
        val play = current ?: return
        val listened = play.listenedMs
        if (listened == play.savedMs) return
        play.savedMs = listened
        scope.launch(Dispatchers.IO) {
            play.row.await()?.let { row -> attempt { music.setListened(row, listened) } }
        }
    }

    private companion object {
        /** The player is sampled twice a second; a receiver may take a few seconds to report. */
        const val MAX_STEP_MS = 5_000L
        const val FIRST_SAVE_MS = 30_000L
        const val SAVE_EVERY_MS = 120_000L
    }
}
