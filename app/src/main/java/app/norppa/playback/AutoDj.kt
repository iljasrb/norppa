package app.norppa.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import app.norppa.data.DjSettings
import app.norppa.data.SettingsStore
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

// Seeking flushes the decoder and cancels the mix. Leave time to re-prime
// the incoming audio before the planned overlap begins.
internal data class DjPreview(val from: String, val to: String, val startMs: Long) {
    fun target(current: String?, next: String?): Long? =
        if (from == current && to == next) (startMs - 6000L).coerceAtLeast(0L) else null
}

internal class AutoDj(
    private val analysis: DjAnalysis,
    private val player: ExoPlayer,
    private val bus: DjBus,
) {
    fun start(scope: CoroutineScope, settings: SettingsStore, sleep: SleepTimer, casting: StateFlow<Boolean>) {
        scope.launch {
            combine(settings.autoDj, sleep.plan, casting) { options, timer, remote ->
                Triple(options, timer != null, remote)
            }.distinctUntilChanged().collectLatest { (options, sleeping, remote) ->
                analysis.status.value = when {
                    !options.enabled -> null
                    remote -> "Unavailable while casting"
                    sleeping -> "Paused for sleep timer"
                    else -> "Waiting for next track"
                }
                if (!options.enabled || sleeping || remote) return@collectLatest
                var attempted: Pair<MediaItem, MediaItem>? = null
                while (true) {
                    delay(300)
                    val item = player.currentMediaItem
                    val index = player.currentMediaItemIndex
                    val duration = player.duration
                    val reason = when {
                        item == null -> "Waiting for playback"
                        duration <= 0 -> "Checking track length…"
                        else -> item.skipReason(duration, incoming = false)
                    }
                    if (item == null || reason != null || index + 1 >= player.mediaItemCount) {
                        attempted = null
                        analysis.status.value = reason ?: "Waiting for next track"
                        continue
                    }
                    val next = player.getMediaItemAt(index + 1)
                    if (attempted == (item to next)) continue
                    val length = next.mediaMetadata.extras?.getLong("sourceDuration") ?: 0L
                    val skip = when {
                        player.repeatMode == Player.REPEAT_MODE_ONE -> "Repeat one is on"
                        item.mediaId == next.mediaId -> "Same track plays next"
                        else -> next.skipReason(length, incoming = true)
                    }
                    if (skip != null || !player.isPlaying) {
                        analysis.status.value = skip ?: "Waiting for playback"
                        continue
                    }
                    attempted = item to next
                    // A seek or playlist edit cancels just this attempt, including a pending decoder.
                    var fallback = "Normal transition"
                    val attempt = CoroutineScope(currentCoroutineContext()).launch {
                        try {
                            mix(options.forPair(duration, length))
                        } catch (_: DjLicenseUnavailable) {
                            fallback = "Analysis license unavailable · Normal transition"
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            android.util.Log.w("NorppaDJ", "Falling back to normal playback", error)
                        }
                    }
                    attempt.join()
                    if (attempt.isCancelled) attempted = null
                    analysis.status.value = if (player.currentMediaItemIndex == index && !attempt.isCancelled) {
                        fallback
                    } else "Waiting for next track"
                }
            }
        }
    }

    private fun MediaItem.skipReason(duration: Long, incoming: Boolean): String? {
        val subject = if (incoming) "Next track" else "Track"
        return djDurationReason(duration, incoming) ?: when {
            mediaMetadata.extras?.getBoolean("skipDj") == true -> "$subject excluded from mixing"
            else -> null
        }
    }

    private suspend fun mix(options: DjSettings) {
        val index = player.currentMediaItemIndex
        val from = player.getMediaItemAt(index)
        val next = player.getMediaItemAt(index + 1)
        val duration = player.duration
        val attempt = currentCoroutineContext().job
        val listener = object : Player.Listener {
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                attempt.cancel()
            }
            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) attempt.cancel()
            }
        }
        player.addListener(listener)
        var active: DjMixer? = null
        try {
            analysis.status.value = "Finding beats and phrases…"
            val retry = DjRetry()
            val transition = analysis.transition(from, next, duration, options, retry) {
                player.currentPosition
            } ?: return
            val tail = transition.tail
            val head = transition.head
            val out = tail?.grid
            val into = head?.grid
            while (!player.isPlaying) delay(100)
            val position = player.currentPosition
            val plan = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                transition.forPosition(duration, position, options)
            } ?: return
            val synced = plan.bars > 0 || plan.pulse
            val description = when {
                plan.style == DjStyle.ROLL -> "Loop roll"
                plan.style == DjStyle.BRAKE -> "Vinyl brake"
                plan.style == DjStyle.DROP -> "Bass drop"
                plan.style == DjStyle.VOCAL -> "${plan.bars} bars, vocal overlay"
                plan.style == DjStyle.EQ -> "EQ blend"
                plan.style == DjStyle.ECHO -> "Echo out"
                plan.style == DjStyle.SWEEP -> "Filter sweep"
                plan.pulse -> "${out!!.bpm.roundToInt()} → ${into!!.bpm.roundToInt()} BPM, Beat blend"
                plan.adaptive -> "Adaptive fade"
                plan.bars > 0 -> "${out!!.bpm.roundToInt()} → ${into!!.bpm.roundToInt()} BPM, ${plan.bars} bars"
                plan.filtered -> "Filtered fade"
                else -> "Crossfade"
            }
            val harmony = if (synced && out?.key != null && into?.key != null) {
                "${keyLabel(out.key)} → ${keyLabel(into.key)}"
            } else ""
            val detail = if (harmony.isEmpty()) description else "$description, $harmony"
            analysis.status.value = "Up next, $detail"
            analysis.preview.value = DjPreview(from.mediaId, next.mediaId, plan.startMs)
            while (plan.startMs - player.currentPosition > 12000) delay(250)
            val intro = kotlinx.coroutines.withTimeoutOrNull((plan.startMs - player.currentPosition - 550).coerceAtLeast(0)) {
                retry.read({ plan.startMs - player.currentPosition - 550 }) { timeout ->
                    analysis.prime(next, plan, duration, timeout)
                }
            } ?: return
            if (player.currentPosition + 450 >= plan.startMs || player.currentMediaItemIndex != index) return
            val lead = minOf(tail?.exitLeadMs ?: 0L, options.trimSeconds * 1000L)
            val mixer = DjMixer(transition, plan, intro, handoverPoint(plan, out, lead), next.mediaId)
            active = mixer
            bus.mixer = mixer
            // The renderer queues the continuation before the listener hears
            // the boundary. Keep the mix label until the player changes items.
            while (player.currentMediaItemIndex == index && player.playerError == null &&
                player.playbackState != Player.STATE_ENDED && (bus.mixer === mixer || mixer.started)) {
                val elapsed = player.currentPosition - plan.startMs
                if (elapsed >= 0) {
                    analysis.status.value = "Mixing, $detail"
                    analysis.progress.value = (elapsed.toFloat() / plan.lengthMs).coerceIn(0f, 1f)
                }
                delay(if (elapsed < -500) 150 else 40)
            }
        } finally {
            analysis.preview.value = null
            analysis.progress.value = null
            player.removeListener(listener)
            if (bus.mixer === active) bus.mixer = null
        }
    }
}
