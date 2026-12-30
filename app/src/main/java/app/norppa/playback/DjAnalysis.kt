package app.norppa.playback

import android.content.Context
import app.norppa.data.DjSettings
import app.norppa.data.repo.MusicRepository
import app.norppa.data.repo.StreamLookup
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.source.MediaSource
import dagger.hilt.android.qualifiers.ApplicationContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val bpmTag = Regex("""(?i)\b(\d{2,3})\s*bpm\b""")

internal class DjLicenseUnavailable : Exception()

internal class TransientDjRead : Exception()

// One retry budget for the entire pair, including both scans and the PCM prefix.
internal class DjRetry {
    private var used = false

    suspend fun <T> read(remaining: () -> Long, block: suspend (Long) -> T?): T? {
        val budget = remaining()
        if (budget <= 0) return null
        val timeout = if (!used && budget in 9000L..12000L) 6000L else minOf(budget, 12000L)
        return try {
            block(timeout)
        } catch (_: TransientDjRead) {
            if (used || remaining() < 2500) return null
            used = true
            delay(300)
            val left = remaining()
            if (left < 2000) return null
            try {
                block(minOf(left, 12000L))
            } catch (_: TransientDjRead) {
                null
            }
        }
    }
}

@Singleton
class DjAnalysis @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sources: MediaSource.Factory,
    private val music: MusicRepository,
) {
    // Media3 can announce the next item just before it publishes its trimmed position.
    internal val continuation = java.util.concurrent.atomic.AtomicReference<Pair<String, Long>?>()
    internal val preview = MutableStateFlow<DjPreview?>(null)
    internal val progress = MutableStateFlow<Float?>(null)
    internal val status = MutableStateFlow<String?>(null)
    private val cache by lazy { context.getSharedPreferences("dj_grids_v8", Context.MODE_PRIVATE) }

    private val transitions by lazy { context.getSharedPreferences("dj_transitions_v14", Context.MODE_PRIVATE) }

    private fun variant(item: MediaItem): String {
        val length = item.mediaMetadata.extras?.getLong("sourceDuration")
        return "${item.mediaId}:$length:${item.localConfiguration?.uri?.path?.hashCode()}"
    }

    internal suspend fun transition(
        from: MediaItem, to: MediaItem, duration: Long, options: DjSettings, retry: DjRetry, position: () -> Long,
    ): DjTransition? {
        val key = transitionKey(variant(from), variant(to), duration, options)
        val cached = withContext(Dispatchers.IO) { transitions.getString(key, null) }
        if (cached != null) {
            withContext(Dispatchers.Default) { runCatching { Json.decodeFromString<DjTransition>(cached) }.getOrNull() }?.let { return it }
        }
        val deep = options.wild && options.bars == 0
        val window = minOf(64000, 34000 + options.trimSeconds * 1000)
        val incoming = to.mediaMetadata.extras?.getLong("sourceDuration") ?: 0L
        val headWindow = if (deep && incoming > 0) (incoming / 2 + 3000).coerceIn(window.toLong(), 83000L).toInt() else window
        // Leave time to prepare the incoming PCM even when enabled late in a song.
        val measured = withTimeoutOrNull((duration - position() - 5500).coerceAtLeast(0)) {
            val left = { duration - position() - 5500 }
            val tailWindow = if (deep) 75000 else window
            val tail = retry.read(left) { analyze(from, (duration - tailWindow).coerceAtLeast(0), tailWindow, true, it, deep) }
            val head = if (tail == null) null else retry.read(left) { analyze(to, 0, headWindow, false, it, deep) }
            tail to head
        }
        val tail = measured?.first?.withLocalPulse(duration, outro = true)
        val head = measured?.second?.withLocalPulse(duration, outro = false)?.let {
            if (deep) it.copy(sourceDurationMs = incoming) else it
        }
        val blend = withContext(Dispatchers.Default) {
            musicalBlend(tail, head, duration, duration, options)
        } ?: return null
        val transition = DjTransition(tail, head, blend)
        if (tail != null && head != null) withContext(Dispatchers.IO) {
            val edit = transitions.edit()
            val keys = transitions.all.keys
            if (keys.size >= 48) keys.take(8).forEach { edit.remove(it) }
            edit.putString(key, Json.encodeToString(transition)).apply()
        }
        return transition
    }

    // Decode only the bounded prefix required for this play. The disk cache
    // stores measurements and plans, never an extra copy of rendered PCM.
    internal suspend fun prime(item: MediaItem, plan: Blend, duration: Long, timeout: Long): DjIntro? {
        // An early end falls on a codec frame a little after the overlap.
        val span = if (plan.endsEarly) plan.lengthMs + 500 else duration - plan.startMs + 100
        val offset = plan.decodeOffsetMs()
        val window = plan.cueMs - offset + (span * maxOf(1f, plan.speed)).toLong() + 400
        if (window !in 1..DJ_PCM_MS) return null
        val scan = Scan(window.toInt(), capture = true)
        if (!decode(item, offset, scan, timeout) || scan.size < scan.frameCount) return null
        if (offset > 0 && scan.startMs > plan.cueMs) return null
        val pcm = scan.pcm ?: return null
        return withContext(Dispatchers.Default) {
            stretchIntro(pcm, scan.rate, scan.channels, scan.startMs, plan, span)
        }
    }

    private suspend fun decode(item: MediaItem, offset: Long, scan: Scan, timeout: Long): Boolean {
        // Each separate player needs its own one-shot license ticket. Leave the queue's
        // ticket untouched, including when analysis times out or the license is denied.
        val source = if (item.localConfiguration?.drmConfiguration == null) item else {
            val id = item.mediaId.toLongOrNull() ?: return false
            val lookup = withTimeoutOrNull(timeout) { music.freshLookup(id) }
            val stream = (lookup as? StreamLookup.Ready)?.stream ?: throw DjLicenseUnavailable()
            val license = stream.licenseUri ?: throw DjLicenseUnavailable()
            item.buildUpon().setUri(stream.url).setDrmConfiguration(
                MediaItem.DrmConfiguration.Builder(C.WIDEVINE_UUID)
                    .setLicenseUri(license).build()
            ).build()
        }
        val factory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean): AudioSink =
                scan.sink(DefaultAudioSink.Builder(context).build())
        }
        // Decode sequentially through the normal stream/download cache without opening an AudioTrack.
        val player = ExoPlayer.Builder(context, factory).setMediaSourceFactory(sources)
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(1000, 5000, 0, 0).build())
            .build()
        return try {
            player.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    when (error.errorCode) {
                        PlaybackException.ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED,
                        PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED,
                        PlaybackException.ERROR_CODE_DRM_DEVICE_REVOKED,
                        PlaybackException.ERROR_CODE_DRM_SCHEME_UNSUPPORTED ->
                            scan.done.completeExceptionally(DjLicenseUnavailable())
                        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
                        PlaybackException.ERROR_CODE_TIMEOUT -> scan.done.completeExceptionally(TransientDjRead())
                        else -> scan.done.complete(false)
                    }
                }
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) scan.done.complete(true)
                }
            })
            player.setMediaItem(source, offset)
            player.prepare()
            player.play()
            withTimeoutOrNull(timeout) { scan.done.await() } ?: throw TransientDjRead()
        } finally {
            player.release()
        }
    }

    private suspend fun analyze(item: MediaItem, offset: Long, window: Int, outro: Boolean, timeout: Long, deep: Boolean): DjWindow? {
        val key = "${variant(item)}:$offset:$window:$outro" + if (deep) ":phrases" else ""
        withContext(Dispatchers.IO) {
            cache.getString(key, null)?.let { runCatching { Json.decodeFromString<DjWindow>(it) }.getOrNull() }
        }?.let { return it }
        val scan = Scan(window)
        val completed = decode(item, offset, scan, timeout)
        // A timed-out scan can miss the ending. Never cache or align against a partial window.
        if (!completed || scan.size < 12000 / FRAME_MS) return null
        val hint = bpmTag.find(item.mediaMetadata.title?.toString().orEmpty())?.groupValues?.get(1)?.toIntOrNull()
        val result = withContext(Dispatchers.Default) {
            scan.envelopes.window(scan.startMs, outro, hint, scan.rate, deep)
        }
        withContext(Dispatchers.IO) {
            val edit = cache.edit()
            val keys = cache.all.keys
            if (keys.size > 192) keys.take(32).forEach { edit.remove(it) }
            edit.putString(key, Json.encodeToString(result)).apply()
        }
        return result
    }
}

