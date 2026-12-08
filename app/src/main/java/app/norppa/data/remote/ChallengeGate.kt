package app.norppa.data.remote

import android.net.Uri
import android.os.SystemClock
import android.webkit.CookieManager
import app.norppa.data.DiagnosticEvent
import app.norppa.data.EventLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/** A check the edge is waiting on: the page to show, and whether it refused outright. */
data class PendingChallenge(val url: String, val hardBlock: Boolean)

/** Why writes are off, when they are. */
enum class ReadOnlyReason { CHECK_LOOP, BLOCKED }

/**
 * The one place that understands what happens when SoundCloud's edge answers a write with a check.
 *
 * Measured, repeatedly, on a signed-in session: `GET` and `DELETE` are served, and the methods that
 * *create* something (`PUT`, `POST` — a like, a repost, a playlist edit) are answered `403` with a
 * `geo.captcha-delivery.com` URL while the client is in challenge state. That state is not something
 * this app can code its way out of — it survives a full cookie and storage wipe, it follows the client
 * across UA changes, and the same `initialCid` comes back to a plain curl on the same network. The only
 * thing that clears it is answering the check, and the only thing that can answer it is a browser engine
 * a person can touch.
 *
 * So the app asks. It asks once per refusal, in one sheet, from wherever the write came from — and when
 * the answer arrives it applies the cookie it earned everywhere the app sends cookies, reloads the bridge
 * page so the site's own scripts pick it up, and lets the refused write run again.
 *
 * The guards are about not becoming a wall: a dismissed check cools down before another is offered, and a
 * `t=bv` check is the edge declining this client outright rather than asking it to prove itself, so that
 * one is recorded as a block and not shown at all.
 */
