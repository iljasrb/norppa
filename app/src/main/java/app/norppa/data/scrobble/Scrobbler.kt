package app.norppa.data.scrobble

import app.norppa.data.SettingsStore
import app.norppa.data.model.Track
import app.norppa.data.repo.MusicRepository
import app.norppa.di.ApplicationScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Turns playback into scrobbles.
 *
 * [sample] is called on the playback ticker, and [PlayCount] turns the positions into time heard.
 *
 * A scrobble is submitted once, when [settings]'s threshold has been reached — by default half the
 * track, at most four minutes, which is Last.fm's rule. Tracks under thirty seconds never count.
 * What happens to it from there is [ScrobbleOutbox]'s business.
 */
@Singleton
class Scrobbler @Inject constructor(
    private val recordings: RecordingResolver,
    private val smartScrobble: TrackNormalizer,
    private val composer: ScrobbleComposer,
    private val outbox: ScrobbleOutbox,
    private val settings: SettingsStore,
    private val music: MusicRepository,
    @ApplicationScope private val scope: CoroutineScope,
) {

    // Touched from the main thread only: PlaybackConnection's listener and ticker.
    private var current: Track? = null
    private var play = PlayCount()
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
        play = PlayCount()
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
        if (current?.id != track.id || play.startsAgainAt(positionMs)) startNewPlay(track)
        play.moveTo(positionMs, isPlaying)
        if (!isPlaying) return
        if (startedAt == 0L) startedAt = System.currentTimeMillis() / 1000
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
        if (play.listenedMs >= thresholdMs(duration)) {
            submitted = true
            send(track, startedAt)
        } else if (play.listenedMs >= CATALOGUE_WARMUP_MS && catalogueWarmup == null &&
            settings.smartScrobble.value && outbox.hasDestination()
        ) {
            catalogueWarmup = recordings.lookup(track)
        }
    }

    private fun finishCurrent() {
        val track = current ?: return
        if (!settings.scrobblingEnabled.value) return
        if (submitted || startedAt == 0L) return
        val duration = track.playedLengthMs()
        if (duration >= MIN_TRACK_MS && play.listenedMs >= thresholdMs(duration)) {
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

    suspend fun correct(track: Track, artist: String, title: String) {
        smartScrobble.rememberFix(track, artist, title)
        outbox.rewriteWaiting(track.id)
        recordings.corrected()
    }

    /** Take a correction back: the parser gets the track again. */
    suspend fun forgetCorrection(trackId: Long) {
        smartScrobble.forgetFix(trackId)
        outbox.rewriteWaiting(trackId)
        recordings.forget(trackId)
    }

    /**
     * Forget what the catalogue said: every cached verdict and every remembered spelling, plus the
     * tracks this session considered already asked. The next play starts the conversation again.
     *
     * A listener's own correction is not a cached answer and survives this.
     */
    suspend fun forgetSmartScrobbleCache() {
        smartScrobble.forgetLearned()
        recordings.forget()
    }

    private companion object {
        /** Last.fm's floor: a play shorter than this is never a scrobble. */
        const val MIN_TRACK_MS = 30_000L
        const val CATALOGUE_WARMUP_MS = 8_000L
    }
}
