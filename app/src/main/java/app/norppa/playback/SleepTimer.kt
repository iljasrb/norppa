package app.norppa.playback

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import app.norppa.data.SettingsStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** What the timer is set to. Kept between uses, so the panel opens the way it was left. */
@Serializable
data class SleepOptions(
    val minutes: Int = 30,
    val tracks: Int = 1,
    val byTracks: Boolean = false,
    /** Once the minutes are over, let the track that is playing end. */
    val finishTrack: Boolean = false,
    val fade: Boolean = true,
    val shake: Boolean = false,
)

/** A running timer: until [endsAtMs] on the clock, or, when that is 0, for [tracksLeft] more tracks. */
@Serializable
data class SleepPlan(
    val options: SleepOptions,
    val endsAtMs: Long = 0L,
    /** The one playing included. */
    val tracksLeft: Int = 0,
) {
    val timed: Boolean get() = endsAtMs > 0L

    /** The plan as it stands at [now]; null when its time is over. */
    fun at(now: Long): SleepPlan? = when {
        !timed || now < endsAtMs -> this
        options.finishTrack -> copy(endsAtMs = 0L, tracksLeft = 1)
        else -> null
    }

    /** How long there will still be sound, or null while that depends on tracks nobody has seen yet. */
    fun leftMs(now: Long, trackLeftMs: Long?): Long? = when {
        timed && options.finishTrack && trackLeftMs != null -> maxOf(endsAtMs - now, trackLeftMs)
        timed -> endsAtMs - now
        tracksLeft == 1 -> trackLeftMs
        else -> null
    }

    /** Null when the track that just ended was the last one. */
    fun afterTrack(): SleepPlan? = when {
        timed -> this
        tracksLeft > 1 -> copy(tracksLeft = tracksLeft - 1)
        else -> null
    }

    fun extended(now: Long): SleepPlan =
        if (options.byTracks) copy(tracksLeft = tracksLeft + 1)
        else copy(endsAtMs = maxOf(endsAtMs, now) + EXTENSION_MS, tracksLeft = 0)

    companion object {
        const val EXTENSION_MS = 10 * 60_000L

        fun of(options: SleepOptions, now: Long): SleepPlan =
            if (options.byTracks) SleepPlan(options, tracksLeft = options.tracks.coerceAtLeast(1))
            else SleepPlan(options, endsAtMs = now + options.minutes.coerceAtLeast(1) * 60_000L)
    }
}

internal const val FADE_MS = 30_000L

/** Squared, because loudness is heard that way: a straight line sounds like nothing and then a drop. */
internal fun fadedVolume(leftMs: Long?): Float {
    if (leftMs == null || leftMs >= FADE_MS) return 1f
    val share = leftMs.coerceAtLeast(0L).toFloat() / FADE_MS
    return share * share
}

/** Stops the music after a while. Belongs to [PlaybackConnection], and to the main thread like it. */
@Singleton
class SleepTimer @Inject constructor(
    @ApplicationContext context: Context,
    private val settings: SettingsStore,
) {
    interface Host {
        val isPlaying: Boolean
        /** What is left of the playing track, or null when its length is not known. */
        fun trackLeftMs(): Long?
        fun setVolume(volume: Float)
        fun pause()
        fun say(text: String)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val accelerometer: Sensor? = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private var host: Host? = null
    private var job: Job? = null
    private var listening = false
    private var faded = false

    private val _plan = MutableStateFlow<SleepPlan?>(null)
    val plan: StateFlow<SleepPlan?> = _plan.asStateFlow()
    val options: StateFlow<SleepOptions> = settings.sleepOptions
    val canShake: Boolean get() = accelerometer != null

    fun attach(host: Host) {
        this.host = host
        // A clock goes on while the app is gone; a count of tracks from another evening does not.
        settings.sleepPlan?.takeIf { it.timed && it.endsAtMs > System.currentTimeMillis() }?.let(::run)
            ?: run { settings.sleepPlan = null }
    }

    fun start(options: SleepOptions) {
        settings.setSleepOptions(options)
        run(SleepPlan.of(options, System.currentTimeMillis()))
    }

    fun cancel() {
        end()
        // Pausing during the fade must not leave the next play attenuated.
        fadeTo(1f)
    }

    /** A track played to its end. True when the music has to stop here. */
    fun trackEnded(): Boolean {
        val plan = _plan.value ?: return false
        val next = plan.at(System.currentTimeMillis())?.afterTrack()
        if (next != null) {
            set(next)
            return false
        }
        stop()
        return true
    }

    private fun set(plan: SleepPlan?) {
        if (_plan.value == plan) return
        _plan.value = plan
        settings.sleepPlan = plan
    }

    private fun run(plan: SleepPlan) {
        set(plan)
        job?.cancel()
        job = scope.launch {
            while (isActive) {
                val now = System.currentTimeMillis()
                val running = _plan.value?.at(now)
                if (running == null) {
                    stop()
                    break
                }
                set(running)
                val left = running.leftMs(now, host?.trackLeftMs())
                if (running.options.fade) fadeTo(fadedVolume(left)) else fadeTo(1f)
                listen(running.options.shake && left != null && left <= SHAKE_WINDOW_MS)
                delay(if (left == null) 1_000L else if (left < FADE_MS + 1_000) 100L else 1_000L)
            }
        }
    }

    private fun fadeTo(volume: Float) {
        if (volume == 1f && !faded) return
        faded = volume != 1f
        host?.setVolume(volume)
    }

    private fun stop() {
        val host = host
        val wasPlaying = host?.isPlaying == true
        if (wasPlaying) host.pause()
        // The volume comes back once nothing can be heard of it.
        scope.launch {
            if (wasPlaying) delay(400)
            if (_plan.value == null) fadeTo(1f)
        }
        end()
        if (wasPlaying) host.say("Sleep timer ended")
    }

    private fun end() {
        job?.cancel()
        job = null
        listen(false)
        set(null)
    }

    // ---- shaking ----

    private val shakes = object : SensorEventListener {
        private var firstAt = 0L

        override fun onSensorChanged(event: SensorEvent) {
            val (x, y, z) = event.values
            val force = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
            if (force < SHAKE_FORCE) return
            val now = SystemClock.elapsedRealtime()
            when {
                // One knock is the phone being put down; a shake goes back and forth.
                now - firstAt > SHAKE_WITHIN_MS -> firstAt = now
                now - firstAt > SHAKE_AT_LEAST_MS -> {
                    firstAt = 0L
                    extend()
                }
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private fun extend() {
        val plan = _plan.value ?: return
        run(plan.extended(System.currentTimeMillis()))
        host?.say(if (plan.options.byTracks) "One more track" else "10 more minutes")
    }

    private fun listen(on: Boolean) {
        if (on == listening || accelerometer == null) return
        listening = on
        if (on) sensors?.registerListener(shakes, accelerometer, SensorManager.SENSOR_DELAY_UI)
        else sensors?.unregisterListener(shakes)
    }

    private companion object {
        const val SHAKE_WINDOW_MS = 2 * 60_000L
        const val SHAKE_FORCE = 2.0f
        const val SHAKE_AT_LEAST_MS = 150L
        const val SHAKE_WITHIN_MS = 1_200L
    }
}
