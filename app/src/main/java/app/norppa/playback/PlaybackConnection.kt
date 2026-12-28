package app.norppa.playback

import app.norppa.cast.CastDevice
import app.norppa.cast.CastManager
import app.norppa.cast.CastMedia
import app.norppa.cast.CastState
import app.norppa.data.LastPlayed
import app.norppa.data.DiagnosticEvent
import app.norppa.data.EventLog
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.HttpDataSource
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import app.norppa.data.BlockedArtists
import app.norppa.data.SettingsStore
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.remote.RateLimit
import app.norppa.data.repo.MusicRepository
import app.norppa.data.repo.PlayableStream
import app.norppa.data.scrobble.Scrobbler
import app.norppa.di.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** What the decoder is actually being fed, for the player's "track info" sheet. */
data class AudioStats(
    val codec: String? = null,
    val sampleRateHz: Int? = null,
    val channels: Int? = null,
    val bitrateKbps: Int? = null,
    val protocol: String? = null,
    val encryption: String? = null,
)

class Undo(val message: String, val restore: () -> Unit)

data class PlaybackUiState(
    val isPlaying: Boolean = false,
    val buffering: Boolean = false,
    val preparing: Boolean = false,
    /** The whole queue, oldest first. [index] is what is playing; everything after it is next. */
    val queue: List<Track> = emptyList(),
    val index: Int = 0,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffle: Boolean = false,
    val repeatAll: Boolean = false,
    val message: String? = null,
    /** Takes back what a message reported; it goes with that one message and no other. */
    val undo: Undo? = null,
    val audio: AudioStats? = null,
    val playWhenReady: Boolean = false,
) {
    val current: Track? get() = queue.getOrNull(index.coerceIn(0, (queue.size - 1).coerceAtLeast(0)))
}

/** What a list needs to mark its playing row. Unlike [PlaybackUiState] it does not change with every tick. */
data class NowPlaying(val current: Track? = null, val isPlaying: Boolean = false)

/**
 * How long before the end of the playing track the next one is resolved. Twenty-five seconds is
 * enough to open an HLS manifest and start fetching segments, and short enough that the signed URL
 * is still fresh when it is used — a URL resolved at the *start* of a five-minute track is not.
 */
private const val PREFETCH_MS = 25_000L

/** How many entries a skip-forward scan may examine before giving up on the list. */
private const val MAX_LOOKAHEAD = 12

/** How long a queue that ran out of playable tracks waits before asking the recommender again. */
private const val EXTEND_BACKOFF_MS = 30_000L

/**
 * What the notification, the lock screen and a headset ask for. The player only holds what is playing and the
 * track after it, so "next" has to be answered from the queue in [PlaybackConnection].
 */
@Singleton
class QueueCommands @Inject constructor() {
    internal val navigation = MutableStateFlow(false to false)
    @Volatile var next: () -> Unit = {}
    @Volatile var previous: () -> Unit = {}
    @Volatile var canNext: () -> Boolean = { false }
    @Volatile var canPrevious: () -> Boolean = { false }
}

/**
 * The one place the UI talks to playback. Wraps a [MediaController] and owns the queue.
 *
 * Signed URLs stop working after a few minutes, so a track is only resolved when it is about to play: the
 * queue here is the listener's whole list, while the player holds what is playing and, [PREFETCH_MS] before
 * the end, the track after it.
 */
