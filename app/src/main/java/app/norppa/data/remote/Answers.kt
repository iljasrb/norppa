package app.norppa.data.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async

/**
 * Answers worth keeping for a few minutes, and questions already on their way.
 *
 * Going back to a page, opening its list, and two screens that want the same thing are one request
 * instead of several. A null is "no answer": it goes to everyone who is waiting and is not kept.
 */
class Answers(
    private val scope: CoroutineScope,
    private val most: Int = 120,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class Kept(val value: Any, val at: Long)

    // Least recently used first.
    private val kept = LinkedHashMap<String, Kept>(16, 0.75f, true)
    private val asking = HashMap<String, Deferred<Any?>>()

    /**
     * The answer to [key], at most [maxAgeMs] old. The question runs in the app's scope: whoever asked
     * first may leave the page while somebody else still waits.
     */
    @Suppress("UNCHECKED_CAST")
    suspend fun <T : Any> get(key: String, maxAgeMs: Long, ask: suspend () -> T?): T? {
        val question = synchronized(this) {
            kept[key]?.takeIf { clock() - it.at < maxAgeMs }?.let { return it.value as T }
            asking[key] ?: scope.async(start = CoroutineStart.LAZY) {
                // Lazy, so that it is written down as asked before it can be answered.
                val self = coroutineContext[Job]
                val value = attempt { ask() }
                synchronized(this@Answers) {
                    // Forgotten meanwhile: what came back is already out of date.
                    if (asking[key] === self) {
                        asking.remove(key)
                        if (value != null) keep(key, value)
                    }
                }
                value
            }.also { asking[key] = it }
        }
        return question.await() as T?
    }

    private fun keep(key: String, value: Any) {
        kept[key] = Kept(value, clock())
        val oldest = kept.keys.iterator()
        while (kept.size > most) {
            oldest.next()
            oldest.remove()
        }
    }

    /** Drops every answer whose key starts with [prefix], and ignores those still on their way. */
    @Synchronized
    fun forget(prefix: String = "") {
        kept.keys.removeAll { it.startsWith(prefix) }
        asking.keys.removeAll { it.startsWith(prefix) }
    }
}
