package app.norppa.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Main-thread transport selections. A new selection supersedes pending work, including station loads. */
internal class PlaybackRequests(private val scope: CoroutineScope) {
    private var current: Job? = null
    val pending get() = current?.isActive == true

    fun launch(block: suspend CoroutineScope.() -> Unit) {
        current?.cancel()
        // Install before starting because an immediate dispatcher can synchronously select another item.
        val next = scope.launch(start = CoroutineStart.LAZY, block = block)
        current = next
        next.start()
    }
}
