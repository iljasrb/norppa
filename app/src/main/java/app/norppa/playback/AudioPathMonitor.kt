package app.norppa.playback

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackProvider
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import dagger.hilt.android.qualifiers.ApplicationContext
import java.lang.ref.WeakReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Watches the local player's audio chain: what goes into the decoder, what comes out of it, and the
 * AudioTrack it ends in. Reports arrive on the main thread, and [read] is called there.
 */
@Singleton
class AudioPathMonitor @Inject constructor(@ApplicationContext private val context: Context) {

    private data class Stream(val mediaId: String, val input: Format, val decoded: Format? = null)

    private val main = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(AudioManager::class.java)

    /** The playing track and the one after it: the next one is decoded before this one has ended. */
    private var streams: List<Stream> = emptyList()
    private var decoder: String? = null

    @Volatile private var audioTrack = WeakReference<AudioTrack>(null)
    @Volatile private var volume = 1f
    @Volatile private var speed = 1f
    @Volatile private var matched = 1f

    val listener = object : AnalyticsListener {
        override fun onAudioInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: DecoderReuseEvaluation?,
        ) {
            val timeline = eventTime.timeline
            if (eventTime.windowIndex >= timeline.windowCount) return
            val id = timeline.getWindow(eventTime.windowIndex, Timeline.Window()).mediaItem.mediaId
            streams = (streams.filter { it.mediaId != id } + Stream(id, format)).takeLast(2)
        }

