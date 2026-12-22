package app.norppa.ui.components

import android.os.SystemClock
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class Tap(val constant: Int, val length: Long) {
    FAINT(if (Build.VERSION.SDK_INT >= 27) HapticFeedbackConstants.TEXT_HANDLE_MOVE else HapticFeedbackConstants.CLOCK_TICK, 45),
    LIGHT(HapticFeedbackConstants.CLOCK_TICK, 45),
    FIRM(HapticFeedbackConstants.VIRTUAL_KEY, 95),
    HEAVY(HapticFeedbackConstants.LONG_PRESS, 95),
}

/**
 * What each action feels like: a few taps of different weight in a rhythm of their own. Going forward,
 * on or in builds up; going back, off or out falls away.
 *
 * The numbers are pauses in milliseconds. A light tap lasts about 45 and a firm one about 90, and the
 * phone drops a tap that starts while a stronger one is still going, so no pause is shorter than that.
 */
enum class Haptic(private vararg val beats: Any) {
    /** A heartbeat that runs up to a thump. */
    LIKE(Tap.FAINT, 70, Tap.LIGHT, 70, Tap.FIRM, 130, Tap.HEAVY, 150, Tap.FAINT),
    UNLIKE(Tap.FIRM, 120, Tap.FAINT),

    PLAY(Tap.LIGHT, 65, Tap.FIRM),
    PAUSE(Tap.FIRM, 110, Tap.FAINT),
    NEXT(Tap.FAINT, 55, Tap.LIGHT, 55, Tap.FIRM),
    PREVIOUS(Tap.FIRM, 105, Tap.LIGHT, 55, Tap.FAINT),

    ON(Tap.LIGHT, 85, Tap.FIRM),
    OFF(Tap.FIRM, 110, Tap.LIGHT),
    /** Cards falling, never quite evenly. */
    SHUFFLE(Tap.LIGHT, 55, Tap.FAINT, 80, Tap.LIGHT, 55, Tap.FAINT, 95, Tap.FIRM),
    /** The same thing twice. */
    REPEAT(Tap.LIGHT, 60, Tap.FIRM, 160, Tap.LIGHT, 60, Tap.FIRM),

    /** An ordinary button. */
    PRESS(Tap.LIGHT),
    /** One step of many: a tab, a stepper, a row passed while dragging. */
    STEP(Tap.FAINT),

    /** The point where letting go will do it. */
    ARMED(Tap.FIRM),
    LIFT(Tap.LIGHT, 60, Tap.FIRM),
    DROP(Tap.HEAVY),
    REMOVED(Tap.LIGHT, 55, Tap.FAINT, 85, Tap.HEAVY),
    ;

    internal suspend fun play(view: View, tapped: (length: Long) -> Unit) {
        // Written as tap, pause, tap, pause, tap.
        for (beat in beats) {
            when (beat) {
                is Int -> delay(beat.toLong())
                is Tap -> {
                    view.performHapticFeedback(beat.constant)
                    tapped(beat.length)
                }
            }
        }
    }
}

/** Plays one [Haptic] at a time: a new one cuts off the end of the last, but not in the middle of a tap. */
class Haptics internal constructor(private val view: View, private val scope: CoroutineScope) {
    private var playing: Job? = null
    private var quietAt = 0L

    operator fun invoke(haptic: Haptic) {
        playing?.cancel()
        playing = scope.launch {
            delay(quietAt - SystemClock.uptimeMillis())
            haptic.play(view) { length -> quietAt = SystemClock.uptimeMillis() + length }
        }
    }
}

/** Goes through the system's touch feedback, so the phone's own setting for it applies. */
@Composable
fun rememberHaptics(): Haptics {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    return remember(view, scope) { Haptics(view, scope) }
}
