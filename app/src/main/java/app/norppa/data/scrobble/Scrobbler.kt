package app.norppa.data.scrobble

import android.util.Log
import app.norppa.data.EventLog
import app.norppa.data.ScrobbleDelivery
import app.norppa.data.SettingsStore
import app.norppa.data.model.Track
import app.norppa.data.scrobble.parse.Text
import app.norppa.di.ApplicationScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
 * Everything here is memory-only: a scrobble that cannot be sent survives retries for the life of the
 * process, which is what a session queue is.
 */
@Singleton
class Scrobbler @Inject constructor(
    private val accounts: ScrobbleAccountStore,
    private val audioscrobbler: AudioscrobblerClient,
    private val listenBrainz: ListenBrainzClient,
    private val smartScrobble: TrackNormalizer,
    private val settings: SettingsStore,
    private val eventLog: EventLog,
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

    private class Pending(
        val service: ScrobbleService,
        val track: ScrobbleTrack,
        var attempts: Int = 0,
    )

    private val pending = mutableListOf<Pending>()
    private var draining = false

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

    /**
     * One tick of playback. [positionMs] and [durationMs] are the player's; [track] is what the queue
     * says is playing, which is what the metadata comes from.
     */
    fun sample(track: Track?, isPlaying: Boolean, positionMs: Long, durationMs: Long) {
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
        val duration = durationOf(track).takeIf { it > 0 } ?: durationMs
        if (submitted || duration < MIN_TRACK_MS) return
        if (playedMs >= thresholdMs(duration)) {
            submitted = true
            send(track, startedAt)
        } else if (playedMs >= CATALOGUE_WARMUP_MS && catalogueWarmup == null &&
            settings.smartScrobble.value && enabledAccounts().isNotEmpty()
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
        val duration = durationOf(track)
        if (duration >= MIN_TRACK_MS && playedMs >= thresholdMs(duration)) {
            submitted = true
            send(track, startedAt)
        }
    }

    private fun durationOf(track: Track): Long =
        (track.full_duration ?: track.duration).takeIf { it > 0 } ?: track.duration

    /** Half the track by default, never more than the configured cap. */
    private fun thresholdMs(durationMs: Long): Long =
        scrobbleThresholdMs(durationMs, settings.scrobblePercent.value, settings.scrobbleCapMinutes.value)

    private fun sendNowPlaying(track: Track) {
        scope.launch(Dispatchers.IO) {
            // No lookup for now-playing: it should appear the moment the track does.
            val destinations = enabledAccounts()
            if (destinations.isEmpty()) return@launch
            val audio = payloadFor(track, startedAt = 0, allowNetwork = false, logDecision = true) ?: return@launch
            destinations.forEach { service ->
                // Now-playing is worth one try: a late "playing now" is noise, not history.
                Log.d(TAG, "now playing ${audio.artist} - ${audio.title} to ${service.label}: " +
                    dispatch(service, audio, nowPlaying = true))
            }
        }
    }

    private fun send(track: Track, startedAt: Long) {
        scope.launch(Dispatchers.IO) {
            val destinations = enabledAccounts()
            if (destinations.isEmpty()) return@launch
            val audio = payloadFor(track, startedAt, allowNetwork = true, logDecision = true) ?: return@launch
            destinations.forEach { service ->
                if (dispatch(service, audio, nowPlaying = false) == Outcome.TRANSIENT) {
                    enqueue(service, audio)
                }
            }
        }
    }

    private fun enabledAccounts(): List<ScrobbleService> = accounts.accounts.value
        .filter { it.enabled && it.connected }
        .map { it.service }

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
        val audio = payloadFor(track, startedAt = 0, allowNetwork = false) ?: return null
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
        )
    }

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
        _answered.update { it + 1 }
    }

    /** Take a correction back: the parser gets the track again. */
    suspend fun forgetCorrection(trackId: Long) {
        smartScrobble.forgetFix(trackId)
        asked.remove(trackId)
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

    private suspend fun payloadFor(
        track: Track,
        startedAt: Long,
        allowNetwork: Boolean,
        logDecision: Boolean = false,
    ): ScrobbleTrack? {
        val uploadedArtist = track.publisher_metadata?.artist?.takeIf { it.isNotBlank() } ?: track.artist
        // The experimental switch, gated by the master switch: off means the upload metadata goes
        // out exactly as before.
        val identity = if (settings.smartScrobble.value && settings.scrobblingEnabled.value) {
            val normalized = smartScrobble.normalize(track, allowNetwork)
            if (settings.useVersionArtist.value) normalized.withVersionArtistCredit() else normalized
        } else {
            null
        }
        val artist = (identity?.artist ?: uploadedArtist).trim()
        val title = (identity?.title ?: track.title).trim()
        if (artist.isBlank() || title.isBlank()) return null
        return ScrobbleTrack(
            artist = artist,
            artistCredits = identity?.artistCredits?.ifEmpty { Text.creditNames(artist) }
                ?: Text.creditNames(artist),
            title = title,
            // The catalogue's release title only ever fills an album the upload left blank, and
            // only when the recording itself was identified — it never overwrites upload data.
            album = track.publisher_metadata?.album_title?.takeIf { it.isNotBlank() }
                ?: identity?.releaseTitle?.takeIf { it.isNotBlank() && identity?.mbid != null },
            durationSeconds = durationOf(track).coerceAtLeast(0L) / 1000,
            // Versioned uploads can carry the source song's ISRC. A confirmed version has its own MBID.
            isrc = if (identity?.version == null && identity?.source != IdentitySource.OVERRIDE) {
                track.isrc?.takeIf { it.isNotBlank() } ?: track.publisher_metadata?.isrc
            } else {
                null
            },
            mbid = identity?.mbid,
            artistMbids = identity?.artistMbids.orEmpty(),
            releaseMbid = identity?.releaseMbid?.takeIf { it.isNotBlank() && identity?.mbid != null },
            // The upload's own genre, raw: ListenBrainz reads it as tags, and no parser touches it.
            tags = track.genre?.trim()?.takeIf { it.isNotEmpty() }?.let { listOf(it) }.orEmpty(),
            startedAt = startedAt.takeIf { it > 0 } ?: System.currentTimeMillis() / 1000,
            leadArtistOnly = settings.leadArtistOnly.value,
        ).also { audio ->
            if (logDecision) eventLog.decision(track.id, audio, identity, nowPlaying = startedAt <= 0L)
        }
    }

    private enum class Outcome(val delivery: ScrobbleDelivery) {
        OK(ScrobbleDelivery.ACCEPTED),
        AUTH(ScrobbleDelivery.SIGN_IN_REQUIRED),
        IGNORED(ScrobbleDelivery.IGNORED),
        TRANSIENT(ScrobbleDelivery.FAILED),
    }

    private suspend fun dispatch(
        service: ScrobbleService,
        audio: ScrobbleTrack,
        nowPlaying: Boolean,
        retrying: Boolean = false,
    ): Outcome {
        fun finished(outcome: Outcome, error: ScrobbleException? = null): Outcome {
            eventLog.delivery(
                service, audio, outcome.delivery, nowPlaying, retrying,
                apiError = error?.apiError,
                httpStatus = error?.httpStatus,
                ignoredCode = error?.ignoredCode,
            )
            return outcome
        }
        val result: Result<Unit> = if (service.isAudioscrobbler) {
            val key = accounts.apiKey(service)
            val secret = accounts.secret(service)
            val session = accounts.sessionKey(service)
            if (key.isNullOrBlank() || secret.isNullOrBlank() || session.isNullOrBlank()) {
                return finished(Outcome.AUTH)
            }
            if (nowPlaying) audioscrobbler.nowPlaying(service, key, secret, session, audio)
            else audioscrobbler.scrobble(service, key, secret, session, audio)
        } else {
            val token = accounts.token(service)
            if (token.isNullOrBlank()) return finished(Outcome.AUTH)
            if (nowPlaying) {
                listenBrainz.nowPlaying(token, audio)
            } else {
                // A listen that is handed over late is an import, which is what keeps its own time.
                listenBrainz.submit(token, audio, importing = retrying)
            }
        }
        val error = result.exceptionOrNull() ?: return finished(Outcome.OK)
        if (error is CancellationException) throw error
        val refusal = error as? ScrobbleException
        if (refusal?.ignoredCode != null) return finished(Outcome.IGNORED, refusal)
        val rejected = refusal?.httpStatus == 401 ||
            refusal?.httpStatus == 403 ||
            refusal?.apiError?.let { it in AUTH_ERROR_CODES } == true
        // A refused session is worth saying out loud in settings; a now-playing that did not make it
        // is not — it would leave an error on a service that is working.
        if (rejected) {
            accounts.setError(service, "Session refused — connect again")
            return finished(Outcome.AUTH, refusal)
        }
        if (!nowPlaying) {
            accounts.setError(service, error.message ?: "Could not reach ${service.label}")
        }
        Log.w(TAG, "${service.label} refused a ${if (nowPlaying) "now-playing" else "scrobble"}: ${error.message}")
        return finished(Outcome.TRANSIENT, refusal)
    }

    // ---- the session queue ----

    private fun enqueue(service: ScrobbleService, audio: ScrobbleTrack) {
        val start = synchronized(pending) {
            if (pending.size >= MAX_PENDING) {
                val dropped = pending.removeAt(0)
                eventLog.delivery(dropped.service, dropped.track, ScrobbleDelivery.DROPPED)
            }
            pending += Pending(service, audio)
            eventLog.delivery(service, audio, ScrobbleDelivery.QUEUED_FOR_RETRY)
            if (draining) {
                false
            } else {
                draining = true
                true
            }
        }
        if (start) scope.launch(Dispatchers.IO) { drain() }
    }

    /**
     * Retries what the services refused, with a backoff that reaches five minutes. Entries are dropped
     * after [MAX_ATTEMPTS] so a service that is down for the evening does not keep a play forever.
     */
    private suspend fun drain() {
        var wait = RETRY_FIRST_MS
        try {
            while (true) {
                delay(wait)
                wait = (wait * 2).coerceAtMost(RETRY_MAX_MS)
                val batch = synchronized(pending) { pending.toList() }
                if (batch.isEmpty()) break
                for (item in batch) {
                    val outcome = dispatch(item.service, item.track, nowPlaying = false, retrying = true)
                    synchronized(pending) {
                        if (outcome == Outcome.TRANSIENT && ++item.attempts < MAX_ATTEMPTS) {
                            // Stays queued for the next round.
                        } else if (pending.remove(item) && outcome == Outcome.TRANSIENT) {
                            eventLog.delivery(item.service, item.track, ScrobbleDelivery.DROPPED)
                        }
                    }
                }
                if (synchronized(pending) { pending.isEmpty() }) break
            }
        } finally {
            // An entry that arrived as the last round finished would otherwise sit there for good.
            val restart = synchronized(pending) {
                draining = pending.isNotEmpty()
                draining
            }
            if (restart) scope.launch(Dispatchers.IO) { drain() }
        }
    }

    private companion object {
        const val TAG = "NorppaScrobble"

        /** One position step this short is a tick of the player, not a jump. */
        const val TICK_MS = 2_000L

        /** Last.fm's floor: a play shorter than this is never a scrobble. */
        const val MIN_TRACK_MS = 30_000L
        const val CATALOGUE_WARMUP_MS = 8_000L

        const val MAX_PENDING = 50
        const val MAX_ATTEMPTS = 6
        const val RETRY_FIRST_MS = 30_000L
        const val RETRY_MAX_MS = 5 * 60_000L

        /** 4 authentication failed, 9 invalid session key, 26 suspended API key. */
        val AUTH_ERROR_CODES = setOf(4, 9, 26)
    }
}
