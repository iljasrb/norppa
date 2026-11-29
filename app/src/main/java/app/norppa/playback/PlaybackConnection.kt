package app.norppa.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Tracks
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.HttpDataSource
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.norppa.data.SettingsStore
import app.norppa.data.model.Track
import app.norppa.data.repo.MusicRepository
import app.norppa.data.repo.PlayableStream
import app.norppa.di.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** What the decoder is actually being fed, for the player's "stream details" sheet. */
data class AudioStats(
    val codec: String? = null,
    val sampleRateHz: Int? = null,
    val channels: Int? = null,
    val bitrateKbps: Int? = null,
    val protocol: String? = null,
)

data class PlaybackUiState(
    val connected: Boolean = false,
    val isPlaying: Boolean = false,
    val buffering: Boolean = false,
    val preparing: Boolean = false,
    val queue: List<Track> = emptyList(),
    val index: Int = 0,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffle: Boolean = false,
    val repeatAll: Boolean = false,
    val message: String? = null,
    val audio: AudioStats? = null,
    /** The queue keeps growing with similar sounds instead of ending at its last item. */
    val autoExtend: Boolean = false,
) {
    val current: Track? get() = queue.getOrNull(index.coerceIn(0, (queue.size - 1).coerceAtLeast(0)))
}

/** How many tracks ahead of the current one are resolved and queued at a time. */
private const val WINDOW = 8

/** HTTP statuses that mean "this URL is no longer good", not "this track cannot play". */
private val RETRYABLE_HTTP = setOf(401, 403, 404, 410)

/**
 * The one place the UI talks to playback. Wraps a [MediaController] into Compose-friendly state and
 * owns the queue: SoundCloud only hands out short-lived signed URLs, so a track has to be resolved
 * before it can be queued — but only a window of [WINDOW] tracks ahead of the one playing. Resolving
 * a whole 389-track liked list up front is what made SoundCloud start answering 429.
 */
