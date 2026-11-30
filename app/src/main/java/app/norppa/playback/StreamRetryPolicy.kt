package app.norppa.playback

import androidx.media3.common.C
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo

/**
 * SoundCloud's CDN sometimes refuses a signed stream URL it handed out minutes earlier, and then
 * serves it happily on the next request. Asking again is the whole fix, and doing it here rather
 * than by swapping the media item keeps the player in `STATE_BUFFERING` — the spinner stays, the
 * pause icon stays, nothing on screen moves.
 *
 * ExoPlayer's default policy treats a 403 as final, which is what left the player sitting there
 * with nothing playing.
 */
class StreamRetryPolicy(
    private val retries: Int = 3,
    private val firstDelayMs: Long = 400,
) : DefaultLoadErrorHandlingPolicy(retries) {

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo): Long {
        val status = (loadErrorInfo.exception as? HttpDataSource.InvalidResponseCodeException)?.responseCode
            ?: return super.getRetryDelayMsFor(loadErrorInfo)
        if (status !in RETRYABLE) return super.getRetryDelayMsFor(loadErrorInfo)
        // 400 ms, 800 ms, 1200 ms — long enough to land on a different edge, short enough to feel
        // like buffering.
        if (loadErrorInfo.errorCount > retries) {
            android.util.Log.w("NorppaPlayback", "gave up on $status after $retries retries")
            return C.TIME_UNSET
        }
        val delay = firstDelayMs * loadErrorInfo.errorCount
        android.util.Log.d("NorppaPlayback", "retrying $status in ${delay}ms (#${loadErrorInfo.errorCount})")
        return delay
    }

    private companion object {
        /** The URL was refused, not the track: a fresh request can succeed. */
        val RETRYABLE = RETRYABLE_HTTP_STATUS
    }
}

/**
 * HTTP statuses that mean "this URL is no longer good", not "this track cannot play". The retry
 * policy above retries them in place; [PlaybackConnection] re-resolves the track once instead.
 */
internal val RETRYABLE_HTTP_STATUS = setOf(401, 403, 404, 410)
