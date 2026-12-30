package app.norppa.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.FlagSet
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import app.norppa.MainActivity
import app.norppa.cast.CastConnectionStatus
import app.norppa.cast.CastManager
import app.norppa.cast.CastState
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

internal fun CastState.keepsPlaybackService() =
    status == CastConnectionStatus.CONNECTING || isConnected && (isPlaying || isBuffering)

@AndroidEntryPoint
class PlaybackService : MediaSessionService() {

    @Inject lateinit var mediaSourceFactory: MediaSource.Factory
    @Inject lateinit var commands: QueueCommands
    @Inject lateinit var cast: CastManager
    @Inject lateinit var audioPath: AudioPathMonitor

    @Inject lateinit var analysis: DjAnalysis
    @Inject lateinit var settings: app.norppa.data.SettingsStore
    @Inject lateinit var sleep: SleepTimer

    private var mediaSession: MediaSession? = null
    private var remotePlayer: Player? = null
    private var localPlayer: Player? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        android.util.Log.i("NorppaPlayback", "service onCreate")
        val bus = DjBus { id, position -> analysis.continuation.set(id to position) }
        val player = ExoPlayer.Builder(this, audioPath.renderersFactory(bus))
            .setMediaSourceFactory(DjSourceFactory(mediaSourceFactory, bus))
            .setLoadControl(DjLoadControl(bus))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build(), true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addAnalyticsListener(audioPath.listener)
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) =
                bus.itemChanged(mediaItem?.mediaId, reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
        })

        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val local = QueuePlayer(player, commands)
        val remote = QueuePlayer(CastSessionPlayer(cast, commands, scope), commands)
        localPlayer = local
        remotePlayer = remote
        scope.launch {
            commands.navigation.collect {
                local.refreshCommands()
                remote.refreshCommands()
            }
        }
        val session = MediaSession.Builder(this, local)
            .setSessionActivity(sessionActivity)
            .build()
        mediaSession = session

        val casting = kotlinx.coroutines.flow.MutableStateFlow(cast.state.value.isConnected)
        AutoDj(analysis, player, bus).start(scope, settings, sleep, casting)

        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build())

        // The session fronts whichever player is making the sound. A first connection keeps the
        // local one until the receiver is up; moving between receivers keeps the remote one.
        scope.launch {
            cast.state.map { it.status }.distinctUntilChanged().collect { status ->
                casting.value = status != CastConnectionStatus.DISCONNECTED
                when (status) {
                    CastConnectionStatus.CONNECTED -> session.player = remote
                    CastConnectionStatus.DISCONNECTED -> session.player = local
                    CastConnectionStatus.CONNECTING -> Unit
                }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (cast.state.value.keepsPlaybackService()) return
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        mediaSession?.release()
        mediaSession = null
        remotePlayer?.release()
        remotePlayer = null
        localPlayer?.release()
        localPlayer = null
        audioPath.reset()
        super.onDestroy()
    }
}

/**
 * Answers the notification's and a headset's next/previous from the app's queue instead of from the
 * player's playlist. The player only holds the track that is playing (and the next one once it is
 * nearly over), so its own "next" would be a dead button most of the time.
 */
internal class QueuePlayer(
    player: Player,
    private val commands: QueueCommands,
) : ForwardingPlayer(player) {

    // Keep ForwardingPlayer's listener intact for timeline and transport events.
    private val observers = mutableSetOf<Player.Listener>()

    override fun addListener(listener: Player.Listener) {
        observers.add(listener)
        super.addListener(listener)
    }

    override fun removeListener(listener: Player.Listener) {
        observers.remove(listener)
        super.removeListener(listener)
    }

    fun refreshCommands() {
        val available = availableCommands
        val events = Player.Events(FlagSet.Builder().add(Player.EVENT_AVAILABLE_COMMANDS_CHANGED).build())
        observers.toList().forEach {
            it.onAvailableCommandsChanged(available)
            it.onEvents(this, events)
        }
    }

    override fun isCommandAvailable(command: Int) = availableCommands.contains(command)

    override fun seekToNext() = commands.next()

    override fun seekToNextMediaItem() = commands.next()

    override fun seekToPrevious() = commands.previous()

    override fun seekToPreviousMediaItem() = commands.previous()

    override fun hasNextMediaItem(): Boolean = commands.canNext()

    override fun hasPreviousMediaItem(): Boolean = commands.canPrevious()

    override fun getAvailableCommands(): Player.Commands {
        val builder = super.getAvailableCommands().buildUpon()
            .removeAll(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
        if (commands.canNext()) {
            builder.addAll(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
        }
        if (commands.canPrevious()) {
            builder.addAll(Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
        }
        return builder.build()
    }
}