@Singleton
class PlaybackConnection @Inject constructor(
    @ApplicationContext private val context: Context,
    private val music: MusicRepository,
    private val settings: SettingsStore,
    @ApplicationScope private val scope: CoroutineScope,
) {

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private var controller: MediaController? = null
    private var queue: List<Track> = emptyList()
    private var extending = false
    private var recommenderExhausted = false
    /** What is left of the list you tapped, queued in windows as playback reaches the end. */
    private var pendingTail: List<Track> = emptyList()

    // MediaController (like any Player) may only be touched from the thread its application runs on,
    // which for us is the main thread. Everything that talks to it goes through this scope.
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying) }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            _state.update {
                it.copy(
                    buffering = playbackState == Player.STATE_BUFFERING,
                    durationMs = controller?.duration?.takeIf { d -> d > 0 } ?: it.durationMs,
                )
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            _state.update { it.copy(audio = readAudioStats(controller)) }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            _state.update { it.copy(audio = null) }
            sync()
            if (controller?.currentMediaItemIndex == queue.lastIndex) extendQueue()
            mediaItem?.mediaId?.toLongOrNull()?.let { id ->
                queue.firstOrNull { it.id == id }?.let { track ->
                    scope.launch(Dispatchers.IO) { music.markPlayed(track) }
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val index = controller?.currentMediaItemIndex ?: return
            val track = queue.getOrNull(index) ?: return
            val dataError = error.cause as? HttpDataSource.HttpDataSourceException
            val http = (dataError as? HttpDataSource.InvalidResponseCodeException)?.responseCode
            // The URI says whether the manifest or a segment was refused, and with which signature.
            android.util.Log.w(
                "NorppaPlayback",
                "${track.id} failed (${http ?: error.errorCodeName}) " +
                    (dataError?.dataSpec?.uri?.toString() ?: ""),
            )
            if (http != null && http in RETRYABLE_HTTP && retried.add(track.id)) {
                // A signed URL that has gone stale answers 401/403/404/410. Ask for a new one once.
                refreshItem(track, index)
            } else {
                _state.update { it.copy(message = "“${track.title}” did not play") }
            }
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            _state.update { it.copy(shuffle = shuffleModeEnabled) }
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            _state.update { it.copy(repeatAll = repeatMode == Player.REPEAT_MODE_ALL) }
        }
    }

    fun connect() {
        if (controller != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            val bound = runCatching { future.get() }
            bound.onSuccess { c ->
                controller = c
                c.addListener(listener)
                _state.update { it.copy(connected = true) }
                sync()
                startTicker()
            }
            // A failed bind used to be invisible: the app just never played anything.
            bound.onFailure { error ->
                android.util.Log.e("NorppaPlayback", "media session bind failed", error)
                _state.update { it.copy(message = "Player unavailable: ${error.javaClass.simpleName}") }
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun startTicker() {
        mainScope.launch {
            while (isActive) {
                delay(500)
                val c = controller ?: continue
                if (c.isPlaying) {
                    // Top the queue up before the last track runs out rather than at its last second.
                    if (c.currentMediaItemIndex == queue.lastIndex &&
                        c.duration > 0 && c.duration - c.currentPosition < 20_000
                    ) {
                        extendQueue()
                    }
                    _state.update {
                        it.copy(
                            positionMs = c.currentPosition.coerceAtLeast(0L),
                            durationMs = c.duration.takeIf { d -> d > 0 } ?: it.durationMs,
                        )
                    }
                }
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
        val format = (0 until group.length).firstNotNullOfOrNull { group.getTrackFormat(it) }
            ?: return null
        val uri = player.currentMediaItem?.localConfiguration?.uri?.toString()
        return AudioStats(
            codec = format.codecs ?: format.sampleMimeType,
            sampleRateHz = format.sampleRate.takeIf { it > 0 },
            channels = format.channelCount.takeIf { it > 0 },
            bitrateKbps = format.bitrate.takeIf { it > 0 }?.div(1000),
            protocol = when {
                uri == null -> null
                uri.contains(".m3u8", ignoreCase = true) -> "HLS"
                else -> "Progressive"
            },
        )
    }

    private fun sync() {
        val c = controller ?: return
        val index = c.currentMediaItemIndex.coerceAtLeast(0)
        _state.update {
            it.copy(
                index = index,
                queue = queue,
                positionMs = c.currentPosition.coerceAtLeast(0L),
                durationMs = c.duration.takeIf { d -> d > 0 } ?: 0L,
                isPlaying = c.isPlaying,
                shuffle = c.shuffleModeEnabled,
                repeatAll = c.repeatMode == Player.REPEAT_MODE_ALL,
            )
        }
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
        var offset = 0
        var pages = 0
        while (out.size < want && pages < 3) {
            val batch = withContext(Dispatchers.IO) {
                runCatching { music.related(seedId, limit = 20, offset = offset) }.getOrDefault(emptyList())
            }
            if (batch.isEmpty()) break
            batch.forEach { track ->
                if (track.id != seedId && !track.isGoPlusLocked && seen.add(track.id)) out += track
            }
            offset += batch.size
            pages++
            if (batch.size < 20) break
        }
        return out.take(want)
    }

    /**
     * SoundCloud's "Discover with Stations" cards are `system-playlists` that stand for an artist
     * station. The official app starts an endless mix when one is tapped, so play the station's own
     * first tracks and let [extendQueue] keep feeding it similar sounds.
     */
    fun startStation(playlistKey: String) {
        mainScope.launch {
            _state.update { it.copy(preparing = true, message = null) }
            val tracks = withContext(Dispatchers.IO) { music.playlist(playlistKey) }?.tracks.orEmpty()
            if (tracks.isEmpty()) {
                _state.update {
                    it.copy(preparing = false, message = "This station has nothing to play")
                }
                return@launch
            }
            play(tracks, 0, asStation = false, endless = true)
        }
    }

    /**
     * Ask the recommender what follows the track that is playing and append it. Called when the last
     * item of the queue starts, and again shortly before it ends, so a station never runs dry.
     */
    private fun extendQueue() {
        val c = controller ?: return
        if (extending) return
        if (queue.isEmpty() || c.currentMediaItemIndex != queue.lastIndex) return
        val canExtend = _state.value.autoExtend && !recommenderExhausted
        if (pendingTail.isEmpty() && !canExtend) return
        extending = true
        mainScope.launch {
            var more: List<Pair<Track, PlayableStream>> = emptyList()

            // The rest of the list you tapped comes first — it is what you asked to play. Only when
            // that runs out does the recommender take over.
            if (pendingTail.isNotEmpty() && music.rateLimitedForMs() == 0L) {
                val batch = pendingTail.take(WINDOW)
                val rest = pendingTail.drop(batch.size)
                more = resolvePlayable(batch)
                // Unplayable tracks are dropped for good; a rate-limited batch is kept for later.
                if (more.isNotEmpty() || music.rateLimitedForMs() == 0L) pendingTail = rest
            }

            if (more.isEmpty() && canExtend && music.rateLimitedForMs() == 0L) {
                val seed = queue.getOrNull(c.currentMediaItemIndex)
                val known = queue.mapTo(mutableSetOf()) { it.id }
                val next = seed?.let { similarCandidates(it.id, want = 6, exclude = known) } ?: emptyList()
                if (next.isEmpty()) {
                    recommenderExhausted = true
                } else {
                    more = resolvePlayable(next)
                    if (more.isEmpty()) recommenderExhausted = true
                }
            }

            if (more.isEmpty()) {
                extending = false
                return@launch
            }
            queue = queue + more.map { it.first }
            c.addMediaItems(more.map { (track, stream) -> track.toMediaItem(stream) })
            _state.update { it.copy(queue = queue) }
            extending = false
        }
    }

    /**
     * Resolve every track's stream URL, then hand the whole queue to ExoPlayer.
     *
     * [asStation] marks the lists that are not really a collection — a shelf, a page of search
     * results, the feed. With the station setting on, such a tap queues only the track you pressed,
     * followed by the tracks SoundCloud's Similar Sounds recommender puts after it, which is how the
     * official player decides what comes next. Playlists, mixes and the liked list always queue as
     * themselves. [endless] keeps the given list but lets it grow, which is what an artist station
     * ("Discover with Stations") is.
     */
    fun play(
        tracks: List<Track>,
        startIndex: Int = 0,
        asStation: Boolean = false,
        endless: Boolean = false,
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
            val seed = tracks.getOrNull(startIndex)
            val station = asStation && settings.stationMode.value && seed != null
            val source = if (station) {
                listOf(seed!!) + similarCandidates(seed.id, want = 12, exclude = setOf(seed.id))
            } else {
                tracks
            }
            // A station is a fresh list that already starts at the tapped track, so its offset is 0;
            // a collection keeps the offset it was tapped at.
            val from = if (station) 0 else startIndex
            // Resolve only the window that is about to play; the rest of [source] follows through
            // [pendingTail] as the queue advances.
            val window = source.drop(from).take(WINDOW)
            val resolved = resolvePlayable(window)
            if (resolved.isEmpty()) {
                _state.update {
                    it.copy(
                        preparing = false,
                        message = when {
                            music.rateLimitedForMs() > 0 ->
                                "SoundCloud is rate-limiting playback — try again in a minute"
                            window.all { it.isGoPlusLocked } ->
                                "Go+ only — SoundCloud does not stream these without a subscription"
                            else -> "Couldn't find a playable stream"
                        },
                    )
                }
                return@launch
            }
            val tapped = seed
            val startedAt = if (tapped != null) {
                resolved.indexOfFirst { it.first.id == tapped.id }
            } else {
                0
            }
            // SoundCloud's feed is full of tracks that only exist as Widevine or Go+ streams. Playing
            // nothing and showing an error made the app feel broken; say why, then play the next
            // track that does work — named, so it is never a silent substitution.
            val notice = if (tapped != null && startedAt < 0) {
                unavailableNotice(tapped, resolved.first().first.title)
            } else {
                null
            }
            pendingTail = source.drop(from + window.size)
            queue = resolved.map { it.first }
            c.setMediaItems(resolved.map { (track, stream) -> track.toMediaItem(stream) }, startedAt.coerceAtLeast(0), 0L)
            c.prepare()
            c.play()
            _state.update {
                it.copy(
                    preparing = false,
                    queue = queue,
                    index = startedAt.coerceAtLeast(0),
                    message = notice,
                    // A station follows the recommender; a collection only does so when asked to.
                    autoExtend = station || endless || settings.continueAfterQueue.value,
                )
            }
            if (queue.size == 1) extendQueue()
        }
    }

    /** One re-resolve per track per session; a track that keeps failing should not loop. */
    private val retried = mutableSetOf<Long>()

    private fun refreshItem(track: Track, index: Int) {
        mainScope.launch {
            val stream = music.refreshStream(track)
            val c = controller ?: return@launch
            if (stream == null) {
                _state.update { it.copy(message = "“${track.title}” did not play — skipped") }
                c.seekToNextMediaItem()
                return@launch
            }
            c.replaceMediaItem(index, track.toMediaItem(stream))
            c.prepare()
            c.play()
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

    /**
     * Resolve a slice of tracks in parallel, dropping the ones with no playable stream. Three at a
     * time: enough to stay ahead of the music, few enough that SoundCloud does not read it as a
     * burst.
     */
    private suspend fun resolvePlayable(tracks: List<Track>): List<Pair<Track, PlayableStream>> {
        if (tracks.isEmpty()) return emptyList()
        val gate = Semaphore(3)
        return withContext(Dispatchers.IO) {
            coroutineScope {
                tracks.map { track ->
                    async {
                        gate.withPermit {
                            music.resolveStream(track)?.let { stream -> track to stream }
                        }
                    }
                }.awaitAll()
            }
        }.filterNotNull()
    }

    fun togglePlayPause() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else c.play()
    }

    fun next() = controller?.seekToNextMediaItem()

    fun previous() {
        val c = controller ?: return
        if (c.currentPosition > 3_000) c.seekTo(0) else c.seekToPreviousMediaItem()
    }

    fun seekTo(positionMs: Long) = controller?.seekTo(positionMs)

    fun toggleShuffle() {
        val c = controller ?: return
        c.shuffleModeEnabled = !c.shuffleModeEnabled
    }

    fun toggleRepeat() {
        val c = controller ?: return
        c.repeatMode = if (c.repeatMode == Player.REPEAT_MODE_ALL) Player.REPEAT_MODE_OFF
        else Player.REPEAT_MODE_ALL
    }

    fun playAt(index: Int) {
        val c = controller ?: return
        c.seekToDefaultPosition(index)
        c.play()
        _state.update { it.copy(index = index) }
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    fun release() {
        runCatching { controller?.release() }
        controller = null
        mainScope.cancel()
    }
}

fun Track.toMediaItem(stream: PlayableStream): MediaItem = MediaItem.Builder()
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
            .setTitle(title)
            .setArtist(artist)
            .setAlbumTitle(genre)
            .setArtworkUri(artworkBig?.let { Uri.parse(it) })
            .build()
    )
    .build()
