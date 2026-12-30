package app.norppa.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SampleStream
import androidx.media3.exoplayer.source.WrappingMediaSource
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator

/** Bypass the already heard prefix in the compressed queue. Decoding it again
 * at the boundary can take longer than the hardware buffer. Keep codec preroll
 * and let the PCM sink do the final sample trim. */
internal class DjSourceFactory(
    private val sources: MediaSource.Factory, private val bus: DjBus,
) : MediaSource.Factory by sources {
    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        return object : WrappingMediaSource(sources.createMediaSource(mediaItem)) {
            override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod =
                DjPeriod(super.createPeriod(id, allocator, startPositionUs), mediaItem.mediaId, bus)

            override fun releasePeriod(mediaPeriod: MediaPeriod) = super.releasePeriod((mediaPeriod as DjPeriod).child)
        }
    }
}

private class DjPeriod(val child: MediaPeriod, val id: String, val bus: DjBus) : MediaPeriod by child {
    override fun prepare(callback: MediaPeriod.Callback, positionUs: Long) {
        child.prepare(object : MediaPeriod.Callback {
            override fun onPrepared(mediaPeriod: MediaPeriod) = callback.onPrepared(this@DjPeriod)
            override fun onContinueLoadingRequested(source: MediaPeriod) =
                callback.onContinueLoadingRequested(this@DjPeriod)
        }, positionUs)
    }

    override fun selectTracks(selections: Array<out ExoTrackSelection?>, mayRetainStreamFlags: BooleanArray,
                              streams: Array<out SampleStream?>, streamResetFlags: BooleanArray, positionUs: Long): Long {
        val raw = Array(streams.size) { i -> (streams[i] as? DjStream)?.source ?: streams[i] }
        val result = child.selectTracks(selections, mayRetainStreamFlags, raw, streamResetFlags, positionUs)
        @Suppress("UNCHECKED_CAST")
        val target = streams as Array<SampleStream?>
        for (i in raw.indices) {
            val stream = raw[i]
            val previous = streams[i] as? DjStream
            target[i] = when {
                stream == null || selections[i]?.trackGroup?.type != C.TRACK_TYPE_AUDIO -> stream
                previous?.source === stream -> previous
                else -> DjStream(stream, id, bus)
            }
        }
        return result
    }
}

private class DjStream(val source: SampleStream, val id: String, val bus: DjBus) : SampleStream by source {
    private var read = false
    override fun readData(formatHolder: FormatHolder, buffer: DecoderInputBuffer, readFlags: Int): Int {
        if (!read) {
            val target = bus.preroll(id)
            if (target > 0) source.skipData(target)
        }
        val result = source.readData(formatHolder, buffer, readFlags)
        if (result == C.RESULT_BUFFER_READ && readFlags and SampleStream.FLAG_PEEK == 0) read = true
        if (result == C.RESULT_BUFFER_READ && !buffer.isEndOfStream && buffer.timeUs >= (bus.endUs(id) ?: Long.MAX_VALUE)) {
            buffer.clear()
            buffer.setFlags(C.BUFFER_FLAG_END_OF_STREAM)
        }
        return result
    }
}

/** Media3 normally stops loading well before a deep drop. A negative period
 * position is the time left on the previous deck, included in bufferedDurationUs. */
internal fun needsDjBuffer(positionUs: Long, bufferedUs: Long, resumeUs: Long): Boolean =
    positionUs < 0 && resumeUs > 0 && bufferedUs + positionUs < resumeUs + 3_000_000L

internal class DjLoadControl(private val bus: DjBus) : DefaultLoadControl() {
    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        if (super.shouldContinueLoading(parameters)) return true
        // The next song only starts loading once the rest of this one is in.
        if (bus.preloadUs > 0 && parameters.playbackPositionUs >= 0) return true
        return needsDjBuffer(parameters.playbackPositionUs, parameters.bufferedDurationUs, bus.preloadUs)
    }
}
