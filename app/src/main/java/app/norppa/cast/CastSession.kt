package app.norppa.cast

import kotlinx.coroutines.flow.StateFlow
import java.io.Closeable
import java.io.InputStream

/** Playback as the receiver reports it; [CastManager] mirrors this into [CastState]. */
internal data class CastSessionState(
    val connected: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volume: Float = 1f,
    val hasEnded: Boolean = false,
    val licensedLoadFailed: Boolean = false,
    val mediaGeneration: Long = 0L,
)

internal fun InputStream.readUpTo(count: Int): ByteArray {
    require(count >= 0)
    val bytes = ByteArray(count)
    var offset = 0
    while (offset < count) {
        val read = read(bytes, offset, count - offset)
        if (read <= 0) break
        offset += read
    }
    return if (offset == count) bytes else bytes.copyOf(offset)
}

/**
 * One conversation with one receiver. [load] takes the *proxy* URL, never the upstream
 * SoundCloud URL — the proxy owns fetching, range requests and signature expiry.
 */
internal interface CastSession : Closeable {
    val state: StateFlow<CastSessionState>

    suspend fun load(
        mediaUrl: String,
        media: CastMedia,
        positionMs: Long,
        autoplay: Boolean,
        volume: Float,
        mediaGeneration: Long,
    )

    suspend fun play()

    suspend fun pause()

    suspend fun seekTo(positionMs: Long)

    suspend fun setVolume(volume: Float)

    suspend fun stop()
}
