package app.norppa.data.remote

import kotlinx.coroutines.CancellationException

/**
 * [block], or null when it failed.
 *
 * `runCatching` also catches [CancellationException], and for a write that is the wrong answer: the
 * caller has already rolled the button back, the coroutine is cancelled, and the request still
 * completes underneath. A cancelled coroutine is not a failure to absorb, so it is rethrown here and
 * only a real failure becomes null.
 */
internal inline fun <T> attempt(block: () -> T): T? = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}
