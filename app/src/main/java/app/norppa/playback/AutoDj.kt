package app.norppa.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import app.norppa.data.DjSettings
import app.norppa.data.SettingsStore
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
internal data class DjPreview(val from: String, val to: String, val startMs: Long, val details: DjDetails? = null) {
    fun target(current: String?, next: String?): Long? =
        if (from == current && to == next) (startMs - 6000L).coerceAtLeast(0L) else null

    fun matches(current: MediaItem, next: MediaItem) = from == current.mediaId && to == next.mediaId
}

/** What the planner decided, for the info card. Times are positions in each song. */
internal data class DjDetails(
    val move: String,
    val next: String?,
    val lengthMs: Long,
    val switchMs: Long,
    val landingMs: Long,
    val exit: String?,
    val landing: String?,
    val tempo: Pair<Double, Double>?,
    val matched: Boolean,
    val keys: Pair<Int, Int>?,
    val outDb: Double,
    val nextDb: Double,
    val wave: DjWave,
)

internal fun djDetails(move: String, next: String?, transition: DjTransition, plan: Blend, handover: Double,
                       before: Double, eased: Double): DjDetails {
    val tail = transition.tail
    val head = transition.head
    val switch = (handover * plan.lengthMs).toLong()
    val landing = plan.sourceAt(switch)
    fun DjWindow?.mark(ms: Long) = this?.phrases?.marks?.firstOrNull { kotlin.math.abs(it.atMs - ms) < 60 }?.kind
    val a = tail?.grid
    val b = head?.grid
    fun db(gain: Double) = 20 * kotlin.math.log10(gain)
    return DjDetails(
        move, next, plan.lengthMs, switch, landing,
        when (tail.mark(plan.startMs + switch)) {
            Mark.DROP -> "Drop"
            Mark.ENTRY, Mark.PHRASE -> "End of a phrase"
            null -> null
        },
        when (head.mark(landing)) {
            Mark.DROP -> "Drop"
            Mark.ENTRY -> "First beat of the groove"
            Mark.PHRASE -> "Start of a phrase"
            null -> null
        },
        if (a != null && b != null) a.bpm to b.bpm else null,
        plan.speed != 1f,
        if (a?.key != null && b?.key != null) a.key to b.key else null,
        db(eased / before), db(matchedGain(eased, tail, head, plan.landingMs)),
        djWave(transition, plan, switch),
    )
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
                analysis.preview.value = null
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
                        analysis.preview.value = null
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
                    // A seek inside the same pair keeps the last plan on screen until the new one is ready.
                    if (skip != null || analysis.preview.value?.matches(item, next) == false) analysis.preview.value = null
                    if (skip != null || !player.isPlaying) {
                        if (analysis.preview.value == null) analysis.status.value = skip ?: "Waiting for playback"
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
                    if (attempt.isCancelled && player.currentMediaItemIndex == index &&
                        analysis.preview.value?.matches(item, next) == true) {
                        analysis.status.value = "Up next"
                        continue
                    }
                    analysis.preview.value = null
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
        var playhead: kotlinx.coroutines.Job? = null
        try {
            if (analysis.preview.value == null) analysis.status.value = "Finding beats and phrases…"
            val retry = DjRetry()
            val transition = analysis.transition(from, next, duration, options, retry) {
                player.currentPosition
            } ?: return
            val tail = transition.tail
            val head = transition.head
            val out = tail?.grid
            while (!player.isPlaying) delay(100)
            val position = player.currentPosition
            val plan = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                transition.forPosition(duration, position, options)
            } ?: return
            val description = when {
                plan.style == DjStyle.LONG -> "Long blend"
                plan.style == DjStyle.SURPRISE -> "Surprise drop"
                plan.style == DjStyle.DROP_SWAP -> "Drop to drop"
                plan.style == DjStyle.BASS_SWAP -> "Bass swap"
                plan.style == DjStyle.CUT -> "Beat cut"
                plan.style == DjStyle.ROLL -> "Loop roll"
                plan.style == DjStyle.BRAKE -> "Vinyl brake"
                plan.style == DjStyle.DROP -> "Bass drop"
                plan.style == DjStyle.VOCAL -> "Vocal overlay"
                plan.style == DjStyle.EQ -> "EQ blend"
                plan.style == DjStyle.ECHO -> "Echo out"
                plan.style == DjStyle.SWEEP -> "Filter sweep"
                plan.pulse -> "Beat blend"
                plan.adaptive -> "Adaptive fade"
                plan.bars > 0 -> "${plan.bars}-bar blend"
                plan.filtered -> "Filtered fade"
                else -> "Crossfade"
            }
            val lead = minOf(tail?.exitLeadMs ?: 0L, options.trimSeconds * 1000L)
            val handover = handoverPoint(plan, out, lead)
            val before = bus.gain
            // Finish before the overlap, slowly enough that nobody hears it move.
            bus.ease(easedGain(before, plan, tail, head), (plan.startMs - player.currentPosition) / 1000.0 - 2)
            analysis.status.value = "Up next"
            val details = djDetails(description, next.mediaMetadata.title?.toString(), transition, plan, handover, before, bus.gain)
            analysis.preview.value = DjPreview(from.mediaId, next.mediaId, plan.startMs, details)
            playhead = CoroutineScope(currentCoroutineContext()).launch {
                while (true) {
                    val elapsed = player.currentPosition - plan.startMs
                    val ahead = details.wave.fromMs - elapsed
                    analysis.progress.value = if (ahead > 0) null else elapsed.toFloat() / plan.lengthMs
                    delay(if (ahead > 500) 400 else 40)
                }
            }
            val drop = plan.endsEarly
            // A landing deep in the next track needs more of it downloaded first.
            while (plan.startMs - player.currentPosition > (if (drop) 25000 else 12000)) delay(250)
            if (drop) bus.preloadUs = plan.sourceAt(plan.lengthMs) * 1000
            val intro = kotlinx.coroutines.withTimeoutOrNull((plan.startMs - player.currentPosition - 550).coerceAtLeast(0)) {
                retry.read({ plan.startMs - player.currentPosition - 550 }) { timeout ->
                    analysis.prime(next, plan, duration, timeout)
                }
            } ?: return
            if (player.currentPosition + 450 >= plan.startMs || player.currentMediaItemIndex != index) return
            val mixer = DjMixer(transition, plan, intro, handover, next.mediaId, bus.gain, from.mediaId)
            if (drop) {
                // Request the continuation before publishing the mixer. Once the first
                // mixed frame is written it is too late to fall back without a jump.
                bus.preloadUs = mixer.plannedResumeUs
                while (needsDjBuffer((player.currentPosition - duration) * 1000,
                        player.totalBufferedDuration * 1000, mixer.plannedResumeUs)) {
                    if (player.currentPosition + 550 >= plan.startMs || player.playerError != null) return
                    delay(80)
                }
                if (player.currentPosition + 450 >= plan.startMs || player.currentMediaItemIndex != index) return
            }
            active = mixer
            bus.mixer = mixer
            // The renderer queues the continuation before the listener hears
            // the boundary. Keep the mix label until the player changes items.
            while (player.currentMediaItemIndex == index && player.playerError == null &&
                player.playbackState != Player.STATE_ENDED && (bus.mixer === mixer || mixer.started)) {
                val elapsed = player.currentPosition - plan.startMs
                if (elapsed >= 0) analysis.status.value = "Mixing"
                delay(if (elapsed < -500) 150 else 40)
            }
        } finally {
            playhead?.cancel()
            bus.preloadUs = 0L
            analysis.progress.value = null
            player.removeListener(listener)
            if (bus.mixer === active) bus.mixer = null
        }
    }
}
