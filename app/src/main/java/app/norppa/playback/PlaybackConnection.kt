package app.norppa.playback

import app.norppa.cast.CastDevice
import app.norppa.cast.CastError
import app.norppa.cast.CastManager
import app.norppa.cast.CastMedia
import app.norppa.cast.CastProtocol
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
import app.norppa.data.remote.attempt
import app.norppa.data.remote.RateLimit
import app.norppa.data.repo.MusicRepository
import app.norppa.data.repo.PlayableStream
import app.norppa.data.repo.StreamLookup
import app.norppa.data.scrobble.Scrobbler
import app.norppa.di.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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

/** Media3 holds a short window of [PlaybackQueue] because signed stream URLs expire. */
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

    private val logicalQueue = PlaybackQueue()
    private val queue get() = logicalQueue.tracks
    private var index by logicalQueue::index

    /** Queue index of the player's first media item; the player's playlist is a window of [queue]. */
    private var windowStart = 0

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

    /** The track the running station was started from, so that what is added later still fits it. */
    private var stationSeed: Long? = null

    /** One re-resolve per track per session; a track that keeps failing should not loop. */
    private val retried = mutableSetOf<Long>()

    // MediaController (like any Player) may only be touched from the thread its application runs on,
    // which for us is the main thread. Everything that talks to it goes through this scope.
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val selections = PlaybackRequests(mainScope)
    private var restoring: Job? = null

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            updateTicker()
            if (localInCharge()) _state.update { it.copy(isPlaying = isPlaying) }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (localInCharge()) _state.update { it.copy(playWhenReady = playWhenReady) }
            if (!playWhenReady && localInCharge()) sync()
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
            if (logicalQueue.resumed(mediaItem?.mediaId)) return
            val track = logicalQueue.current?.track?.takeIf { it.id.toString() == mediaItem?.mediaId }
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
                // Stage DJ transitions early. Check TIME_UNSET before subtracting the position.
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
        val keepPosition = casting || c.mediaItemCount == 0
        val track = queue.getOrNull(index)
        _state.update {
            val audio = when {
                refreshAudio && !keepPosition && c.currentMediaItem?.mediaId == track?.id?.toString() -> readAudioStats(c)
                it.current?.id == track?.id && it.index == index -> it.audio
                else -> null
            }
            it.copy(
                index = index,
                queue = queue,
                audio = audio,
                positionMs = if (keepPosition) it.positionMs else c.currentPosition.coerceAtLeast(0L),
                durationMs = if (keepPosition) it.durationMs else c.duration.takeIf { d -> d > 0 } ?: 0L,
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
        playLog.started(track, logicalQueue.current?.takeIf { it.track.id == track.id }?.source, positionMs)
    }

    // ---- queue ----

    private fun prepareNext(atEnd: Boolean = false) {
        val c = controller ?: return
        // Never put an upcoming item into an empty window awaiting resume.
        if (cast.state.value.isConnected || c.mediaItemCount == 0 || resolvingAheadFor == generation) return
        if (c.mediaItemCount > c.currentMediaItemIndex + 1) return
        if (!atEnd && System.currentTimeMillis() < nextAttemptAt) return
        val playingUnder = generation
        resolvingAheadFor = playingUnder
        mainScope.launch {
            try {
                suspend fun upcoming() = resolveAt(index + 1, lookup = { track ->
                    lookupUpcoming(track, music::lookupStream, canRetry = {
                        generation == playingUnder && controller === c && localInCharge() &&
                            c.playbackState == Player.STATE_ENDED && c.playWhenReady &&
                            !selections.pending && music.rateLimitedForMs() <= 0 &&
                            queue.getOrNull(index + 1) === track
                    })
                })
                var next = upcoming()
                if (generation != playingUnder || controller !== c || !localInCharge()) return@launch
                if (next == null && index == queue.lastIndex && autoExtend && !recommenderExhausted && music.rateLimitedForMs() <= 0) {
                    appendRecommendations()
                    if (generation != playingUnder || controller !== c || !localInCharge()) return@launch
                    next = upcoming()
                }
                if (generation != playingUnder || controller !== c || !localInCharge()) return@launch
                if (next == null) {
                    // Nothing after this track. Do not ask again on the next tick.
                    val held = music.rateLimitedForMs()
                    nextAttemptAt = System.currentTimeMillis() + maxOf(EXTEND_BACKOFF_MS, held)
                    if (held > 0) {
                        continueAfter(held, playingUnder)
                        return@launch
                    }
                    if (index == queue.lastIndex && c.playbackState == Player.STATE_ENDED &&
                        c.playWhenReady && repeatAll && !selections.pending
                    ) playAt(0)
                    return@launch
                }
                nextAttemptAt = 0L
                val currentItem = c.currentMediaItemIndex
                val ended = c.playbackState == Player.STATE_ENDED
                val album = !shuffle && logicalQueue.sourceAt(next.at)?.isAlbum == true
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

    /** Scan a proposed list without editing it. Only prune unplayable entries from the active queue. */
    private suspend fun resolveAt(
        from: Int,
        skipDrm: Boolean = false,
        proposed: List<Track>? = null,
        lookup: suspend (Track) -> StreamLookup = streamLookup(cast.state.value.device?.protocol),
    ): Resolved? {
        val under = generation
        return logicalQueue.resolveAt(
            from, lookup, skipDrm, proposed,
            canAttempt = music::canAttempt,
            stillCurrent = { generation == under },
            onLicensed = { showMessage("“${it.title}” is licensed and can't be cast — skipping") },
            onRemoved = { _state.update { it.copy(queue = queue) } },
        )
    }

    /** Ask the recommender what fits the station, or else the playing track, and append it. */
    private suspend fun appendRecommendations(): Boolean {
        val seed = queue.getOrNull(index) ?: return false
        val extendingUnder = generation
        val known = queue.mapTo(mutableSetOf()) { it.id }
        val next = stationSeed?.let { similarCandidates(it, want = 6, exclude = known) }.orEmpty()
            .ifEmpty { similarCandidates(seed.id, want = 6, exclude = known) }
        if (generation != extendingUnder) return false
        if (next.isEmpty()) {
            recommenderExhausted = true
            return false
        }
        logicalQueue.appendRecommendations(next)
        _state.update { it.copy(queue = queue) }
        return true
    }

    /**
     * Tracks the recommender puts after [seedId], skipping anything this app will not play. SoundCloud
     * answers a lot of monetised seeds with nothing but Widevine-locked tracks; taking its first page
     * verbatim would leave a "station" of one song, so keep paging until enough streamable ones are
     * found.
     */
    private suspend fun similarCandidates(
        seedId: Long, want: Int, exclude: Set<Long>, offsets: MutableMap<Long, Int> = relatedOffset,
    ): List<Track> {
        val out = mutableListOf<Track>()
        val seen = exclude.toMutableSet()
        // Each call continues where the last one stopped: re-reading page one on every extension
        // spent one request per six tracks to hand back tracks the queue already had.
        var offset = offsets[seedId] ?: 0
        var pages = 0
        while (out.size < want && pages < 2 && music.rateLimitedForMs() <= 0) {
            val batch = withContext(Dispatchers.IO) {
                attempt { music.related(seedId, limit = 20, offset = offset) }.orEmpty()
            }
            if (batch.isEmpty()) break
            offset += batch.size
            pages++
            batch.forEach { track ->
                if (track.id != seedId && music.canAttempt(track) && blocked.allows(track) && seen.add(track.id)) out += track
            }
            if (batch.size < 20) break
        }
        offsets[seedId] = offset
        return out.take(want)
    }

    /** SoundCloud's station of [seedId] and its similar tracks. Both hardly ever change, so they are mixed and shuffled. */
    private suspend fun stationTracks(seed: Track, offsets: MutableMap<Long, Int>): List<Track> = coroutineScope {
        val station = async(Dispatchers.IO) { attempt { music.trackStation(seed.id) }.orEmpty() }
        val similar = similarCandidates(seed.id, want = 40, exclude = setOf(seed.id), offsets = offsets)
        val fitting = station.await().filter { it.id != seed.id && music.canAttempt(it) && blocked.allows(it) }
        spreadArtists((fitting + similar).distinctBy { it.id }.shuffled(), after = seed)
    }

    /**
     * SoundCloud's "Discover with Stations" cards are `system-playlists` that stand for an artist
     * station. The official app starts an endless mix when one is tapped, so play the station's own
     * first tracks and let the recommender keep feeding it.
     */
    fun startStation(playlistKey: String) {
        selections.launch {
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
        selections.launch {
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
        selections.launch {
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
            val seed = tracks.getOrNull(startIndex)
            val station = seed != null && (forceStation || (asStation && settings.stationMode.value))
            val offsets = mutableMapOf<Long, Int>()
            val list = if (station) {
                listOf(seed) + stationTracks(seed, offsets)
            } else {
                tracks
            }
            // A station is a fresh list that already starts at the tapped track, so its offset is 0;
            // a collection keeps the offset it was tapped at.
            val first = if (station) 0 else startIndex
            val casting = cast.state.value.isConnected
            val start = resolveAt(first, skipDrm = casting && cast.state.value.device?.protocol != CastProtocol.GOOGLE_CAST, proposed = list)
            if (controller !== c || casting != cast.state.value.isConnected) {
                _state.update { it.copy(preparing = false) }
                return@launch
            }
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
            recommenderExhausted = false
            retried.clear()
            relatedOffset.clear()
            relatedOffset.putAll(offsets)
            stationSeed = seed?.id?.takeIf { station }
            nextAttemptAt = 0L
            autoExtend = station || endless || settings.continueAfterQueue.value
            logicalQueue.start(list, start.at, from, station, shuffle)
            windowStart = index
            generation++
            startResolved(start, if (casting) null else c)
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

    fun playAt(target: Int) {
        if (target !in queue.indices) return
        selections.launch {
            _state.update { it.copy(preparing = false) }
            select(target)
        }
    }

    private suspend fun select(target: Int) {
        val casting = cast.state.value.isConnected
        val local = if (casting) null else controller ?: return
        val inWindow = target - windowStart
        if (local != null && inWindow in 0 until local.mediaItemCount) {
            generation++
            index = target
            local.seekToDefaultPosition(inWindow)
            local.play()
            sync()
            return
        }
        val under = generation
        val start = resolveAt(target, skipDrm = casting && cast.state.value.device?.protocol != CastProtocol.GOOGLE_CAST)
        if (generation != under || casting != cast.state.value.isConnected ||
            (local != null && controller !== local)) return
        if (start == null) {
            showMessage(if (music.rateLimitedForMs() > 0) "SoundCloud is rate-limiting playback" else "Nothing playable from here")
            return
        }
        index = start.at
        windowStart = index
        generation++
        startResolved(start, local)
        if (local != null) sync() else {
            _state.update { it.copy(index = index, queue = queue, positionMs = 0L, durationMs = 0L) }
        }
    }

    private fun startResolved(start: Resolved, local: MediaController?, positionMs: Long = 0L) {
        if (local != null) {
            local.setMediaItems(listOf(start.track.toMediaItem(start.stream)), 0, positionMs)
            local.prepare()
            local.play()
            return
        }
        // The receiver sends no local media transition.
        castLoad(start.track, start.stream, positionMs, autoplay = true)
        scrobbler.onTrackChanged(start.track)
        logPlay(start.track)
    }

    private fun onQueueEnded() {
        if (selections.pending || controller?.playWhenReady != true || queue.isEmpty()) return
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
            playAt(0)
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
            if (!localInCharge() || selections.pending || generation != refreshingUnder || item != c.currentMediaItemIndex || item !in 0 until c.mediaItemCount ||
                c.getMediaItemAt(item).mediaId != track.id.toString()
            ) return@launch
            if (stream == null) {
                _state.update { it.copy(message = "“${track.title}” did not play — skipped") }
                if (index + 1 < queue.size) playAt(index + 1)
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
        if (selections.pending || cs.mediaGeneration == castEndHandledGeneration) return
        castEndHandledGeneration = cs.mediaGeneration
        if (queue.isEmpty() || sleep.trackEnded()) return
        if (cs.error == CastError.PLAYBACK_FAILED) {
            // Never wrap a queue of rejected tracks back onto itself.
            val track = queue.getOrNull(index)?.takeIf { it.id == cs.trackId } ?: return
            val more = index < queue.lastIndex
            showMessage("Google Cast couldn't play “${track.title}”" + if (more) " — skipping" else "")
            if (more) playAt(index + 1)
            return
        }
        advanceQueue(allowRecommendations = !recommenderExhausted)
    }

    /** Hands playback back to the local player at the position the receiver reached. */
    private fun resumeLocalAfterCast() {
        val track = queue.getOrNull(index) ?: return
        val under = generation
        val position = lastCastPositionMs.coerceAtLeast(0L)
        val wasPlaying = lastCastPlaying
        resumingLocal = true
        mainScope.launch {
            try {
                val c = awaitController() ?: return@launch
                val stream = withContext(Dispatchers.IO) { music.resolveStream(track) } ?: return@launch
                awaitLocalPlayer(c)
                if (generation != under || controller !== c || cast.state.value.isConnected || queue.getOrNull(index) !== track) return@launch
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

    private fun streamLookup(protocol: CastProtocol?): suspend (Track) -> StreamLookup =
        when (protocol) {
            CastProtocol.DLNA, CastProtocol.SONOS -> music::lookupDlnaStream
            else -> music::lookupStream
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
            val entry = logicalQueue.current
            val route = cast.state.value
            val alreadyCasting = route.isConnected
            _state.update { it.copy(preparing = true, message = null) }
            val stream = (streamLookup(device.protocol)(track) as? StreamLookup.Ready)?.stream
            // A lookup may outlive a natural transition, seek, pause or receiver switch.
            val current = cast.state.value
            if (!canHandOff(entry, logicalQueue.current, route, current, selections.pending)) {
                if (!selections.pending) _state.update { it.copy(preparing = false) }
                return@launch
            }
            val position =
                if (alreadyCasting) current.positionMs
                else controller?.currentPosition?.coerceAtLeast(0L) ?: 0L
            val autoplay =
                if (alreadyCasting) current.isPlaying
                else controller?.playWhenReady == true
            if (stream == null) {
                _state.update { it.copy(preparing = false) }
                showMessage("Couldn't find a playable stream")
                return@launch
            }
            if (stream.isDrm && device.protocol != CastProtocol.GOOGLE_CAST) {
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
                    refresh = { music.refreshStream(track, replacing = stream)?.url },
                    shouldCommit = { logicalQueue.current === entry },
                )
            if (logicalQueue.current !== entry) {
                if (!selections.pending) _state.update { it.copy(preparing = false) }
                return@launch
            }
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
                    refresh = { music.refreshStream(track, replacing = stream)?.url },
                )
            if (!ok) showMessage("Couldn't cast “${track.title}”")
        }
    }

    // ---- controls ----

    /** A new service can have an empty window while the app still owns a paused play. */
    private fun restorePaused() {
        val entry = logicalQueue.current ?: return
        if (restoring?.isActive == true || state.value.preparing || selections.pending) return
        val under = generation
        restoring = mainScope.launch {
            val c = awaitController() ?: return@launch showMessage("Couldn’t open the player. Try again.")
            if (generation != under || !localInCharge() || logicalQueue.current !== entry) return@launch
            if (c.mediaItemCount > 0) return@launch c.play()
            val stream = attempt { music.resolveStream(entry.track) }
            if (controller !== c || !localInCharge() || c.mediaItemCount != 0 || state.value.preparing || selections.pending ||
                generation != under || logicalQueue.current !== entry) return@launch
            if (stream == null) return@launch showMessage("Couldn’t resume playback. Try again.")
            val position = logicalQueue.resume(entry, state.value) ?: return@launch
            windowStart = index
            generation++
            startResolved(Resolved(index, entry.track, stream), c, position)
        }
    }

    fun togglePlayPause() {
        if (cast.state.value.isConnected) {
            mainScope.launch {
                if (cast.state.value.isPlaying) cast.pause() else cast.play()
            }
            return
        }
        val c = controller
        if (c == null || c.mediaItemCount == 0) {
            if (localInCharge()) restorePaused()
        } else if (c.playWhenReady) {
            c.pause()
        } else {
            c.play()
            // Stopped by the sleep timer at the end of a track: there is nothing left to play in it.
            if (c.playbackState == Player.STATE_ENDED) advance()
        }
    }

    fun next() {
        if (controller == null || queue.isEmpty()) return
        advanceQueue(allowRecommendations = true)
    }

    private fun advanceQueue(allowRecommendations: Boolean) {
        when {
            index < queue.lastIndex -> playAt(index + 1)
            autoExtend && allowRecommendations -> selections.launch {
                _state.update { it.copy(preparing = false) }
                val under = generation
                if (appendRecommendations()) playAt(index + 1)
                else if (under == generation && repeatAll && recommenderExhausted) playAt(0)
            }
            repeatAll -> playAt(0)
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
            index > 0 -> playAt(index - 1)
            repeatAll && queue.isNotEmpty() -> playAt(queue.lastIndex)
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
    fun toggleShuffle() {
        val c = controller ?: return
        shuffle = !shuffle
        if (shuffle) logicalQueue.shuffleUpcoming() else logicalQueue.unshuffleUpcoming()
        refreshUpcoming(c)
    }

    /** Take one upcoming track out of the queue, and offer to put it back. */
    fun removeUpcoming(expectedQueue: List<Track>, at: Int) {
        val c = controller ?: return
        if (queue !== expectedQueue || _state.value.preparing || at !in index + 1..queue.lastIndex) return
        val removed = logicalQueue.remove(at)
        refreshUpcoming(c)
        // The window held the track that is gone; ask for the new next one now, not at the next tick.
        if (at == index + 1) prepareNext()
        val message = "Removed “${removed.track.title}”"
        _state.update { it.copy(message = message, undo = Undo(message) { putBack(removed, at) }) }
    }

    private fun dropBlocked() {
        val c = controller ?: return
        if (!logicalQueue.dropBlocked(blocked::allows)) return
        refreshUpcoming(c)
        prepareNext()
    }

    private fun putBack(entry: QueueEntry, at: Int) {
        val c = controller ?: return
        val position = at.coerceIn(index + 1, queue.size)
        logicalQueue.insert(position, entry)
        refreshUpcoming(c)
        if (position == index + 1) prepareNext()
    }

    fun moveUpcoming(expectedQueue: List<Track>, from: Int, to: Int) {
        val c = controller ?: return
        if (queue !== expectedQueue || _state.value.preparing || from == to) return
        val upcoming = index + 1..queue.lastIndex
        if (from !in upcoming || to !in upcoming) return
        logicalQueue.move(from, to)
        refreshUpcoming(c)
    }

    private fun refreshUpcoming(controller: MediaController) {
        generation++
        nextAttemptAt = 0L
        val firstUpcoming = controller.currentMediaItemIndex + 1
        // An edit further down leaves the loaded next track, and a mix into it, alone.
        val keep = firstUpcoming < controller.mediaItemCount &&
            controller.getMediaItemAt(firstUpcoming).mediaId == queue.getOrNull(index + 1)?.id?.toString()
        val stale = if (keep) firstUpcoming + 1 else firstUpcoming
        if (stale in 0 until controller.mediaItemCount) controller.removeMediaItems(stale, controller.mediaItemCount)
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

    fun playNext(track: Track) = enqueue(track, next = true)
    fun addToQueue(track: Track) = enqueue(track, next = false)

    fun addToQueue(tracks: List<Track>) {
        val known = queue.mapTo(hashSetOf()) { it.id }
        val added = tracks.filter { known.add(it.id) }
        if (added.isEmpty()) return showMessage("Already in the queue")
        val c = controller
        if (c == null || queue.isEmpty()) return play(added)
        val needsNext = index == queue.lastIndex
        logicalQueue.appendTracks(added)
        refreshUpcoming(c)
        if (needsNext) prepareNext()
        showMessage("Added ${added.size} to the queue")
    }

    private fun enqueue(track: Track, next: Boolean) {
        val c = controller
        if (c == null || queue.isEmpty()) return play(listOf(track))
        if (queue.any { it.id == track.id }) return showMessage("“${track.title}” is already in the queue")
        val at = if (next) index + 1 else queue.size
        logicalQueue.insert(at, QueueEntry(track))
        refreshUpcoming(c)
        if (at == index + 1) prepareNext()
        showMessage(if (next) "“${track.title}” plays next" else "Added “${track.title}” to the queue")
    }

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
        if (previous != null) sync()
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
        licenseUri = stream.licenseUri,
    )

/** A different occurrence of the same track is a new playback request. */
internal fun canHandOff(
    requested: QueueEntry?,
    playing: QueueEntry?,
    before: CastState,
    now: CastState,
    selecting: Boolean,
): Boolean = requested != null && requested === playing && !selecting &&
    before.mediaGeneration == now.mediaGeneration && before.device == now.device && before.status == now.status

/** Keeps the order of [tracks], but moves a track back while the one before it is by the same uploader. */
internal fun spreadArtists(tracks: List<Track>, after: Track): List<Track> {
    val left = tracks.toMutableList()
    var last = after
    return List(tracks.size) {
        val next = left.indexOfFirst { it.user?.id != last.user?.id }.coerceAtLeast(0)
        left.removeAt(next).also { last = it }
    }
}
