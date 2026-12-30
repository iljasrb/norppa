package app.norppa.cast

/**
 * Casting models, ported from metrolist's shared cast module and adapted to norppa's
 * [app.norppa.data.model.Track] / [app.norppa.data.repo.PlayableStream] world.
 */

enum class CastProtocol {
    FCAST,
    GOOGLE_CAST,
    DLNA,
    SONOS,
}

data class CastDevice(
    val id: String,
    val name: String,
    val protocol: CastProtocol,
    val host: String,
    val port: Int,
    val endpoint: String? = null,
)

enum class CastConnectionStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
}

enum class CastError {
    DISCOVERY_FAILED,
    NO_MEDIA,
    UNSUPPORTED_STREAM,
    CONNECTION_FAILED,
    PLAYBACK_FAILED,
    STREAM_PORT_UNAVAILABLE,
    STREAM_UNREACHABLE,
}

/**
 * What a receiver needs to know about one track. The stream itself never reaches the session
 * objects: they only ever see the local proxy URL, and [CastProxyServer] fetches [streamUrl]
 * upstream, re-resolving it through [refresh] when SoundCloud's signature expires.
 */
data class CastMedia(
    val trackId: Long,
    val title: String,
    val artist: String?,
    val artworkUrl: String?,
    val durationMs: Long,
    val streamUrl: String,
    val mimeType: String,
    val hls: Boolean,
    val licenseUri: String? = null,
)

data class CastState(
    val status: CastConnectionStatus = CastConnectionStatus.DISCONNECTED,
    val device: CastDevice? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volume: Float = 1f,
    val hasEnded: Boolean = false,
    val error: CastError? = null,
    val mediaGeneration: Long = 0L,
    /** What the receiver was last asked to play. */
    val media: CastMedia? = null,
) {
    val trackId: Long?
        get() = media?.trackId

    val isConnected: Boolean
        get() = status == CastConnectionStatus.CONNECTED && device != null
}

fun castVolumePercent(volume: Float): Int {
    val normalized = volume.coerceIn(0f, 1f)
    val truncated = (normalized * 100).toInt()
    // Recover an integer percentage converted to Float without rounding genuinely fractional levels.
    val nextPercent = truncated + 1
    return if (normalized == nextPercent / 100f) nextPercent else truncated
}

fun dlnaVolumePercent(volume: Float): Int = castVolumePercent(volume)

internal fun acceptedCastPlaybackEnd(
    receiverHasEnded: Boolean,
    remoteStopRequested: Boolean,
): Boolean = receiverHasEnded && !remoteStopRequested

internal fun castPlaybackEndedNearDuration(
    wasPlaying: Boolean,
    isStopped: Boolean,
    positionMs: Long,
    durationMs: Long,
    lastPlayingPositionMs: Long = positionMs,
    pollIntervalMs: Long = 0L,
): Boolean =
    wasPlaying && isStopped && durationMs > 0L &&
        maxOf(positionMs, lastPlayingPositionMs) >= durationMs - 1_500L - pollIntervalMs.coerceAtLeast(0L)

internal fun castPlaybackRestartedNearDuration(
    wasPlaying: Boolean,
    isPlaying: Boolean,
    sameMedia: Boolean,
    positionMs: Long,
    durationMs: Long,
    lastPlayingPositionMs: Long,
    pollIntervalMs: Long = 0L,
): Boolean {
    val pollToleranceMs = pollIntervalMs.coerceAtLeast(0L)
    return wasPlaying && isPlaying && sameMedia && durationMs > 0L &&
        lastPlayingPositionMs >= durationMs - 1_500L - pollToleranceMs &&
        positionMs <= maxOf(1_500L, pollToleranceMs * 2L) &&
        lastPlayingPositionMs - positionMs >= durationMs / 2L
}

internal fun CastState.afterDisconnect(
    error: CastError? = this.error,
    mediaGeneration: Long = this.mediaGeneration,
): CastState =
    copy(
        status = CastConnectionStatus.DISCONNECTED,
        device = null,
        error = error,
        mediaGeneration = mediaGeneration,
        media = null,
    )