/** Only retain 5 ms envelopes. No raw music is saved. */
internal class DjEnvelopes(val frameCount: Int) {
    val level = DoubleArray(frameCount)
    val bass = DoubleArray(frameCount)
    val treble = DoubleArray(frameCount)
    val mid = DoubleArray(frameCount)
    val high = DoubleArray(frameCount)
    val loud = DoubleArray(frameCount)
    val kick = DoubleArray(frameCount)
    val tonal = TonalSample()
    var size = 0
        private set
    private var samples = 0L
    private var low = 0.0
    private var upper = 0.0
    private var previous = 0.0
    private var weighting: DeckFilters? = null
    private var alpha = 0.0
    private var beta = 0.0

    fun add(left: Double, right: Double, rate: Int) {
        if (size >= frameCount) return
        val weight = weighting?.takeIf { it.rate == rate } ?: DeckFilters(rate).also {
            weighting = it
            alpha = 1.0 - kotlin.math.exp(-2 * Math.PI * 150 / rate)
            beta = 1.0 - kotlin.math.exp(-2 * Math.PI * 3200 / rate)
        }
        val mono = (left + right) / 2
        low += alpha * (mono - low)
        upper += beta * (mono - upper)
        mid[size] += abs(upper - low)
        high[size] += abs(mono - upper)
        treble[size] += abs(mono - previous)
        previous = mono
        level[size] += abs(mono)
        bass[size] += abs(low)
        loud[size] += weight.power(left, right)
        kick[size] += abs(weight.kick(mono))
        tonal.add(mono, samples, rate)
        samples++
        if (samples * 1000 >= (size + 1L) * FRAME_MS * rate) {
            for (band in arrayOf(level, bass, treble, mid, high, loud, kick)) band[size] /= rate * .005
            size++
        }
    }

