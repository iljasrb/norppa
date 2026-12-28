package app.norppa.playback

import android.net.Uri
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import app.norppa.cast.CastConnectionStatus
import app.norppa.cast.CastManager
import app.norppa.cast.CastMedia
import app.norppa.cast.CastState
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/** Volume steps shown to the system: one press of a volume key moves the receiver by 5%. */
internal const val CAST_VOLUME_STEPS = 20

internal fun castVolumeStep(volume: Float): Int =
    (volume.coerceIn(0f, 1f) * CAST_VOLUME_STEPS).roundToInt()

/** How long a command waits for the receiver to confirm it before its reported state wins again. */
private const val SETTLE_MS = 3_000L

/** How long the gap between two tracks still counts as playback. */
private const val HANDOFF_MS = 30_000L

/**
 * The receiver, as the media session sees it. [PlaybackService] puts this in front of the session
 * while casting, so the notification and lock screen follow the receiver instead of the paused
 * local player. Its device is remote, which is what makes Android send the volume keys here.
 *
 * It cannot change the playlist: [PlaybackConnection] loads tracks through [CastManager] directly.
 * [scope] must run on the main thread.
 */
internal class CastSessionPlayer(
    private val cast: CastManager,
    private val commands: QueueCommands,
    private val scope: CoroutineScope,
) : SimpleBasePlayer(Looper.getMainLooper()) {

    /** The step just asked for, until the receiver confirms it; quick presses add up from here. */
    private var pendingVolume: Int? = null
    private var volumeJob: Job? = null
    private var volumeBeforeMute = 0

    /**
     * A track has ended and the next one is being loaded. Reported as buffering, because a session
     * that ends loses its foreground service and cannot get it back from the background.
     */
    private var handingOff = false

    init {
        scope.launch {
            cast.state.collectLatest { state ->
                handingOff = state.hasEnded
                invalidateState()
                if (state.hasEnded) {
                    delay(HANDOFF_MS)
                    handingOff = false
                    invalidateState()
                }
            }
        }
    }

    override fun getState(): State {
        val state = cast.state.value
        val volume = pendingVolume ?: castVolumeStep(state.volume)
        val builder = State.Builder()
            .setAvailableCommands(availableCommands())
            .setDeviceInfo(REMOTE_DEVICE)
            .setDeviceVolume(volume)
            .setIsDeviceMuted(volume == 0)
        val media = state.media ?: return builder.setPlaybackState(Player.STATE_IDLE).build()

        val waitingForNext = state.hasEnded && handingOff && commands.canNext()
        val playbackState = when {
            waitingForNext -> Player.STATE_BUFFERING
            state.hasEnded -> Player.STATE_ENDED
            state.isBuffering || state.status == CastConnectionStatus.CONNECTING -> Player.STATE_BUFFERING
            else -> Player.STATE_READY
        }
        val advancing = playbackState == Player.STATE_READY && state.isPlaying
        return builder
            .setPlaylist(listOf(state.toItem(media)))
            .setCurrentMediaItemIndex(0)
            .setPlaybackState(playbackState)
            .setPlayWhenReady(
                state.isPlaying || waitingForNext,
                Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE,
            )
            .setContentPositionMs(
                if (advancing) PositionSupplier.getExtrapolating(state.positionMs, 1f)
                else PositionSupplier.getConstant(state.positionMs),
            )
            .build()
    }

    private fun availableCommands(): Player.Commands = Player.Commands.Builder()
        .addAll(
            Player.COMMAND_RELEASE,
            Player.COMMAND_PLAY_PAUSE,
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_DEFAULT_POSITION,
            Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
            Player.COMMAND_GET_TIMELINE,
            Player.COMMAND_GET_METADATA,
            Player.COMMAND_GET_DEVICE_VOLUME,
            Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS,
            Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS,
        )
        .addIf(Player.COMMAND_SEEK_TO_NEXT, commands.canNext())
        .addIf(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, commands.canNext())
        .addIf(Player.COMMAND_SEEK_TO_PREVIOUS, commands.canPrevious())
        .addIf(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, commands.canPrevious())
        .build()

    private fun CastState.toItem(media: CastMedia): MediaItemData {
        val item = MediaItem.Builder()
            .setMediaId(media.trackId.toString())
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(media.title)
                    .setArtist(media.artist)
                    .setArtworkUri(media.artworkUrl?.let(Uri::parse))
                    .build(),
            )
            .build()
        return MediaItemData.Builder(mediaGeneration)
            .setMediaItem(item)
            .setIsSeekable(true)
            .setDurationUs(if (durationMs > 0L) durationMs * 1_000L else C.TIME_UNSET)
            .build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> = command {
        if (playWhenReady) cast.play() else cast.pause()
        settle { it.isPlaying == playWhenReady }
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        if (mediaItemIndex == C.INDEX_UNSET) return Futures.immediateVoidFuture()
        return command { cast.seekTo(if (positionMs == C.TIME_UNSET) 0L else positionMs) }
    }

    override fun handleSetDeviceVolume(deviceVolume: Int, flags: Int): ListenableFuture<*> =
        changeVolume(deviceVolume)

    override fun handleIncreaseDeviceVolume(flags: Int): ListenableFuture<*> =
        changeVolume(currentVolume() + 1)

    override fun handleDecreaseDeviceVolume(flags: Int): ListenableFuture<*> =
        changeVolume(currentVolume() - 1)

    override fun handleSetDeviceMuted(muted: Boolean, flags: Int): ListenableFuture<*> {
        val current = currentVolume()
        return when {
            muted && current > 0 -> {
                volumeBeforeMute = current
                changeVolume(0)
            }
            !muted && current == 0 -> changeVolume(volumeBeforeMute.coerceAtLeast(1))
            else -> Futures.immediateVoidFuture()
        }
    }

    private fun currentVolume(): Int = pendingVolume ?: castVolumeStep(cast.state.value.volume)

    private fun changeVolume(step: Int): ListenableFuture<*> {
        val target = step.coerceIn(0, CAST_VOLUME_STEPS)
        pendingVolume = target
        // Holding a key asks faster than a receiver answers; only the latest level matters.
        volumeJob?.cancel()
        volumeJob = scope.launch {
            cast.setVolume(target.toFloat() / CAST_VOLUME_STEPS)
            settle { castVolumeStep(it.volume) == target }
            pendingVolume = null
            invalidateState()
        }
        return Futures.immediateVoidFuture()
    }

    /** Waits for the receiver to report what was asked, so the controls do not flick back first. */
    private suspend fun settle(reached: (CastState) -> Boolean) {
        withTimeoutOrNull(SETTLE_MS) { cast.state.first { !it.isConnected || reached(it) } }
    }

    private fun command(block: suspend () -> Unit): ListenableFuture<*> {
        val done = SettableFuture.create<Unit>()
        scope.launch { block() }.invokeOnCompletion { done.set(Unit) }
        return done
    }

    private companion object {
        val REMOTE_DEVICE: DeviceInfo = DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE)
            .setMinVolume(0)
            .setMaxVolume(CAST_VOLUME_STEPS)
            .build()
    }
}
