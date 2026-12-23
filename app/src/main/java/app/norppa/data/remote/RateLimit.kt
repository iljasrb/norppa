package app.norppa.data.remote

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whether SoundCloud has asked for a break, and until when.
 *
 * One answer for the whole app: a 429 is about the client and not about one address, so a screen that
 * keeps asking would only make the break longer for all the others.
 */
@Singleton
class RateLimit internal constructor(private val clock: () -> Long) {

    @Inject constructor() : this(System::currentTimeMillis)

    private val _until = MutableStateFlow(0L)

    /** When requests may go out again, in epoch milliseconds. In the past, or zero, when they may now. */
    val until: StateFlow<Long> = _until.asStateFlow()

    private var strikes = 0
    private var lastStrikeAt = 0L

    fun remainingMs(): Long = (_until.value - clock()).coerceAtLeast(0L)

    /**
     * SoundCloud answered 429. It rarely says for how long, so without [askedMs] the break grows each
     * time: 5 s, 15 s, 45 s, 2 min, 5 min.
     */
    @Synchronized
    fun hit(askedMs: Long?) {
        val now = clock()
        // Requests that were already on their way are one refusal, not several.
        val sameBurst = strikes > 0 && now - lastStrikeAt < BURST_MS
        if (!sameBurst) {
            strikes = if (now - lastStrikeAt > FORGET_MS) 1 else strikes + 1
            lastStrikeAt = now
        }
        val wait = askedMs?.coerceIn(1_000L, MAX_ASKED_MS) ?: STEPS_MS[(strikes - 1).coerceIn(STEPS_MS.indices)]
        _until.value = maxOf(_until.value, now + wait)
    }

    private companion object {
        val STEPS_MS = longArrayOf(5_000, 15_000, 45_000, 120_000, 300_000)
        const val BURST_MS = 2_000L
        const val FORGET_MS = 10 * 60_000L

        /** A longer silence than this looks like a broken app. */
        const val MAX_ASKED_MS = 60 * 60_000L
    }
}

/**
 * Keeps every api-v2 call inside [limit].
 *
 * A short break is waited out, so the page just takes a moment longer. During a long one nothing is
 * sent and the caller gets its 429 straight away. A refused read is asked once more after a short
 * break; a write never is, because nothing says that it did not land.
 *
 * `/media/` is left out. Streams have a daily allowance of their own, which MusicRepository keeps.
 */
internal class RateLimitInterceptor(
    private val limit: RateLimit,
    private val patienceMs: Long = 6_000L,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url.encodedPath.startsWith("/media/")) return chain.proceed(request)
        if (!waitOut(chain)) {
            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(TOO_MANY)
                .message("Held back")
                .body("".toResponseBody())
                .build()
        }
        val response = chain.proceed(request)
        if (response.code != TOO_MANY) return response
        limit.hit(response.askedWaitMs())
        if (request.method != "GET" || limit.remainingMs() > patienceMs) return response
        response.close()
        waitOut(chain)
        return chain.proceed(request).also { if (it.code == TOO_MANY) limit.hit(it.askedWaitMs()) }
    }

    /** False when the break is longer than a page can be kept waiting. */
    private fun waitOut(chain: Interceptor.Chain): Boolean {
        while (true) {
            val left = limit.remainingMs()
            if (left == 0L) return true
            if (left > patienceMs) return false
            // In slices, so that leaving the page frees the thread.
            Thread.sleep(left.coerceAtMost(250L))
            if (chain.call().isCanceled()) throw IOException("Canceled")
        }
    }
}

internal const val TOO_MANY = 429

/** `Retry-After`, else the moment `X-Ratelimit-Reset` names, else null. */
internal fun Response.askedWaitMs(): Long? =
    header("Retry-After")?.let(::retryAfterMs)
        ?: header("X-Ratelimit-Reset")?.trim()?.toLongOrNull()
            ?.let { it * 1_000L - System.currentTimeMillis() }?.takeIf { it > 0 }

/** `Retry-After` as seconds or as an HTTP date; null when it is neither. */
internal fun retryAfterMs(value: String, now: Long = System.currentTimeMillis()): Long? {
    val text = value.trim()
    text.toLongOrNull()?.let { return it.coerceIn(0L, 86_400L) * 1_000L }
    return runCatching {
        ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - now
    }.getOrNull()?.coerceIn(0L, 86_400_000L)
}