    fun window(startMs: Long, outro: Boolean, hint: Int?, rate: Int, deep: Boolean): DjWindow {
        val energy = level.copyOf(size)
        val lows = bass.copyOf(size)
        val grid = analyzeBeats(energy, lows, startMs, hint)?.copy(key = tonal.key(rate))
        val edge = audioEdge(energy, lows, outro)
        val lead = if (outro && edge != null) {
            exitLead(energy, lows, treble, size - (edge.quietMs / FRAME_MS).toInt(), grid)
        } else 0L
        val phrases = grid?.takeIf { deep }?.let { findPhrases(energy, lows, mid.copyOf(size), high.copyOf(size), kick, loud, size, startMs, it.bpm) }
        return DjWindow(grid, edge, lead, arrangement(startMs, size, energy, lows, mid, high),
            phrases = phrases, loudness = sectionLoudness(loud, size))
    }
}

private class Scan(private val window: Int, private val capture: Boolean = false) {
    var pcm: ShortArray? = null
    val done = CompletableDeferred<Boolean>()
    val frameCount = window / FRAME_MS
    val envelopes = DjEnvelopes(if (capture) 0 else frameCount)
    var size = 0
    var startMs = 0L
    private var samples = 0L
    var rate = 0
    var channels = 0

    fun sink(delegate: AudioSink) = object : ForwardingAudioSink(delegate) {
        private var position = AudioSink.CURRENT_POSITION_NOT_SET
        private var streamOffset = 0L
        override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) { streamOffset = outputStreamOffsetUs }
        override fun getCurrentPositionUs(sourceEnded: Boolean) = position
        override fun hasPendingData() = samples > 0 && !done.isCompleted
        override fun playToEndOfStream() { done.complete(true) }
        override fun isEnded() = done.isCompleted
        override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
            if (inputFormat.pcmEncoding != C.ENCODING_PCM_16BIT || inputFormat.sampleRate <= 0 ||
                inputFormat.channelCount !in 1..2) done.complete(false)
            if (done.isCompleted) return
            if (capture) {
                if (inputFormat.sampleRate > 48000 || (rate != 0 &&
                    (rate != inputFormat.sampleRate || channels != inputFormat.channelCount))) {
                    done.complete(false)
                    return
                }
                if (pcm == null) pcm = ShortArray(((window.toLong() * inputFormat.sampleRate / 1000 + 1) *
                    inputFormat.channelCount).toInt())
            }
            rate = inputFormat.sampleRate
            channels = inputFormat.channelCount
        }

        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
            if (done.isCompleted) return false
            position = presentationTimeUs
            if (samples == 0L) startMs = ((position - streamOffset) / 1000).coerceAtLeast(0)
            buffer.order(ByteOrder.LITTLE_ENDIAN)
            pcm?.let { raw ->
                val from = samples.toInt() * channels
                val count = minOf(buffer.remaining() / 2, raw.size - from)
                buffer.asShortBuffer().get(raw, from, count)
                samples += count / channels
                size = (samples * 200 / rate).toInt().coerceAtMost(frameCount)
                if (size == frameCount) done.complete(true)
                buffer.position(buffer.limit())
                return true
            }
            while (buffer.remaining() >= 2 * channels && size < frameCount) {
                val left = buffer.short / 32768.0
                envelopes.add(left, if (channels == 1) left else buffer.short / 32768.0, rate)
                samples++
                size = envelopes.size
            }
            if (size == frameCount) done.complete(true)
            buffer.position(buffer.limit())
            return true
        }
    }
}