@Singleton
class PlaybackConnection @Inject constructor(
    private val eventLog: EventLog,
    @ApplicationContext private val context: Context,
    private val music: MusicRepository,
    private val settings: SettingsStore,
    private val scrobbler: Scrobbler,
    private val playLog: PlayLog,
    private val commands: QueueCommands,
    private val cast: CastManager,
    private val limit: RateLimit,
    private val blocked: BlockedArtists,
    private val sleep: SleepTimer,
    private val dj: DjAnalysis,
    private val pathMonitor: AudioPathMonitor,
    @ApplicationScope private val scope: CoroutineScope,
) {

    internal val djPreview = dj.preview.asStateFlow()
    val djProgress = dj.progress.asStateFlow()
    val djStatus: StateFlow<String?> = dj.status
    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    val nowPlaying: StateFlow<NowPlaying> = _state.map { NowPlaying(it.current, it.isPlaying) }
        .stateIn(scope, SharingStarted.Eagerly, NowPlaying())

    private var controller: MediaController? = null
    private var pendingController: ListenableFuture<MediaController>? = null
    private var uiVisible = false
    private var keepForActivity = true

    /** The queue the listener sees: the list that was tapped, from the track that was tapped. */
    private var queue: List<Track> = emptyList()

    /** Index of the playing track in [queue]. */
    private var index = 0

    /** Queue index of the player's first media item; the player's playlist is a window of [queue]. */
    private var windowStart = 0

    /** The playlist, album or mix the queue was started from, and which tracks of the queue are its own. */
    private var source: Playlist? = null
    private var sourceIds: Set<Long> = emptySet()

    /** Tracks of the queue that the app picked, not the listener. */
    private val picked = mutableSetOf<Long>()

    private var autoExtend = false
    private var recommenderExhausted = false
    private var shuffle = false
    private var repeatAll = false

    /** One resolution ahead at a time; a tap, a tick and a transition must not race each other. */
    private var resolvingAheadFor: Int? = null

    /**
     * Bumped every time the player's playlist is replaced. A prefetch that was in flight across a
     * tap would otherwise append a track that is no longer next.
     */
    private var generation = 0

    /**
     * When the queue turned out to have nothing playable after the current track, the ticker used
     * to ask the recommender again every half second — pages of related tracks and a stream lookup
     * per candidate, twice a second. One try every half minute answers the same question.
     */
    private var nextAttemptAt = 0L

    /** Where the next page of recommender results for a seed starts; see [similarCandidates]. */
    private val relatedOffset = mutableMapOf<Long, Int>()

    /** One re-resolve per track per session; a track that keeps failing should not loop. */
    private val retried = mutableSetOf<Long>()

    // MediaController (like any Player) may only be touched from the thread its application runs on,
    // which for us is the main thread. Everything that talks to it goes through this scope.
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            updateTicker()
            if (localInCharge()) _state.update { it.copy(isPlaying = isPlaying) }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (localInCharge()) _state.update { it.copy(playWhenReady = playWhenReady) }
            if (!playWhenReady && !keepForActivity) mainScope.launch { releaseIfIdle() }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (!localInCharge()) return
            _state.update {
                it.copy(
                    buffering = playbackState == Player.STATE_BUFFERING,
                    durationMs = controller?.duration?.takeIf { d -> d > 0 } ?: it.durationMs,
                )
            }
            if (playbackState == Player.STATE_ENDED) onQueueEnded()
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(
                    Player.EVENT_TRACKS_CHANGED,
                    Player.EVENT_MEDIA_ITEM_TRANSITION,
                    Player.EVENT_POSITION_DISCONTINUITY,
                )
            ) {
                sync(refreshAudio = events.contains(Player.EVENT_TRACKS_CHANGED))
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (!localInCharge()) return
            val player = controller ?: return
            val continuation = dj.continuation.getAndSet(null)?.takeIf {
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && it.first == mediaItem?.mediaId
            }
            val logical = windowStart + player.currentMediaItemIndex
            if (logical in queue.indices) index = logical
            // The next track has been handed over but not been heard, so it does not count as played.
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && sleep.trackEnded()) {
                sync()
                return
            }
            val track = mediaItem?.mediaId?.toLongOrNull()
                ?.let { id -> queue.firstOrNull { it.id == id } }
            // Scrobbling follows the queue, not the player's window: this is the one place a play
            // starts, and the ticker below is where its minutes are counted.
            scrobbler.onTrackChanged(track)
            if (track != null) {
                // A DJ handoff starts partway through the incoming track. Count the overlap
                // once (on the outgoing play) and never credit the skipped intro.
                val baseline = maxOf(continuation?.second ?: 0L, if (settings.autoDj.value.enabled) player.currentPosition else 0L)
                if (baseline > 0) scrobbler.sample(track, false, baseline, player.duration)
                logPlay(track, baseline)
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (!localInCharge()) return
            eventLog.diagnostic(DiagnosticEvent.PLAYER_ERROR, code = error.errorCode)
            val player = controller ?: return
            val item = player.currentMediaItemIndex
            val track = queue.getOrNull(windowStart + item) ?: return
            val dataError = error.cause as? HttpDataSource.HttpDataSourceException
            val http = (dataError as? HttpDataSource.InvalidResponseCodeException)?.responseCode
            android.util.Log.w(
                "NorppaPlayback",
                "${track.id} failed (${http ?: error.errorCodeName}) " +
                    dataError?.dataSpec?.uri?.path.orEmpty(),
            )
            if (http != null && http in RETRYABLE_HTTP_STATUS && retried.add(track.id)) {
                // A signed URL that has gone stale answers 401/403/404/410. Ask for a new one once.
                refreshItem(track, item)
            } else {
                _state.update { it.copy(message = "“${track.title}” did not play") }
            }
        }
    }

    private val sleepHost = object : SleepTimer.Host {
        override val isPlaying get() = _state.value.playWhenReady

        override fun trackLeftMs(): Long? {
            val casting = cast.state.value
            val duration = if (casting.isConnected) casting.durationMs else controller?.duration ?: 0L
            val position = if (casting.isConnected) casting.positionMs else controller?.currentPosition ?: 0L
            return (duration - position).takeIf { duration > 0 }
        }

        // The receiver's volume is the room's, and not this app's to turn down.
        override fun setVolume(volume: Float) {
            if (localInCharge()) controller?.volume = volume
        }

        override fun pause() {
            if (cast.state.value.isConnected) mainScope.launch { cast.pause() } else controller?.pause()
        }

        override fun say(text: String) = showMessage(text)
    }

    init {
        commands.next = { mainScope.launch { next() } }
        commands.previous = { mainScope.launch { previous() } }
        // The session commands answer the same question the transport buttons do, repeat-all
        // included: with repeat on, "next" at the last track wraps instead of greying out.
        commands.canNext = ::canSkipToNext
        commands.canPrevious = ::canSkipToPrevious
        // Repeat and logical queue edits can change transport controls without
        // changing the one- or two-item Media3 timeline.
        mainScope.launch {
            state.map { canSkipToNext() to canSkipToPrevious() }.distinctUntilChanged().collect {
                commands.navigation.value = it
            }
        }
        sleep.attach(sleepHost)
        // An artist blocked while their tracks are lined up does not get to play them.
        mainScope.launch { blocked.ids.collect { dropBlocked() } }
        // While casting, the receiver is the player: its state drives the UI, the scrobbler and
        // the queue advance, and a disconnect hands playback back to the local player.
        mainScope.launch {
            cast.state.collect { onCastStateChanged(it) }
        }
        // A short break only makes a page slower; one worth waiting for is worth a word.
        mainScope.launch {
            limit.until.collect {
                val held = limit.remainingMs()
                if (uiVisible && held > 10_000) showMessage("SoundCloud is limiting requests. Trying again in ${waitLabel(held)}.")
            }
        }
    }

    /** Set once a cast session has connected, so the disconnect back to local is handled once. */
    private var wasCasting = false

    /** The cast media generation whose track end has already advanced the queue. */
    private var castEndHandledGeneration = -1L

    /**
     * Last position and transport state the receiver reported. The disconnect state itself is
     * zeroed, and switching receivers publishes an intermediate disconnect, so the handover back
     * to the local player reads these instead.
     */
    private var lastCastPositionMs = 0L
    private var lastCastPlaying = false

    /** The cast session is over, but the local player has not been given its track back yet. */
    private var resumingLocal = false

    /**
     * Whether what [controller] reports is the local player's own playback. While casting, the
     * session fronts the receiver instead, and [onCastStateChanged] already speaks for that.
     */
    private fun localInCharge(): Boolean =
        !resumingLocal && !cast.state.value.isConnected && controller?.frontsReceiver() != true

    private fun MediaController.frontsReceiver(): Boolean =
        deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE

    fun connect() {
        if (controller != null || pendingController != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).setListener(object : MediaController.Listener {
            override fun onDisconnected(disconnected: MediaController) {
                if (controller !== disconnected) return
                controller = null
                updateTicker()
                _state.update { it.copy(isPlaying = false, playWhenReady = false, buffering = false) }
            }
        }).buildAsync()
        pendingController = future
        future.addListener({
            if (pendingController !== future) return@addListener
            pendingController = null
            val bound = runCatching { future.get() }
            bound.onSuccess { c ->
                controller = c
                c.addListener(listener)
                sync(refreshAudio = true)
                updateTicker()
                releaseIfIdle()
            }
            // A failed bind used to be invisible: the app just never played anything.
            bound.onFailure { error ->
                android.util.Log.e("NorppaPlayback", "media session bind failed", error)
                _state.update { it.copy(message = "Could not open the player. Try again.") }
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private var ticker: Job? = null

    private fun updateTicker() {
        if (controller?.isPlaying != true || !localInCharge()) {
            ticker?.cancel()
            ticker = null
            playLog.save()
            return
        }
        if (ticker?.isActive == true) return
        ticker = mainScope.launch {
            while (isActive) {
                delay(500)
                val c = controller ?: continue
                if (!c.isPlaying || !localInCharge()) continue
                val position = c.currentPosition.coerceAtLeast(0L)
                val duration = c.duration
                if (uiVisible) {
                    _state.update { it.copy(positionMs = position, durationMs = duration.takeIf { d -> d > 0 } ?: it.durationMs) }
                }
                scrobbler.sample(queue.getOrNull(index), true, position, duration)
                playLog.sample(queue.getOrNull(index), position)
                // An unknown duration is C.TIME_UNSET (Long.MIN_VALUE + 1), and subtracting the
                // position from it overflows. Answering that case first keeps the arithmetic below
                // between two real numbers, so the comparison cannot be rescued by luck.
                // Stage the visible next track on the first tick, including when Auto DJ
                // is enabled mid-song. The service waits until the cue to open the deck.
                val mix = settings.autoDj.value.enabled && sleep.plan.value == null &&
                    duration in DJ_MIN_MS..DJ_MAX_MS &&
                    c.currentMediaItem?.mediaMetadata?.extras?.getBoolean("skipDj") != true
                if (mix || duration <= 0 || duration - position <= PREFETCH_MS) prepareNext()
            }
        }
    }

    /**
     * ExoPlayer reports the format it settled on for the selected audio track: the codec the stream
     * actually carries, its sample rate, channel count and the bitrate from the HLS manifest.
     */
    private fun readAudioStats(player: Player?): AudioStats? {
        player ?: return null
        val group = player.currentTracks.groups
            .firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
            ?: player.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO }
            ?: return null
        val selected = (0 until group.length).firstOrNull(group::isTrackSelected) ?: 0
        val format = group.getTrackFormat(selected)
        val media = player.currentMediaItem?.localConfiguration
        val uri = media?.uri?.toString()
        return AudioStats(
            codec = format.codecs ?: format.sampleMimeType,
            sampleRateHz = format.sampleRate.takeIf { it > 0 },
            channels = format.channelCount.takeIf { it > 0 },
            bitrateKbps = format.bitrate.takeIf { it > 0 }?.div(1000) ?: uri?.let(::nominalKbps),
            protocol = when {
                uri == null -> null
                uri.contains(".m3u8", ignoreCase = true) -> "HLS"
                else -> "Progressive"
            },
            encryption = if (media?.drmConfiguration?.scheme == C.WIDEVINE_UUID) {
                "Widevine"
            } else {
                format.drmInitData?.schemeType
            },
        )
    }

    /** Read once a second while someone looks: the output, the volume and the dropouts change under way. */
    fun audioPath(trackId: Long): Flow<List<PathStep>> = flow {
        while (true) {
            val stats = _state.value.takeIf { it.current?.id == trackId }?.audio
            val downloaded = music.isDownloaded(trackId)
            val casting = cast.state.value
            emit(
                if (casting.isConnected) {
                    castPath(stats, casting, downloaded)
                } else {
                    localPath(stats, pathMonitor.read(trackId), downloaded)
                },
            )
            delay(1_000)
        }
    }.distinctUntilChanged().flowOn(Dispatchers.Main.immediate)

    private fun sync(refreshAudio: Boolean = false) {
        val c = controller ?: return
        // While casting the receiver owns position and transport state, and the cast collector
        // publishes them; the controller's copy must not overwrite that.
        val casting = !localInCharge()
        val track = queue.getOrNull(index)
        _state.update {
            val audio = when {
                refreshAudio && !casting && c.currentMediaItem?.mediaId == track?.id?.toString() -> readAudioStats(c)
                it.current?.id == track?.id && it.index == index -> it.audio
                else -> null
            }
            it.copy(
                index = index,
                queue = queue,
                audio = audio,
                positionMs = if (casting) it.positionMs else c.currentPosition.coerceAtLeast(0L),
                durationMs = if (casting) it.durationMs else c.duration.takeIf { d -> d > 0 } ?: 0L,
                isPlaying = if (casting) it.isPlaying else c.isPlaying,
                playWhenReady = if (casting) it.playWhenReady else c.playWhenReady,
                shuffle = shuffle,
                repeatAll = repeatAll,
            )
        }
    }

    private val _playNumber = MutableStateFlow(0L)
    val playNumber = _playNumber.asStateFlow()

    /** Keep playlist context only for tracks that came from the playlist itself. */
    private fun logPlay(track: Track, positionMs: Long = 0L) {
        _playNumber.value++
        playLog.started(track, source.takeIf { track.id in sourceIds }, positionMs)
    }

    // ---- queue ----

    /**
     * Exactly one lookup ahead: the track after the one playing, normally resolved [PREFETCH_MS] before it is
     * needed so the transition has no gap. Everything else in the queue stays unresolved, which is
     * what keeps a single tap from spending eight stream quota units.
     */
    private fun prepareNext(atEnd: Boolean = false) {
        // While casting the receiver pulls the next track itself; resolving ahead would only spend
        // stream quota on a local player that is paused.
        if (cast.state.value.isConnected) return
        val c = controller ?: return
        if (resolvingAheadFor == generation) return
        if (c.mediaItemCount > c.currentMediaItemIndex + 1) return
        if (!atEnd && System.currentTimeMillis() < nextAttemptAt) return
        val playingUnder = generation
        resolvingAheadFor = playingUnder
        mainScope.launch {
            try {
                var next = resolveAt(index + 1)
                if (generation != playingUnder || controller !== c) return@launch
                if (next == null && autoExtend && !recommenderExhausted) {
                    appendRecommendations()
                    if (generation != playingUnder || controller !== c) return@launch
                    next = resolveAt(index + 1)
                }
                if (generation != playingUnder || controller !== c) return@launch
                if (next == null) {
                    // Nothing after this track. Do not ask again on the next tick.
                    val held = music.rateLimitedForMs()
                    nextAttemptAt = System.currentTimeMillis() + maxOf(EXTEND_BACKOFF_MS, held)
                    if (held > 0) {
                        continueAfter(held, playingUnder)
                        return@launch
                    }
                    if (c.playbackState == Player.STATE_ENDED && c.playWhenReady && repeatAll) playLogical(0)
                    return@launch
                }
                nextAttemptAt = 0L
                val currentItem = c.currentMediaItemIndex
                val ended = c.playbackState == Player.STATE_ENDED
                val album = source?.isAlbum == true && !shuffle && next.track.id in sourceIds
                c.addMediaItem(next.track.toMediaItem(next.stream, album))
                if (ended && c.playWhenReady) c.seekToDefaultPosition(currentItem + 1)
            } finally {
                if (resolvingAheadFor == playingUnder) {
                    resolvingAheadFor = null
                    if (controller === c && c.playbackState == Player.STATE_ENDED && !repeatAll) releaseIfIdle()
                }
            }
        }
    }

    /**
     * SoundCloud refused the next track for now. The ticker asks again while something is playing; once
     * the queue has run dry nothing ticks, so the wait is set here.
     */
    private fun continueAfter(waitMs: Long, under: Int) {
        mainScope.launch {
            delay(waitMs + 500)
            val c = controller ?: return@launch
            if (generation == under && c.playbackState == Player.STATE_ENDED && c.playWhenReady) prepareNext(atEnd = true)
        }
    }

    /**
     * Walk forward from [from] until something resolves, dropping the entries nothing streams. The
     * queue the listener sees therefore only holds tracks that will play.
     */
    private suspend fun resolveAt(from: Int, skipDrm: Boolean = false): Resolved? {
        val resolvingUnder = generation
        var at = from
        var scanned = 0
        while (at < queue.size && scanned < MAX_LOOKAHEAD) {
            if (music.rateLimitedForMs() > 0) return null
            val track = queue[at]
            if (!track.isGoPlusLocked) {
                // Go+ locks are a policy flag on the track, not a lookup: those cost nothing.
                scanned++
                val stream = music.resolveStream(track)
                if (generation != resolvingUnder) return null
                if (stream != null) {
                    if (skipDrm && stream.isDrm) {
                        // Licensed tracks play locally, but no default receiver can decrypt them;
                        // walk past without dropping the entry — it stays playable on the phone.
                        showMessage("“${track.title}” is licensed and can't be cast — skipping")
                        at++
                        continue
                    }
                    return Resolved(at, track, stream)
                }
                // A rate limit is temporary: keep the entry and try again rather than skipping music.
                if (music.rateLimitedForMs() > 0) return null
            }
            if (!dropFromQueue(at)) at++
        }
        return null
    }

    /**
     * Remove a track that will not play from the part of the queue that is still ahead. Entries at
     * or before the playing one stay: they are the history [windowStart] and [index] address, and
     * dropping one would move the track the player is on out from under those two numbers.
     */
    private fun dropFromQueue(at: Int): Boolean {
        if (at <= index || at !in queue.indices) return false
        queue = queue.toMutableList().apply { removeAt(at) }
        _state.update { it.copy(queue = queue) }
        return true
    }

    /** Ask the recommender what follows the playing track and append it. */
    private suspend fun appendRecommendations(): Boolean {
        val seed = queue.getOrNull(index) ?: return false
        val extendingUnder = generation
        val known = queue.mapTo(mutableSetOf()) { it.id }
        val next = similarCandidates(seed.id, want = 6, exclude = known)
        if (generation != extendingUnder) return false
        if (next.isEmpty()) {
            recommenderExhausted = true
            return false
        }
        picked += next.map { it.id }
        queue = queue + next
        _state.update { it.copy(queue = queue) }
        return true
    }

    /**
     * Tracks the recommender puts after [seedId], skipping anything this app will not play. SoundCloud
     * answers a lot of monetised seeds with nothing but Widevine-locked tracks; taking its first page
     * verbatim would leave a "station" of one song, so keep paging until enough streamable ones are
     * found.
     */
    private suspend fun similarCandidates(seedId: Long, want: Int, exclude: Set<Long>): List<Track> {
        val out = mutableListOf<Track>()
        val seen = exclude.toMutableSet()
        // Each call continues where the last one stopped: re-reading page one on every extension
        // spent one request per six tracks to hand back tracks the queue already had.
        var offset = relatedOffset[seedId] ?: 0
        var pages = 0
        while (out.size < want && pages < 2) {
            val batch = withContext(Dispatchers.IO) {
                runCatching { music.related(seedId, limit = 20, offset = offset) }.getOrDefault(emptyList())
            }
            if (batch.isEmpty()) break
            offset += batch.size
            pages++
            batch.forEach { track ->
                if (track.id != seedId && !track.isGoPlusLocked && blocked.allows(track) && seen.add(track.id)) out += track
            }
            if (batch.size < 20) break
        }
        relatedOffset[seedId] = offset
        return out.take(want)
    }

    /** The track and stream to start from, plus where it sits in the list it came from. */
    private data class Start(val at: Int, val track: Track, val stream: PlayableStream)

    private data class Resolved(val at: Int, val track: Track, val stream: PlayableStream)

    /**
     * First playable track at or after [from] in [list], without touching any state. Go+ locks are
     * skipped without a lookup; anything the CDN refuses is walked past.
     */
    private suspend fun resolveStart(list: List<Track>, from: Int, skipDrm: Boolean = false): Start? {
        var at = from
        var scanned = 0
        while (at < list.size && scanned < MAX_LOOKAHEAD) {
            if (music.rateLimitedForMs() > 0) return null
            val track = list[at]
            if (track.isGoPlusLocked) {
                at++
                continue
            }
            scanned++
            val stream = music.resolveStream(track)
            if (stream != null) {
                if (skipDrm && stream.isDrm) {
                    at++
                    continue
                }
                return Start(at, track, stream)
            }
            if (music.rateLimitedForMs() > 0) return null
            at++
        }
        return null
    }

    /**
     * SoundCloud's "Discover with Stations" cards are `system-playlists` that stand for an artist
     * station. The official app starts an endless mix when one is tapped, so play the station's own
     * first tracks and let the recommender keep feeding it.
     */
    fun startStation(playlistKey: String) {
        mainScope.launch {
            _state.update { it.copy(preparing = true, message = null) }
            val station = withContext(Dispatchers.IO) { music.playlist(playlistKey) }
            val tracks = station?.tracks.orEmpty().filter(blocked::allows)
            if (tracks.isEmpty()) {
                _state.update {
                    it.copy(preparing = false, message = "This station has nothing to play")
                }
                return@launch
            }
            play(tracks, 0, asStation = false, endless = true, from = station)
        }
    }

    /** Goes on with the last thing played: its playlist from that track on, or the track by itself. */
    fun resume(last: LastPlayed) {
        val playlist = last.playlist ?: return play(listOf(last.track), 0, asStation = true)
        mainScope.launch {
            _state.update { it.copy(preparing = true, message = null) }
            val whole = withContext(Dispatchers.IO) { music.playlist(playlist.routeKey) }
            val at = whole?.tracks.orEmpty().indexOfFirst { it.id == last.track.id }
            // A daily mix may have been remade since, and a playlist edited.
            if (whole == null || at < 0) play(listOf(last.track), 0, asStation = true)
            else play(whole.tracks.orEmpty(), at, from = whole)
        }
    }

    /**
     * Start an endless station seeded with [track] — the official app's "Start station" on a track.
     * This is an explicit request, so it seeds a station even when [SettingsStore.stationMode] is
     * off; a plain tap on a list still follows that setting.
     */
    fun startTrackStation(track: Track) {
        play(listOf(track), 0, forceStation = true)
    }

    /**
     * Start an endless station from an artist: their popular uploads open the queue and the
     * recommender keeps it growing once they run out — the same shape "Discover with Stations"
     * gives the home cards, but seeded from a profile. Unplayable entries are walked past by
     * [play] as usual.
     */
    fun startArtistStation(popular: List<Track>) {
        play(popular, 0, endless = true)
    }

    /**
     * Starts playing [tracks] at [startIndex].
     *
     * [asStation] marks lists that are not a collection: a shelf, search results, the feed. With the station
     * setting on, only the pressed track is queued, followed by similar ones. [endless] lets the given list grow.
     * [forceStation] seeds a station whatever the setting is.
     */
    fun play(
        tracks: List<Track>,
        startIndex: Int = 0,
        asStation: Boolean = false,
        endless: Boolean = false,
        forceStation: Boolean = false,
        from: Playlist? = null,
    ) {
        if (tracks.isEmpty()) return
        mainScope.launch {
            _state.update { it.copy(preparing = true, message = null) }
            // The session is bound asynchronously at startup, so the very first tap after a cold
            // launch used to be thrown away. Wait for it instead.
            val c = awaitController()
            if (c == null) {
                _state.update {
                    it.copy(preparing = false, message = "Player did not start — try again")
                }
                return@launch
            }
            recommenderExhausted = false
            retried.clear()
            relatedOffset.clear()
            nextAttemptAt = 0L
            val seed = tracks.getOrNull(startIndex)
            val station = seed != null && (forceStation || (asStation && settings.stationMode.value))
            val list = if (station) {
                listOf(seed) + similarCandidates(seed.id, want = 12, exclude = setOf(seed.id))
            } else {
                tracks
            }
            // A station is a fresh list that already starts at the tapped track, so its offset is 0;
            // a collection keeps the offset it was tapped at.
            val first = if (station) 0 else startIndex
            autoExtend = station || endless || settings.continueAfterQueue.value
            val casting = cast.state.value.isConnected
            val start = resolveStart(list, first, skipDrm = casting)
            if (start == null) {
                _state.update {
                    it.copy(
                        preparing = false,
                        message = when {
                            music.rateLimitedForMs() > 0 ->
                                "SoundCloud is rate-limiting playback — try again in a minute"
                            list.drop(first).all { it.isGoPlusLocked } ->
                                "Go+ only — SoundCloud does not stream these without a subscription"
                            else -> "Couldn't find a playable stream"
                        },
                    )
                }
                return@launch
            }
            // SoundCloud's feed is full of tracks that only exist as Widevine or Go+ streams. Playing
            // nothing and showing an error made the app feel broken; say why, then play the next
            // track that does work — named, so it is never a silent substitution.
            val notice = if (seed != null && start.at != first) {
                unavailableNotice(seed, start.track.title)
            } else {
                null
            }
            // The whole list becomes the queue, not just the part after the track you pressed:
            // "previous" has to walk back up the album, and the queue you see starts at the index.
            queue = list
            picked.clear()
            if (station) list.drop(1).mapTo(picked) { it.id }
            index = start.at
            source = from.takeIf { !station }
            sourceIds = if (source == null) emptySet() else list.mapTo(HashSet()) { it.id }
            // Shuffle is a mode: a queue started while it is on arrives shuffled. Everything up to and including the start
            // stays put, so "previous" keeps its meaning.
            if (shuffle && index < queue.lastIndex) {
                queue = shuffledQueue()
            }
            windowStart = index
            generation++
            if (casting) {
                // The receiver loads the track; no local transition fires, so scrobble from here.
                castLoad(start.track, start.stream, 0L, autoplay = true)
                scrobbler.onTrackChanged(start.track)
                logPlay(start.track)
            } else {
                c.setMediaItems(listOf(start.track.toMediaItem(start.stream)), 0, 0L)
                c.prepare()
                c.play()
            }
            _state.update {
                it.copy(
                    preparing = false,
                    queue = queue,
                    index = index,
                    message = notice,
                )
            }
            // A single-track queue (the last item of an album, a one-song playlist) has to reach for
            // the recommender itself: nothing else will.
            if (index >= queue.lastIndex) prepareNext()
        }
    }

    /** Play [target] in the queue, resolving it first when it is not already linked. */
    private fun playLogical(target: Int) {
        if (cast.state.value.isConnected) {
            castPlayLogical(target)
            return
        }
        val c = controller ?: return
        if (queue.isEmpty()) return
        if (target !in queue.indices) return
        val inWindow = target - windowStart
        if (inWindow in 0 until c.mediaItemCount) {
            generation++
            index = target
            c.seekToDefaultPosition(inWindow)
            c.play()
            sync()
            return
        }
        val resolvingUnder = generation
        mainScope.launch {
            val start = resolveAt(target)
            if (generation != resolvingUnder) return@launch
            if (start == null) {
                _state.update {
                    it.copy(
                        message = when {
                            music.rateLimitedForMs() > 0 -> "SoundCloud is rate-limiting playback"
                            else -> "Nothing playable from here"
                        },
                    )
                }
                return@launch
            }
            index = start.at
            windowStart = start.at
            generation++
            c.setMediaItems(listOf(start.track.toMediaItem(start.stream)), 0, 0L)
            c.prepare()
            c.play()
            sync()
        }
    }

    /** [playLogical] while casting: resolve the target and load it on the receiver. */
    private fun castPlayLogical(target: Int) {
        if (target !in queue.indices) return
        val resolvingUnder = generation
        mainScope.launch {
            val resolved = resolveAt(target, skipDrm = true)
            if (generation != resolvingUnder || !cast.state.value.isConnected) return@launch
            if (resolved == null) {
                _state.update {
                    it.copy(
                        message = when {
                            music.rateLimitedForMs() > 0 -> "SoundCloud is rate-limiting playback"
                            else -> "Nothing playable from here"
                        },
                    )
                }
                return@launch
            }
            index = resolved.at
            windowStart = resolved.at
            generation++
            castLoad(resolved.track, resolved.stream, 0L, autoplay = true)
            // No local transition fires while casting, so the scrobbler is told here.
            scrobbler.onTrackChanged(resolved.track)
            logPlay(resolved.track)
            _state.update { it.copy(index = index, queue = queue, positionMs = 0L, durationMs = 0L) }
        }
    }

    private fun onQueueEnded() {
        if (controller?.playWhenReady != true || queue.isEmpty()) return
        // First: a next track that is still being looked up must not get past the timer.
        if (sleep.trackEnded()) return
        advance()
    }

    /** Goes on after the last track the player holds. */
    private fun advance() {
        if (resolvingAheadFor == generation) return
        if (index < queue.lastIndex || autoExtend && !recommenderExhausted) {
            prepareNext(atEnd = true)
        } else if (repeatAll) {
            playLogical(0)
        } else {
            releaseIfIdle()
        }
    }

    /** One re-resolve for the item that failed; skipping on when even that does not work. */
    private fun refreshItem(track: Track, item: Int) {
        val refreshingUnder = generation
        val position = controller?.currentPosition?.coerceAtLeast(0L) ?: 0L
        mainScope.launch {
            val stream = music.refreshStream(track)
            val c = controller ?: return@launch
            if (generation != refreshingUnder || item != c.currentMediaItemIndex || item !in 0 until c.mediaItemCount ||
                c.getMediaItemAt(item).mediaId != track.id.toString()
            ) return@launch
            if (stream == null) {
                _state.update { it.copy(message = "“${track.title}” did not play — skipped") }
                if (index + 1 < queue.size) playLogical(index + 1)
                return@launch
            }
            c.replaceMediaItem(item, track.toMediaItem(stream))
            c.seekTo(item, position)
            c.prepare()
        }
    }

    /** Waits for the media session to be bound; null if it never comes up. */
    private suspend fun awaitController(timeoutMs: Long = 10_000): MediaController? {
        controller?.let { return it }
        connect()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            controller?.let { return it }
            delay(100)
        }
        return controller
    }

    /** Why the track you tapped did not start, in words a listener can act on. */
    private fun unavailableNotice(tapped: Track, next: String): String = when {
        music.rateLimitedForMs() > 0 ->
            "SoundCloud is rate-limiting playback — playing another track first"
        tapped.isGoPlusLocked ->
            "“${tapped.title}” is Go+ only — playing “$next”"
        tapped.isDrm ->
            "“${tapped.title}” was refused a licence — playing “$next”"
        else ->
            "“${tapped.title}” has no stream — playing “$next”"
    }

    // ---- casting ----

    private fun onCastStateChanged(cs: CastState) {
        if (cs.isConnected) {
            if (!wasCasting) Log.d("NorppaCast", "PlaybackConnection: cast connected device=${cs.device?.name} track=${cs.trackId}")
            wasCasting = true
            lastCastPositionMs = cs.positionMs
            lastCastPlaying = cs.isPlaying
            val track = queue.getOrNull(index)
            if (cs.trackId == null || track == null || cs.trackId == track.id) {
                _state.update {
                    it.copy(
                        isPlaying = cs.isPlaying,
                        buffering = cs.isBuffering,
                        playWhenReady = cs.isPlaying,
                        positionMs = cs.positionMs,
                        durationMs = cs.durationMs.takeIf { d -> d > 0 } ?: it.durationMs,
                    )
                }
                if (cs.isPlaying) {
                    scrobbler.sample(track, true, cs.positionMs, cs.durationMs)
                    playLog.sample(track, cs.positionMs)
                }
            }
            if (cs.hasEnded) onCastTrackEnded(cs)
        } else if (wasCasting) {
            Log.d("NorppaCast", "PlaybackConnection: cast disconnected error=${cs.error} -> resuming local")
            wasCasting = false
            resumeLocalAfterCast()
        }
    }

    /** The receiver finished the track: advance the queue on the receiver, not on the local player. */
    private fun onCastTrackEnded(cs: CastState) {
        if (cs.mediaGeneration == castEndHandledGeneration) return
        castEndHandledGeneration = cs.mediaGeneration
        if (queue.isEmpty() || sleep.trackEnded()) return
        mainScope.launch {
            if (index < queue.lastIndex) {
                playLogical(index + 1)
            } else if (autoExtend && !recommenderExhausted) {
                if (appendRecommendations()) playLogical(index + 1)
            } else if (repeatAll) {
                playLogical(0)
            }
        }
    }

    /** Hands playback back to the local player at the position the receiver reached. */
    private fun resumeLocalAfterCast() {
        val track = queue.getOrNull(index) ?: return
        val position = lastCastPositionMs.coerceAtLeast(0L)
        val wasPlaying = lastCastPlaying
        resumingLocal = true
        mainScope.launch {
            try {
                val c = awaitController() ?: return@launch
                val stream = withContext(Dispatchers.IO) { music.resolveStream(track) } ?: return@launch
                awaitLocalPlayer(c)
                generation++
                windowStart = index
                resumingLocal = false
                c.setMediaItems(listOf(track.toMediaItem(stream)), 0, position)
                c.prepare()
                if (wasPlaying) c.play() else c.pause()
            } finally {
                resumingLocal = false
                sync()
                updateTicker()
                releaseIfIdle()
            }
        }
    }

    /**
     * The service swaps the session back to the local player on its own schedule. Until [c] has
     * seen that, it silently drops playlist changes, which the receiver does not accept.
     */
    private suspend fun awaitLocalPlayer(c: MediaController) {
        withTimeoutOrNull(3_000) {
            while (c.frontsReceiver() || !c.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) delay(20)
        }
    }

    /** Starts casting the current track to [device]; the local player pauses and stays loaded. */
    fun castTo(device: CastDevice) {
        mainScope.launch {
            val track = queue.getOrNull(index)
            Log.d("NorppaCast", "PlaybackConnection: castTo ${device.name} (${device.protocol}) track=${track?.id}")
            if (track == null) {
                showMessage("Nothing is playing")
                return@launch
            }
            val alreadyCasting = cast.state.value.isConnected
            val position =
                if (alreadyCasting) cast.state.value.positionMs
                else controller?.currentPosition?.coerceAtLeast(0L) ?: 0L
            val autoplay =
                if (alreadyCasting) cast.state.value.isPlaying
                else controller?.playWhenReady == true
            _state.update { it.copy(preparing = true, message = null) }
            val stream = withContext(Dispatchers.IO) { music.resolveStream(track) }
            if (stream == null) {
                _state.update { it.copy(preparing = false) }
                showMessage("Couldn't find a playable stream")
                return@launch
            }
            if (stream.isDrm) {
                // A default receiver has no Widevine CDM and the raw cast protocols cannot drive a
                // licence request, so licensed tracks stay local.
                _state.update { it.copy(preparing = false) }
                showMessage("“${track.title}” is licensed and can't be cast")
                return@launch
            }
            if (!alreadyCasting) controller?.pause()
            castEndHandledGeneration = -1L
            if (alreadyCasting) {
                // Switching receivers publishes an intermediate disconnect; it must not hand
                // playback back to the local player while the new session connects.
                wasCasting = false
            }
            val ok =
                cast.cast(
                    device,
                    track.toCastMedia(stream),
                    position,
                    autoplay,
                    1f,
                    refresh = { music.refreshStream(track)?.url },
                )
            _state.update { it.copy(preparing = false) }
            Log.d("NorppaCast", "PlaybackConnection: castTo result ok=$ok")
            if (!ok) {
                showMessage("Couldn't cast to ${device.name}")
                if (alreadyCasting) {
                    // The old session is gone; fall back to local playback where the cast left off.
                    resumeLocalAfterCast()
                } else if (autoplay) {
                    controller?.play()
                }
            }
        }
    }

    fun disconnectCast() {
        mainScope.launch { cast.disconnect() }
    }

    /** Loads [track] on the connected receiver; the queue bookkeeping happens in the caller. */
    private fun castLoad(track: Track, stream: PlayableStream, positionMs: Long, autoplay: Boolean) {
        mainScope.launch {
            val ok =
                cast.replaceMedia(
                    track.toCastMedia(stream),
                    positionMs,
                    autoplay,
                    1f,
                    refresh = { music.refreshStream(track)?.url },
                )
            if (!ok) showMessage("Couldn't cast “${track.title}”")
        }
    }

    // ---- controls ----

    fun togglePlayPause() {
        if (cast.state.value.isConnected) {
            mainScope.launch {
                if (cast.state.value.isPlaying) cast.pause() else cast.play()
            }
            return
        }
        val c = controller ?: return
        if (c.playWhenReady) {
            c.pause()
        } else {
            c.play()
            // Stopped by the sleep timer at the end of a track: there is nothing left to play in it.
            if (c.playbackState == Player.STATE_ENDED) advance()
        }
    }

    fun next() {
        if (controller == null || queue.isEmpty()) return
        if (index + 1 < queue.size) {
            playLogical(index + 1)
        } else if (autoExtend) {
            mainScope.launch {
                if (appendRecommendations()) playLogical(index + 1)
            }
        } else if (repeatAll) {
            // Manual transport wraps exactly like the automatic advance at the queue's end does.
            playLogical(0)
        }
    }

    fun canSkipToNext(): Boolean =
        queue.isNotEmpty() && (index + 1 < queue.size || autoExtend || repeatAll)

    fun canSkipToPrevious(): Boolean = queue.isNotEmpty() && (index > 0 || repeatAll)

    /** Back to the start of this track, or to the one before when it has only just begun. */
    fun previous(onSkip: () -> Unit = ::skipToPrevious) {
        val casting = cast.state.value
        val position = if (casting.isConnected) casting.positionMs else controller?.currentPosition ?: return
        if (position > 3_000) seekTo(0) else onSkip()
    }

    /** The track before this one, however far into this one playback is. */
    fun skipToPrevious() {
        when {
            index > 0 -> playLogical(index - 1)
            repeatAll && queue.isNotEmpty() -> playLogical(queue.lastIndex)
            else -> seekTo(0)
        }
    }

    internal fun seekToTransition(preview: DjPreview) {
        val c = controller ?: return
        if (dj.preview.value !== preview || cast.state.value.isConnected || sleep.plan.value != null ||
            !settings.autoDj.value.enabled || _state.value.preparing) return
        val next = c.currentMediaItemIndex + 1
        if (next !in 0 until c.mediaItemCount) return
        val target = preview.target(c.currentMediaItem?.mediaId, c.getMediaItemAt(next).mediaId) ?: return
        seekTo(target)
    }

    fun seekTo(positionMs: Long) {
        if (cast.state.value.isConnected) {
            mainScope.launch { cast.seekTo(positionMs) }
            _state.update { it.copy(positionMs = positionMs.coerceAtLeast(0L)) }
            return
        }
        val player = controller ?: return
        if (!player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) return
        player.seekTo(positionMs)
        _state.update { it.copy(positionMs = player.currentPosition.coerceAtLeast(0L)) }
    }

    /**
     * Shuffle reorders the rest of the queue, not the player's playlist: the playlist only holds
     * what is playing, so shuffling it would either do nothing or shuffle what is already resolved.
     * Turning it off keeps the order you have — there is no original order left to restore once
     * tracks have been played.
     */
    private fun shuffledQueue(): List<Track> = queue.take(index + 1) + queue.drop(index + 1).shuffled()

    fun toggleShuffle() {
        val c = controller ?: return
        shuffle = !shuffle
        val ordered = if (shuffle) shuffledQueue() else queue
        replaceUpcoming(c, ordered)
    }

    /** Take one upcoming track out of the queue, and offer to put it back. */
    fun removeUpcoming(expectedQueue: List<Track>, at: Int) {
        val c = controller ?: return
        if (queue !== expectedQueue || _state.value.preparing || at !in index + 1..queue.lastIndex) return
        val removed = queue[at]
        replaceUpcoming(c, queue.filterIndexed { position, _ -> position != at })
        // The window held the track that is gone; ask for the new next one now, not at the next tick.
        if (at == index + 1) prepareNext()
        val message = "Removed “${removed.title}”"
        _state.update { it.copy(message = message, undo = Undo(message) { putBack(removed, at) }) }
    }

    private fun dropBlocked() {
        val c = controller ?: return
        val kept = queue.filterIndexed { at, track -> at <= index || track.id !in picked || blocked.allows(track) }
        if (kept.size == queue.size) return
        replaceUpcoming(c, kept)
        prepareNext()
    }

    private fun putBack(track: Track, at: Int) {
        val c = controller ?: return
        val position = at.coerceIn(index + 1, queue.size)
        replaceUpcoming(c, queue.toMutableList().apply { add(position, track) })
        if (position == index + 1) prepareNext()
    }

    fun moveUpcoming(expectedQueue: List<Track>, from: Int, to: Int) {
        val c = controller ?: return
        if (queue !== expectedQueue || _state.value.preparing || from == to) return
        val upcoming = index + 1..queue.lastIndex
        if (from !in upcoming || to !in upcoming) return
        val ordered = queue.toMutableList()
        ordered.add(to, ordered.removeAt(from))
        replaceUpcoming(c, ordered)
    }

    private fun replaceUpcoming(controller: MediaController, ordered: List<Track>) {
        generation++
        nextAttemptAt = 0L
        queue = ordered
        val firstUpcoming = controller.currentMediaItemIndex + 1
        if (firstUpcoming in 0 until controller.mediaItemCount) {
            controller.removeMediaItems(firstUpcoming, controller.mediaItemCount)
        }
        _state.update { it.copy(shuffle = shuffle, queue = queue) }
    }

    /**
     * Repeat is answered here rather than by the player: `REPEAT_MODE_ALL` on a playlist that holds
     * one or two items would repeat those, not the queue.
     */
    fun toggleRepeat() {
        repeatAll = !repeatAll
        _state.update { it.copy(repeatAll = repeatAll) }
    }

    /**
     * Puts [track] straight after the one playing. The player's window after the current item is resolved again, so
     * that the queue shown is the queue played. With nothing playing, this is a plain play.
     */
    fun playNext(track: Track) {
        val c = controller
        if (c == null || queue.isEmpty()) {
            play(listOf(track))
            return
        }
        if (insertIntoQueue(c, track, index + 1)) showMessage("“${track.title}” plays next")
    }

    /** Put [track] at the end of the queue. With nothing playing, it starts instead. */
    fun addToQueue(track: Track) {
        val c = controller
        if (c == null || queue.isEmpty()) {
            play(listOf(track))
            return
        }
        if (insertIntoQueue(c, track, queue.size)) showMessage("Added “${track.title}” to the queue")
    }

    /** Insert [track] at [at] and make the player follow the new list; false when it was already there. */
    private fun insertIntoQueue(controller: MediaController, track: Track, at: Int): Boolean {
        // One duplicate rule for both insertion points: a track already anywhere in the queue is
        // refused with the same word, whether it was headed for "next" or for the end.
        if (queue.any { it.id == track.id }) {
            showMessage("“${track.title}” is already in the queue")
            return false
        }
        val ordered = queue.toMutableList()
        ordered.add(at.coerceIn(0, ordered.size), track)
        replaceUpcoming(controller, ordered)
        // What comes after the current track is now a different track, and the window that held the old
        // one was dropped; ask for the new one now rather than at the next tick.
        if (at <= index + 1) prepareNext()
        return true
    }

    fun playAt(position: Int) = playLogical(position)

    fun consumeMessage() = _state.update { it.copy(message = null, undo = null) }

    /** Surfaces a one-off notice in the app's snackbar (library edits use it too). */
    fun showMessage(text: String) = _state.update { it.copy(message = text) }

    fun onUiVisible(visible: Boolean) {
        uiVisible = visible
        if (visible) {
            keepForActivity = true
            connect()
            sync()
        }
    }

    fun onActivityFinished() {
        keepForActivity = false
        releaseIfIdle()
    }

    private fun releaseIfIdle() {
        if (keepForActivity || resumingLocal || resolvingAheadFor == generation) return
        val previous = controller
        if (previous?.playWhenReady == true && previous.playbackState != Player.STATE_ENDED) return
        val pending = pendingController
        pendingController = null
        pending?.let(MediaController::releaseFuture)
        controller = null
        previous?.removeListener(listener)
        previous?.release()
        updateTicker()
    }
}

internal fun waitLabel(ms: Long): String {
    val seconds = (ms + 999) / 1_000
    return if (seconds < 60) "$seconds s" else "${(seconds + 59) / 60} min"
}

fun Track.toMediaItem(stream: PlayableStream, album: Boolean = false): MediaItem = MediaItem.Builder()
    .setMediaId(id.toString())
    .setUri(stream.url)
    .setMimeType(if (stream.hls) MimeTypes.APPLICATION_M3U8 else MimeTypes.AUDIO_MPEG)
    // Licensed tracks arrive CENC-encrypted; ExoPlayer's Widevine session fetches the licence from
    // SoundCloud's own licence host (the ticket we resolved is the credential, no key ever leaves
    // the device's CDM).
    .apply {
        stream.licenseUri?.let { licence ->
            setDrmConfiguration(
                MediaItem.DrmConfiguration.Builder(C.WIDEVINE_UUID)
                    .setLicenseUri(licence)
                    .build()
            )
        }
    }
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setExtras(android.os.Bundle().apply {
                putLong("sourceDuration", duration)
                putBoolean("skipDj", album || djDurationReason(duration, incoming = false) != null ||
                    genre?.contains("podcast", true) == true || genre?.contains("spoken", true) == true ||
                    app.norppa.data.tracklistOf(description, full_duration ?: duration).isNotEmpty())
            })
            .setTitle(title)
            .setArtist(artist)
            .setAlbumTitle(genre)
            .setArtworkUri(artworkBig?.let { Uri.parse(it) })
            .build()
    )
    .build()

/** The track as a receiver sees it; the upstream stream URL itself never leaves the proxy. */
fun Track.toCastMedia(stream: PlayableStream): CastMedia =
    CastMedia(
        trackId = id,
        title = title,
        artist = artist.takeIf { it.isNotBlank() },
        artworkUrl = artworkBig,
        durationMs = (full_duration ?: duration).takeIf { it > 0L } ?: 0L,
        streamUrl = stream.url,
        mimeType = if (stream.hls) "application/vnd.apple.mpegurl" else "audio/mpeg",
        hls = stream.hls,
    )
