package app.norppa.data.scrobble

import android.util.Log
import app.norppa.data.SettingsStore
import app.norppa.data.model.Track
import app.norppa.data.repo.MusicRepository
import app.norppa.di.ApplicationScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Collections
import java.util.LinkedHashSet
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Turns playback into scrobbles.
 *
 * The accounting is deliberately dumb: [sample] is called on the playback ticker, and only the part of
 * a position step that looks like a tick is counted as listening. A pause stops the samples, a seek
 * shows up as a step that is too big (or negative) to count, and neither can inflate a play.
 *
 * A scrobble is submitted once, when [settings]'s threshold has been reached — by default half the
 * track, at most four minutes, which is Last.fm's rule. Tracks under thirty seconds never count.
 * What happens to it from there is [ScrobbleOutbox]'s business.
 */
@Singleton
class Scrobbler @Inject constructor(
    private val accounts: ScrobbleAccountStore,
    private val smartScrobble: TrackNormalizer,
    private val composer: ScrobbleComposer,
    private val outbox: ScrobbleOutbox,
    private val settings: SettingsStore,
    private val music: MusicRepository,
    @ApplicationScope private val scope: CoroutineScope,
) {

    // Touched from the main thread only: PlaybackConnection's listener and ticker.
    private var current: Track? = null
    private var playedMs = 0L
    private var lastPositionMs = 0L
    private var startedAt = 0L
    private var submitted = false
    private var nowPlayingSent = false
    private var catalogueWarmup: Job? = null

    /** Called when the player moves to another track, and with null when nothing is playing. */
    fun onTrackChanged(track: Track?) {
        if (current?.id == track?.id && current != null) return
        startNewPlay(track)
    }

    private fun startNewPlay(track: Track?) {
        if (current != null) finishCurrent()
        if (!submitted) catalogueWarmup?.cancel()
        catalogueWarmup = null
        current = track
        playedMs = 0L
        lastPositionMs = 0L
        startedAt = 0L
        submitted = false
        nowPlayingSent = false
    }

    /** The mix that [chapters] belong to. */
    private var mixId: Long? = null
    private var chapters: List<Pair<Long, Track?>> = emptyList()

    private fun chaptersOf(track: Track): List<Pair<Long, Track?>> {
        if (!settings.scrobbleChapters.value) return emptyList()
        if (mixId != track.id) {
            mixId = track.id
            chapters = chapterTracks(track)
        }
        return chapters
    }

    /** The track out of [mix] that is scrobbled at [positionMs]; null when the mix is scrobbled as a whole. */
    fun partAt(mix: Track, positionMs: Long): Track? =
        chaptersOf(mix).lastOrNull { it.first <= positionMs }?.second

    /**
     * One tick of playback. [positionMs] and [durationMs] are the player's; [track] is what the queue
     * says is playing, which is what the metadata comes from. A mix may stand for the tracks in it.
     */
    fun sample(track: Track?, isPlaying: Boolean, positionMs: Long, durationMs: Long) {
        val chapters = track?.let(::chaptersOf).orEmpty()
        if (chapters.isEmpty()) return count(track, isPlaying, positionMs, durationMs)
        val chapter = chapters.lastOrNull { it.first <= positionMs }
        val (start, part) = chapter ?: (0L to null)
        count(part, isPlaying, positionMs - start, part?.duration ?: 0L)
    }

    private fun count(track: Track?, isPlaying: Boolean, positionMs: Long, durationMs: Long) {
        if (track == null) {
            onTrackChanged(null)
            return
        }
        if (current?.id != track.id) {
            startNewPlay(track)
        } else if (positionMs + TICK_MS < lastPositionMs) {
            // Repeated on purpose, or dragged back to the start: that is a new play of the same track,
            // not a seek inside the old one.
            startNewPlay(track)
        }
        if (!isPlaying) {
            lastPositionMs = positionMs
            return
        }
        if (startedAt == 0L) startedAt = System.currentTimeMillis() / 1000
        val delta = positionMs - lastPositionMs
        lastPositionMs = positionMs
        if (delta in 1..TICK_MS) playedMs += delta
        // The master switch gates the whole feature: off means nothing is sent at all.
        if (!settings.scrobblingEnabled.value) {
            catalogueWarmup?.cancel()
            catalogueWarmup = null
            return
        }
        if (settings.sendNowPlaying.value && !nowPlayingSent) {
            nowPlayingSent = true
            sendNowPlaying(track)
        }
        val duration = track.playedLengthMs().takeIf { it > 0 } ?: durationMs
        if (submitted || duration < MIN_TRACK_MS) return
        if (playedMs >= thresholdMs(duration)) {
            submitted = true
            send(track, startedAt)
        } else if (playedMs >= CATALOGUE_WARMUP_MS && catalogueWarmup == null &&
            settings.smartScrobble.value && outbox.hasDestination()
        ) {
            catalogueWarmup = scope.launch(Dispatchers.IO) {
                try {
                    smartScrobble.normalize(track, allowNetwork = true)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failed: Exception) {
                    Log.d(TAG, "MusicBrainz lookup failed for ${track.id}", failed)
                } finally {
                    _answered.update { it + 1 }
                }
            }
        }
    }

    private fun finishCurrent() {
        val track = current ?: return
        if (!settings.scrobblingEnabled.value) return
        if (submitted || startedAt == 0L) return
        val duration = track.playedLengthMs()
        if (duration >= MIN_TRACK_MS && playedMs >= thresholdMs(duration)) {
            submitted = true
            send(track, startedAt)
        }
    }

    /** Half the track by default, never more than the configured cap. */
    private fun thresholdMs(durationMs: Long): Long =
        scrobbleThresholdMs(durationMs, settings.scrobblePercent.value, settings.scrobbleCapMinutes.value)

    private fun sendNowPlaying(track: Track) {
        if (!outbox.hasDestination()) return
        scope.launch(Dispatchers.IO) {
            // No lookup for now-playing: it should appear the moment the track does.
            composer.compose(track, startedAt = 0, allowNetwork = false, logDecision = true)
                ?.let { outbox.nowPlaying(it) }
        }
    }

    private fun send(track: Track, startedAt: Long) {
        scope.launch(Dispatchers.IO) {
            // A track out of a mix is known nowhere else, and correcting it later needs it.
            if (track.isChapter) music.cacheTracks(listOf(track))
            outbox.submit(track, startedAt)
        }
    }

    /**
     * The answer the catalogue gave most recently, as a counter. The player watches it so that a sheet
     * which was open while MusicBrainz was being asked redraws itself when the verdict lands.
     */
    private val _answered = MutableStateFlow(0)
    val answered: StateFlow<Int> = _answered.asStateFlow()

    /** The track MusicBrainz is being asked about right now, if any — the wave turns for it. */
    @Volatile private var askingFor: Long? = null

    /**
     * Tracks already taken to the catalogue in this session. A miss is remembered for a week anyway;
     * this only stops the same thin reading from being asked twice while the sheet is open.
     */
    private val asked = Collections.synchronizedSet(LinkedHashSet<Long>())

    /**
     * What a scrobble of [track] would carry right now, for the player's info sheet.
     *
     * The reading itself is local and free. When smart scrobbling is on and that reading is thin, the
     * bounded MusicBrainz dialogue is started in the background — the sheet shows the wave turning
     * while it runs, and [answered] ticks when the verdict is on file. A track that would not be
     * scrobbled at all (no usable artist or title) answers null, and the sheet then says nothing.
     */
    suspend fun preview(track: Track): ScrobblePreview? {
        val audio = composer.compose(track, startedAt = 0, allowNetwork = false) ?: return null
        val smart = settings.smartScrobble.value && settings.scrobblingEnabled.value
        val trace = if (smart) smartScrobble.trace(track) else null
        val asking = trace != null && askQuietly(track, trace)
        val asks = trace?.wantsCatalogue == true
        return ScrobblePreview(
            artist = audio.artist,
            title = audio.title,
            smart = smart,
            // Only while nothing has been heard yet: once this sheet has asked about this track — the
            // wave turned and the answer, verdict or no verdict, is on file — the note would be saying
            // something is still coming when it has already come.
            pending = smart && asks && !asking && track.id !in asked,
            trace = trace?.copy(asking = asking),
            connected = accounts.accounts.value.any { it.enabled && it.connected },
            leadArtist = audio.leadArtist,
            doubtful = smart && audio.doubtful && trace?.corrected != true,
            chapters = if (settings.scrobbleChapters.value) chapterTracks(track).count { it.second != null } else 0,
        )
    }

    /** Other ways to read [track], for a listener who doubts the one it got. */
    suspend fun alternatives(track: Track): List<Pair<String, String>> = smartScrobble.alternatives(track)

    /**
     * Start the dialogue for a thin reading, once, and report whether it is now running. The request
     * lives in the application scope, so closing the sheet does not throw its answer away.
     */
    private fun askQuietly(track: Track, trace: ScrobbleTrace): Boolean {
        if (!trace.wantsCatalogue) return askingFor == track.id
        if (askingFor == track.id) return true
        if (!asked.add(track.id)) return false
        if (asked.size > 512) asked.clear()
        askingFor = track.id
        scope.launch(Dispatchers.IO) {
            try {
                val identity = smartScrobble.normalize(track, allowNetwork = true)
                Log.d(TAG, "asked MusicBrainz about ${track.id}: ${identity.artist} - ${identity.title}")
            } catch (error: Throwable) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                Log.d(TAG, "MusicBrainz was not asked about ${track.id}: ${error.message}")
            } finally {
                if (askingFor == track.id) askingFor = null
                _answered.update { it + 1 }
            }
        }
        return true
    }

    /**
     * A listener typed the right artist and title in the player. It is remembered against the track,
     * forever, and the sheet is told to redraw.
     */
    suspend fun correct(track: Track, artist: String, title: String) {
        smartScrobble.rememberFix(track, artist, title)
        // The dialogue's answer for this track is now stale in every direction.
        askingFor = null
        outbox.rewriteWaiting(track.id)
        _answered.update { it + 1 }
    }

    /** Take a correction back: the parser gets the track again. */
    suspend fun forgetCorrection(trackId: Long) {
        smartScrobble.forgetFix(trackId)
        asked.remove(trackId)
        outbox.rewriteWaiting(trackId)
        _answered.update { it + 1 }
    }

    /**
     * Forget what the catalogue said: every cached verdict and every remembered spelling, plus the
     * tracks this session considered already asked. The next play starts the conversation again.
     *
     * A listener's own correction is not a cached answer and survives this.
     */
    suspend fun forgetSmartScrobbleCache() {
        smartScrobble.forgetLearned()
        asked.clear()
        askingFor = null
        _answered.update { it + 1 }
    }

    private companion object {
        const val TAG = "NorppaScrobble"

        /** One position step this short is a tick of the player, not a jump. */
        const val TICK_MS = 2_000L

        /** Last.fm's floor: a play shorter than this is never a scrobble. */
        const val MIN_TRACK_MS = 30_000L
        const val CATALOGUE_WARMUP_MS = 8_000L
    }
}