@Singleton
class ChallengeGate @Inject constructor(
    private val session: SessionStore,
    private val eventLog: EventLog,
) {
    private val _pending = MutableStateFlow<PendingChallenge?>(null)
    val pending: StateFlow<PendingChallenge?> = _pending.asStateFlow()

    private val _readOnly = MutableStateFlow<ReadOnlyReason?>(null)
    val readOnly: StateFlow<ReadOnlyReason?> = _readOnly.asStateFlow()

    private val lock = Any()
    private var result: CompletableDeferred<Boolean>? = null
    private var dismissedAt = 0L

    /** The `datadome` value the edge refused with, so a pass can be told apart from the same token. */
    @Volatile
    var refusedToken: String? = null
        private set

    /**
     * Shows the check and waits for the answer. True only when a cookie was captured: a dismissed sheet
     * is a refusal, and a write must not claim to have landed.
     *
     * Calls are shared — a second write that hits the same wall joins the check already on screen rather
     * than stacking another one.
     */
    suspend fun solve(url: String): Boolean {
        if (isHardBlock(url)) {
            _readOnly.value = ReadOnlyReason.BLOCKED
            eventLog.diagnostic(DiagnosticEvent.CHALLENGE_UNSOLVED, code = 1)
            return false
        }
        if (SystemClock.elapsedRealtime() - dismissedAt < DISMISS_COOLDOWN_MS) return false
        val deferred = synchronized(lock) {
            result?.takeIf { it.isActive } ?: CompletableDeferred<Boolean>().also {
                result = it
                refusedToken = null
                _pending.value = PendingChallenge(url, hardBlock = false)
                eventLog.diagnostic(DiagnosticEvent.CHALLENGE_SHOWN)
            }
        }
        val passed = withTimeoutOrNull(WAIT_TIMEOUT_MS) { deferred.await() } ?: false
        synchronized(lock) {
            if (result === deferred && deferred.isActive) {
                deferred.complete(false)
                _pending.value = null
            }
        }
        return passed
    }

    /**
     * The sheet captured the cookie the answer earned. Apply it everywhere the app sends cookies.
     *
     * The value has to be stored domain-wide (`.soundcloud.com`), not host-only on `soundcloud.com`:
     * the writes go to `api-v2.soundcloud.com` and `graph.soundcloud.com`, and a host-only cookie is
     * never attached to those. It is also written into the stored session string, so the plain OkHttp
     * client stops presenting the challenge token it saved at login.
     */
    suspend fun onPassed(cookie: String) {
        val value = cookieValue(cookie) ?: return
        val pair = "datadome=$value"
        withContext(Dispatchers.Main) {
            runCatching {
                val jar = CookieManager.getInstance()
                for (origin in COOKIE_ORIGINS) {
                    jar.setCookie(origin, "$pair; Domain=.soundcloud.com; Path=/; Secure; SameSite=Lax")
                    jar.setCookie(origin, pair)
                }
                jar.flush()
            }
        }
        session.replaceCookie(pair)
        eventLog.diagnostic(DiagnosticEvent.CHALLENGE_PASSED) { put("len", value.length) }
        _readOnly.value = null
        finish(passed = true)
    }

    /**
     * The sheet found the edge's block page instead of a check: it has already decided about this client
     * and there is nothing to answer. Recorded as a block so writes stop asking and the app can say so.
     */
    fun onBlocked() {
        _readOnly.value = ReadOnlyReason.BLOCKED
        eventLog.diagnostic(DiagnosticEvent.CHALLENGE_UNSOLVED, code = 2)
        finish(passed = false)
    }

    fun onDismissed() {
        synchronized(lock) { dismissedAt = SystemClock.elapsedRealtime() }
        eventLog.diagnostic(DiagnosticEvent.CHALLENGE_DISMISSED)
        finish(passed = false)
    }

    fun clearReadOnly() {
        _readOnly.value = null
    }

    /**
     * Files the answer to one write. A 2xx means the session is good again; a check arriving right after
     * a solve means answering did not help this client, so writes go quiet for a while instead of putting
     * the same sheet up on every tap.
     */
    fun recordWrite(code: Int, body: String?, afterSolve: Boolean) {
        when {
            code in 200..299 -> {
                _readOnly.value = null
                dismissedAt = 0L
            }

            afterSolve && challengeUrlIn(code, body) != null -> {
                _readOnly.value = ReadOnlyReason.CHECK_LOOP
                eventLog.diagnostic(DiagnosticEvent.CHALLENGE_UNSOLVED)
            }
        }
    }

    private fun finish(passed: Boolean) {
        synchronized(lock) {
            result?.complete(passed)
            result = null
            _pending.value = null
        }
    }

    companion object {
        /** How long a refused write waits for the check to be answered before giving up. */
        private const val WAIT_TIMEOUT_MS = 5 * 60_000L

        /** After a dismissal, no check is shown for this long: one tap must not become a wall of them. */
        private const val DISMISS_COOLDOWN_MS = 20_000L

        /** Every origin a write can go to; a `datadome` the edge accepts has to reach all of them. */
        private val COOKIE_ORIGINS = listOf(
            "https://soundcloud.com",
            "https://api-v2.soundcloud.com",
            "https://graph.soundcloud.com",
        )

        /** The captcha address out of a `403` body, or null when the body is not that. */
        fun challengeUrlIn(code: Int, body: String?): String? {
            if (code != 403 || body == null || "captcha-delivery.com" !in body) return null
            return runCatching { JSONObject(body).optString("url") }.getOrNull()
                ?.takeIf { it.startsWith("https://") && "captcha-delivery.com" in it }
        }

        /**
         * The `datadome` value out of whatever the sheet handed over: a bare value, a `datadome=…` pair,
         * or a whole `Set-Cookie` string. Null when it is not that cookie at all.
         */
        fun cookieValue(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val pair = trimmed.split(';').first().trim()
            val value = when {
                pair.startsWith("datadome=") -> pair.removePrefix("datadome=")
                '=' !in pair -> pair
                else -> return null
            }
            return value.takeIf { it.length in 8..4096 && it.none { c -> c == '\n' || c == '\r' } }
        }

        /** `t=bv` is the edge saying no to this client at all, not asking it to prove itself. */
        private fun isHardBlock(url: String): Boolean =
            runCatching { Uri.parse(url).getQueryParameter("t") }.getOrNull() == "bv"
    }
}