        override fun onAudioDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long,
        ) {
            decoder = decoderName
        }
    }

    internal fun renderersFactory(bus: DjBus): DefaultRenderersFactory = object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(
            context: Context,
            enableFloatOutput: Boolean,
            enableAudioTrackPlaybackParams: Boolean,
        ): AudioSink = WatchedSink(
            DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioTrackProvider { config, attributes, sessionId ->
                    DefaultAudioTrackProvider().getAudioTrack(config, attributes, sessionId)
                        .also { audioTrack = WeakReference(it) }
                }
                .build(),
            bus,
        )
    }

    fun reset() {
        streams = emptyList()
        decoder = null
        audioTrack = WeakReference(null)
        volume = 1f
        speed = 1f
    }

    /** Null until the player has started decoding this track. */
    fun read(trackId: Long): AudioPathReading? {
        val stream = streams.lastOrNull { it.mediaId == trackId.toString() } ?: return null
        val input = stream.input
        val decoded = stream.decoded
        return AudioPathReading(
            codec = input.codecs ?: input.sampleMimeType,
            bitrate = input.bitrate.takeIf { it > 0 },
            source = Signal(rateHz = input.sampleRate.known(), channels = input.channelCount.known()),
            decoder = decoder,
            decoded = decoded?.let { Signal(bitsOf(it.pcmEncoding), it.sampleRate.known(), it.channelCount.known()) },
            trimStart = decoded?.encoderDelay ?: 0,
            trimEnd = decoded?.encoderPadding ?: 0,
            speed = speed,
            volume = volume,
            matched = matched,
            track = audioTrack.get()?.let(::readTrack),
            mixerRateHz = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC).known(),
            mediaVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC),
            mediaVolumeMax = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
        )
    }

    /** The playback thread can release the track at any moment, and most getters throw after that. */
    private fun readTrack(track: AudioTrack): TrackReading? = runCatching {
        if (track.state != AudioTrack.STATE_INITIALIZED) return null
        val rate = track.sampleRate
        val device = track.routedDevice
        TrackReading(
            signal = Signal(bitsOf(track.audioFormat), rate.known(), track.channelCount.known()),
            bufferMs = (track.bufferSizeInFrames * 1000L / rate).toInt(),
            underruns = track.underrunCount,
            deviceType = device?.let { deviceTypeName(it.type) },
            deviceName = device?.productName?.toString()
                // The phone's own outputs carry the name of the phone.
                ?.takeIf { it.isNotBlank() && it != Build.MODEL },
            deviceMaxRateHz = device?.sampleRates?.maxOrNull(),
        )
    }.getOrNull()

    private inner class WatchedSink(sink: AudioSink, private val bus: DjBus) : ForwardingAudioSink(sink) {
        private var pcm: Format? = null
        private var streamOffsetUs = 0L

        override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
            if (streamOffsetUs != outputStreamOffsetUs) {
                bus.nextStream()
                moved = true
            }
            streamOffsetUs = outputStreamOffsetUs
            super.setOutputStreamOffsetUs(outputStreamOffsetUs)
        }

        private val deck = DeckGain()
        private var moved = true
        private var pendingTime = 0L
        private var pending: java.nio.ByteBuffer? = null

        override fun handleBuffer(buffer: java.nio.ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
            val format = pcm ?: return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
            // The sink requires the identical buffer on every retry, even if an EQ change
            // arrived while a bypassed buffer was still being written.
            if (pending == null) {
                val time = presentationTimeUs - streamOffsetUs
                val skip = bus.skipFrames(time, format.sampleRate, buffer.remaining() / (2 * format.channelCount))
                if (skip > 0) buffer.position(buffer.position() + skip * 2 * format.channelCount)
                if (!buffer.hasRemaining()) return true
                pendingTime = presentationTimeUs + skip * 1000000L / format.sampleRate
                if (bus.discontinuity) {
                    super.handleDiscontinuity()
                    bus.discontinuity = false
                }
                matched = bus.gain.toFloat()
                val leveled = deck.apply(buffer, format.sampleRate, format.channelCount, bus.gain, moved, bus.slope)
                moved = false
                pending = bus.mixer?.render(leveled, format.sampleRate, format.channelCount,
                    pendingTime - streamOffsetUs) ?: leveled
            }
            val processed = pending!!
            val consumed = super.handleBuffer(processed, pendingTime, encodedAccessUnitCount)
            pending = if (consumed) null else processed
            if (consumed && processed !== buffer) buffer.position(buffer.limit())
            return consumed
        }

        override fun flush() {
            pending = null
            bus.reset()
            moved = true
            super.flush()
        }

        override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
            pcm = inputFormat.takeIf { it.pcmEncoding == C.ENCODING_PCM_16BIT && it.channelCount in 1..2 && it.sampleRate > 0 }
            super.configure(inputFormat, specifiedBufferSize, outputChannels)
            // Follows the input format of the same stream, which reached the main thread first.
            main.post {
                val last = streams.lastOrNull() ?: return@post
                streams = streams.dropLast(1) + last.copy(decoded = inputFormat)
            }
        }

        override fun setVolume(volume: Float) {
            super.setVolume(volume)
            this@AudioPathMonitor.volume = volume
        }

        override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
            super.setPlaybackParameters(playbackParameters)
            speed = playbackParameters.speed
        }
    }
}

private fun Int.known(): Int? = takeIf { it > 0 }

/** The two PCM constants of the platform and of Media3 that matter here have the same values. */
private fun bitsOf(encoding: Int): String? = when (encoding) {
    C.ENCODING_PCM_8BIT -> "8-bit"
    C.ENCODING_PCM_16BIT -> "16-bit"
    C.ENCODING_PCM_24BIT -> "24-bit"
    C.ENCODING_PCM_32BIT -> "32-bit"
    C.ENCODING_PCM_FLOAT -> "32-bit float"
    else -> null
}

private fun deviceTypeName(type: Int): String = when (type) {
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE -> "Phone speaker"
    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Earpiece"
    AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Wired headphones"
    AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_AUX_LINE -> "Line out"
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth"
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth (call)"
    AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_BLE_BROADCAST ->
        "Bluetooth LE Audio"
    AudioDeviceInfo.TYPE_HEARING_AID -> "Hearing aid"
    AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB"
    AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, AudioDeviceInfo.TYPE_HDMI_EARC -> "HDMI"
    AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> "Screen sharing"
    else -> "Other output"
}
