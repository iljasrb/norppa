package app.norppa.data.remote

import android.annotation.SuppressLint
import android.app.Activity
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import app.norppa.data.DiagnosticEvent
import app.norppa.data.EventLog
import app.norppa.di.ApplicationScope
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener

data class BridgeResponse(val code: Int, val body: String) {
    val ok: Boolean get() = code in 200..299

    /** Transport failures keep their reason in the body, so callers can tell them from HTTP codes. */
    val transport: Boolean get() = code == 0

    /** It never left the phone, so sending it another way cannot do it twice. */
    val unsent: Boolean get() = transport && body in PRE_SEND_FAILURES

    internal companion object {
        val PRE_SEND_FAILURES = setOf("no_webview", "page_unavailable", "page_reloaded")
    }
}

/**
 * Runs writes as `XMLHttpRequest`s inside a WebView that shares the login session. SoundCloud's edge
 * protection (DataDome) refuses them from a plain HTTP client, even with perfect headers.
 *
 *  - The document has to be a live soundcloud.com page before a call is made ([awaitPage]).
 *  - Every call carries the session's cookies (`withCredentials`): without them a read passes, and a write
 *    is answered 403.
 *  - The result is polled out of a slot on `window`, so a lost callback cannot turn a fast failure into a
 *    timeout.
 */
@Singleton
class WebBridge @Inject constructor(
    private val session: SessionStore,
    private val clientIdProvider: ClientIdProvider,
    private val eventLog: EventLog,
    private val challenge: ChallengeGate,
    private val limit: RateLimit,
    private val vault: CookieVault,
    private val renewal: SessionRenewal,
    @ApplicationScope private val scope: CoroutineScope,
) {

    /** Both are written on the main thread and read from the IO coroutines that call [request]. */
    @Volatile private var webView: WebView? = null
    @Volatile private var attaching = false
    /** The jar was emptied for another account to sign in, and is not the current one's. */
    private var signingIn = false
    /** Bumped on every navigation, so a result from a page that has since been replaced is dropped. */
    @Volatile private var pageGeneration = 0
    private val callMutex = Mutex()
    private var nextCallId = 0
    private var lastSessionRefreshAt: Long? = null
    private var lastCheckedAt = 0L
    @Volatile private var lastCheckedToken: String? = null
    private var lastRejectedToken: String? = null
    private var hydrated = false
    @Volatile private var sessionRefresh: CompletableDeferred<String>? = null

    @Volatile private var versionForGeneration = -1
    @Volatile private var appVersion: String? = null

    /** After a page that would not load, calls are refused at once instead of each waiting for it in turn. */
    @Volatile private var pageUnhealthyUntil = 0L

    private val resetLock = Any()
    @Volatile private var lastEdgeReset = 0L

    /** Starting a WebView takes long enough to hold up the app's first frame. */
    suspend fun attachAfterFirstFrame(activity: Activity) {
        attaching = true
        try {
            // A frame is drawn after its callbacks have run, so the second one means the first is out.
            repeat(2) { awaitFrame() }
            callMutex.withLock {
                val profile = session.profile.value
                // The app was closed in the middle of a switch or a sign-in.
                if (!signingIn && !vault.isHolding(profile)) vault.open(profile)
            }
            attach(activity)
        } finally {
            attaching = false
        }
    }

    /**
     * Parks the bridge in [activity]'s window, because Chromium throttles a WebView without one. Attaching to
     * another activity replaces the WebView, which belongs to a window that is gone.
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun attach(activity: Activity) {
        val existing = webView
        if (existing != null && existing.context === activity) return
        if (existing != null) detach()
        val wv = object : WebView(activity) {
            /** Never a touch target: this view exists to run a page, not to be used. */
            override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean = false
        }.apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString = androidWebUserAgent()
            setBackgroundColor(0x00000000)
            alpha = 0.01f
            // Invisible to the eye only: a screen reader would otherwise walk the whole site.
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            isClickable = false
            isFocusable = false
            isFocusableInTouchMode = false
            webViewClient = object : WebViewClient() {
                @Volatile private var trustedPage = false

                override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                    trustedPage = url?.startsWith("https://soundcloud.com/") == true ||
                        url?.startsWith("https://m.soundcloud.com/") == true
                    if (view === webView || webView == null) pageGeneration++
                    versionForGeneration = -1
                }

                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    val refresh = sessionRefresh
                    if (refresh != null && trustedPage && view === webView &&
                        carriesWebSession(request.url.scheme, request.url.host)
                    ) {
                        val header = request.requestHeaders.entries
                            .firstOrNull { it.key.equals("Authorization", ignoreCase = true) }?.value
                        oauthTokenFromHeader(header)?.takeIf { it != session.accessToken }?.let(refresh::complete)
                    }
                    return null
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    if (view !== webView || !trustedPage) return
                    pageUnhealthyUntil = 0L
                    syncSessionFromCookies()
                    val refresh = sessionRefresh
                    val previous = session.accessToken
                    if (refresh != null && previous != null) {
                        view.evaluateJavascript(readSoundCloudPageToken) { raw ->
                            if (view === webView && refresh === sessionRefresh) {
                                val token = decodePageToken(raw)
                                if (token != null && token != previous) refresh.complete(token)
                                else view.evaluateJavascript("Array.isArray(window.__sc_hydration)") { ready ->
                                    if (ready == "true" && refresh === sessionRefresh && view === webView) hydrated = true
                                }
                            }
                        }
                    }
                    logBridgeSession()
                    // Asked on its own coroutine: a page-load callback must not wait on the evaluator.
                    scope.launch { probeEnvironment() }
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: WebResourceError,
                ) {
                    if (request.isForMainFrame) {
                        android.util.Log.d(TAG, "bridge page error: ${error.errorCode} ${error.description}")
                    }
                }
            }
        }
        // Full size: a page one pixel wide on a phone is a signal the edge reads.
        val container = FrameLayout(activity).apply {
            addView(
                wv,
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            alpha = 0.01f
            // Invisible to the eye only: a screen reader would otherwise walk the whole site.
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            isFocusable = false
            isClickable = false
        }
        // Behind the content. On top it would swallow every tap.
        val decor = activity.window.decorView as? ViewGroup
        decor?.addView(
            container,
            0,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        container.visibility = android.view.View.VISIBLE
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        webView = wv
        pageGeneration++
        wv.loadUrl(BRIDGE_PAGE)
    }

    /**
     * Turns the bridge page into [profile]'s: its cookies in the jar, and nothing left of whoever was
     * there. Without that the next page load would hand the old session straight back.
     */
    suspend fun showAccount(profile: Long) = callMutex.withLock {
        withContext(Dispatchers.Main) {
            signingIn = profile != session.profile.value
            // Off the site first, so the old page cannot write its cookies back.
            webView?.let {
                pageGeneration++
                it.loadUrl("about:blank")
            }
            vault.open(profile)
            WebStorage.getInstance().deleteAllData()
            lastRejectedToken = null
            if (profile != GUEST) loadBridgePage()
        }
    }

    /** [profile] just signed in, in a page that shares this one's cookies. */
    suspend fun adoptSession(profile: Long) = callMutex.withLock {
        withContext(Dispatchers.Main) {
            vault.adopt(profile)
            signingIn = false
            lastRejectedToken = null
            loadBridgePage()
        }
    }

    suspend fun forgetSession(profile: Long) = callMutex.withLock { vault.forget(profile) }

    private fun loadBridgePage() {
        versionForGeneration = -1
        appVersion = null
        webView?.let {
            pageGeneration++
            it.loadUrl(BRIDGE_PAGE)
        }
    }

    fun detach(activity: Activity? = null) {
        if (activity != null && webView?.context !== activity) return
        webView?.let { wv ->
            val container = wv.parent as? ViewGroup
            container?.removeView(wv)
            (container?.parent as? ViewGroup)?.removeView(container)
            wv.destroy()
        }
        webView = null
        pageGeneration++
    }

    // Page loads can rotate a token independently of the HTTP client. An
    // observed token is only a candidate until /me confirms the account.
    private fun syncSessionFromCookies() {
        val owner = session.sessions.value.active ?: return
        if (signingIn || !vault.holds(owner.id)) return
        val web = webSession(lastRejectedToken) { CookieManager.getInstance().getCookie(it) }
        val refresh = sessionRefresh
        if (refresh != null) {
            web?.token?.takeIf { it != owner.token }?.let(refresh::complete)
            return
        }
        scope.launch(Dispatchers.Main) {
            callMutex.withLock {
                if (!ownsJar(owner)) return@withLock
                if (web != null && web.token != owner.token) {
                    val id = clientIdProvider.get() ?: return@withLock
                    if (renewal.verify(owner.id, web.token, id) == Identity.MATCH && ownsJar(owner)) {
                        session.accept(owner, web.token, web.cookies)
                        vault.stage(owner.id, null)
                    } else return@withLock
                } else if (web != null && web.cookies != owner.cookies) {
                    session.setCookies(apiCookies(web.cookies, owner.token) ?: return@withLock)
                }
                vault.keep()
            }
        }
    }

    private fun ownsJar(owner: Account) =
        !signingIn && vault.holds(owner.id) && session.sessions.value.owns(owner)

    /** Also runs on foreground entry and periodically while Norppa is visible. */
    suspend fun maintainSession() {
        val owner = session.sessions.value.active ?: return
        val proactive = dueSoon(owner.token, System.currentTimeMillis() / 1000)
        if (!proactive && lastCheckedToken == owner.token &&
            SystemClock.elapsedRealtime() - lastCheckedAt < 15 * 60_000L) return
        callMutex.withLock { recoverSessionLocked(owner.token, proactive) }
    }

    suspend fun recoverSession(rejectedToken: String): String? {
        // Attachment takes callMutex itself. Never wait for it inside the lock.
        if (attaching) withTimeoutOrNull(ATTACH_WAIT_MS) { while (attaching) delay(20) }
        return callMutex.withLock { recoverSessionLocked(rejectedToken) }
    }

    private suspend fun recoverSessionLocked(rejectedToken: String, proactive: Boolean = false): String? = withContext(Dispatchers.Main) {
        val owner = session.sessions.value.active ?: return@withContext null
        if (owner.token != rejectedToken || signingIn) return@withContext null
        if (lastCheckedToken == owner.token && SystemClock.elapsedRealtime() - lastCheckedAt < 3000L) return@withContext null
        val now = SystemClock.elapsedRealtime()
        if (lastRejectedToken == rejectedToken && lastSessionRefreshAt?.let { now - it < SESSION_REFRESH_COOLDOWN_MS } == true) {
            return@withContext null
        }
        if (!vault.isHolding(owner.id) || !ownsJar(owner)) return@withContext null
        var id = clientIdProvider.get() ?: return@withContext null
        var status = renewal.verify(owner.id, rejectedToken, id)
        if (status == Identity.REJECTED) {
            val newer = clientIdProvider.refresh(force = true)
            if (newer != null && newer != id) {
                id = newer
                status = renewal.verify(owner.id, rejectedToken, id)
            }
        }
        if (!ownsJar(owner)) return@withContext null
        if (status == Identity.MATCH) {
            lastCheckedToken = owner.token
            lastCheckedAt = now
            lastRejectedToken = null
            session.accept(owner, owner.token, owner.cookies)
            if (!proactive) return@withContext null
        } else if (status != Identity.REJECTED) return@withContext null
        if (status == Identity.REJECTED) lastRejectedToken = rejectedToken
        lastSessionRefreshAt = now

        suspend fun accept(token: String, grant: Grant.Rotated? = null): Identity {
            val identity = renewal.verify(owner.id, token, id)
            if (!ownsJar(owner)) return Identity.UNKNOWN
            if (identity == Identity.MATCH) {
                if (grant != null) vault.install(owner, grant)
                if (!ownsJar(owner)) return Identity.UNKNOWN
                val cookies = WEB_ORIGINS.mapNotNull { CookieManager.getInstance().getCookie(it) }
                    .firstOrNull { oauthTokenFromCookies(it) == token }
                if (!session.accept(owner, token, cookies)) return Identity.UNKNOWN
                vault.keep()
                vault.stage(owner.id, null)
                lastCheckedToken = token
                lastCheckedAt = SystemClock.elapsedRealtime()
                eventLog.diagnostic(DiagnosticEvent.BRIDGE_SESSION) { put("session_refreshed", true) }
            }
            return identity
        }

        // A single-use grant may have succeeded just before a network loss.
        vault.pending(owner.id)?.let { pending ->
            when (accept(pending.access, pending)) {
                Identity.MATCH -> return@withContext pending.access
                Identity.UNKNOWN -> return@withContext null
                else -> vault.stage(owner.id, null)
            }
        }
        val jar = CookieManager.getInstance()
        if (status == Identity.REJECTED) for (candidate in WEB_ORIGINS.mapNotNull { oauthTokenFromCookies(jar.getCookie(it)) }.distinct()) {
            if (candidate == rejectedToken) continue
            when (accept(candidate)) {
                Identity.MATCH -> return@withContext candidate
                Identity.UNKNOWN -> return@withContext null
                else -> Unit
            }
        }

        val secret = vault.refreshCookie(owner)
        var definitive = secret == null
        if (secret != null && ownsJar(owner)) {
            // Complete the bounded exchange and persist its result even if the
            // requesting screen disappears during rotation.
            val result = withContext(kotlinx.coroutines.NonCancellable) {
                renewal.rotate(secret, tokenClientId(owner.token) ?: id).also {
                    if (it is Grant.Rotated && session.sessions.value.owns(owner)) vault.stage(owner.id, it)
                }
            }
            if (!ownsJar(owner)) return@withContext null
            if (result is Grant.Rotated) {
                return@withContext result.access.takeIf { accept(it, result) == Identity.MATCH }
            }
            definitive = result == Grant.Invalid
        }

        // Only a completed browser recovery can confirm that no session is
        // available. Background, timeout, network or challenge failures are temporary.
        if (status == Identity.MATCH) return@withContext null
        val wv = webView ?: return@withContext null
        if (wv.windowVisibility != View.VISIBLE || !ownsJar(owner)) return@withContext null
        val refresh = CompletableDeferred<String>()
        hydrated = false
        sessionRefresh = refresh
        val token = try {
            pageUnhealthyUntil = 0L
            loadBridgePage()
            withTimeoutOrNull(SESSION_REFRESH_WAIT_MS) { refresh.await() }
        } finally {
            sessionRefresh = null
        }
        if (wv !== webView || !ownsJar(owner)) return@withContext null
        if (!token.isNullOrEmpty() && token != rejectedToken) {
            return@withContext token.takeIf { accept(it) == Identity.MATCH }
        }
        if (definitive && hydrated && renewal.verify(owner.id, rejectedToken, id) == Identity.REJECTED &&
            ownsJar(owner) && wv === webView) {
            session.requireSignIn(owner)
        }
        null
    }

    /**
     * The shape of a response body, as a fixed name for the log: a 403 with the edge's challenge page was never
     * weighed on its merits, and one with api-v2's JSON was.
     */
    private fun bodyKind(body: String): String = when {
        body.isBlank() -> "empty"
        body.contains("captcha-delivery", ignoreCase = true) ||
            body.contains("datadome", ignoreCase = true) -> "edge_challenge"
        body.trimStart().startsWith("<") -> "html"
        body.trimStart().startsWith("{") || body.trimStart().startsWith("[") -> "json"
        else -> "text"
    }

    /** api-v2's own words for a refusal (`{"errors":[{"error_message":"…"}]}`), capped. */
    private fun apiReason(body: String): String? = runCatching {
        JSONObject(body).optJSONArray("errors")?.optJSONObject(0)
            ?.optString("error_message")
            ?.takeIf { it.isNotBlank() }
            ?.take(120)
    }.getOrNull()

    /**
     * How many cookies api-v2 gets, and whether the page has a session: a signed-out bridge looks just like a
     * broken login. The values are never written down.
     */
    private fun cookieSnapshot(): Pair<Int, Boolean> = runCatching {
        val raw = CookieManager.getInstance().getCookie(API_HOST).orEmpty()
        val names = raw.split(';').map { it.trim().substringBefore('=') }.filter { it.isNotEmpty() }
        names.size to (webSession(null) { CookieManager.getInstance().getCookie(it) } != null)
    }.getOrDefault(0 to false)

    /**
     * Logs what the page's JavaScript says about its environment, which is what bot detection asks. Numbers and
     * booleans only: nothing here identifies the account.
     */
    private suspend fun probeEnvironment() {
        val wv = webView ?: return
        evalOnMain(wv, PROBE_JS)
        // The frame counter fills itself in after ~90 ms of animation frames.
        delay(220)
        val raw = evalOnMain(wv, PROBE_READ_JS) ?: return
        val text = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull() ?: return
        val probe = runCatching { JSONObject(text) }.getOrNull() ?: return
        eventLog.diagnostic(DiagnosticEvent.BRIDGE_PROBE) {
            put("w", probe.optInt("w"))
            put("h", probe.optInt("h"))
            put("dpr", probe.optInt("dpr"))
            put("webdriver", probe.optInt("wd"))
            put("plugins", probe.optInt("pl"))
            put("chrome", probe.optInt("ch"))
            put("ua_data", probe.optInt("uad"))
            put("cores", probe.optInt("hw"))
            put("touch", probe.optInt("tou"))
            put("visible", probe.optInt("vis"))
            put("frames", probe.optInt("raf"))
            put("ua_len", probe.optInt("ual"))
        }
    }

    /** Logs whether the bridge page is signed in. If it is not, reads pass and writes are answered 403. */
    private fun logBridgeSession() {
        val (cookieCount, hasSession) = cookieSnapshot()
        eventLog.diagnostic(DiagnosticEvent.BRIDGE_SESSION) {
            put("cookies", cookieCount)
            put("session_cookie", hasSession)
            put("app_token", session.accessToken != null)
            put("app_user", session.userId != null)
        }
    }

    /**
     * Runs a write inside the bridge page.
     *
     * A write the edge answers with its check goes to [ChallengeGate], which puts it on screen. Once it is
     * answered the page is loaded again, for its scripts to pick up the new `datadome`, and the write repeated.
     * The lock is not held meanwhile: a check can take minutes.
     */
    suspend fun request(
        method: String,
        url: String,
        jsonBody: String? = null,
        timeoutMs: Long = 10_000L,
        solveChallenge: Boolean = method != "GET",
        contentType: String = "application/json",
    ): BridgeResponse {
        // `attempt` takes the lock itself. Wrapping it in the same mutex here deadlocked every write:
        // the mutex is not reentrant, so the coroutine parked on itself and the button never resolved.
        val profile = session.profile.value
        val first = attempt(method, url, jsonBody, timeoutMs, contentType, profile)
        if (method == "GET") return first
        challenge.recordWrite(first.code, first.body, afterSolve = false)
        val refused = ChallengeGate.challengeUrlIn(first.code, first.body) ?: return first
        if (!solveChallenge) return first

        // A block verdict has nothing to answer. Without the `datadome` that carries it, the edge asks its
        // question instead. Once per cooldown, so a refusal cannot become a loop of resets.
        if (challenge.readOnly.value == ReadOnlyReason.BLOCKED && claimEdgeReset()) {
            resetEdgeIdentity()
            return askOnceAfterReset(method, url, jsonBody, timeoutMs, contentType, profile)
        }

        if (!challenge.solve(refused)) return first
        // The answer put a new `datadome` in the jar; this document was written under the old one, and
        // its own scripts (the site's, and the edge's) only see the new token on a fresh load.
        reloadPage()
        val retried = attempt(method, url, jsonBody, timeoutMs, contentType, profile)
        challenge.recordWrite(retried.code, retried.body, afterSolve = true)
        return retried
    }

    /**
     * The write once, on a client whose verdict has just been dropped: if the edge still wants a
     * question answered, ask it here rather than making the person tap twice.
     */
    private suspend fun askOnceAfterReset(
        method: String,
        url: String,
        jsonBody: String?,
        timeoutMs: Long,
        contentType: String,
        profile: Long,
    ): BridgeResponse {
        val fresh = attempt(method, url, jsonBody, timeoutMs, contentType, profile)
        val asked = ChallengeGate.challengeUrlIn(fresh.code, fresh.body)
        if (asked == null) {
            challenge.recordWrite(fresh.code, fresh.body, afterSolve = false)
            return fresh
        }
        if (!challenge.solve(asked)) {
            challenge.recordWrite(fresh.code, fresh.body, afterSolve = false)
            return fresh
        }
        reloadPage()
        val answered = attempt(method, url, jsonBody, timeoutMs, contentType, profile)
        challenge.recordWrite(answered.code, answered.body, afterSolve = true)
        return answered
    }

    /**
     * One request, with the transport retries that belong to it: a page that is not usable yet is the
     * common case right after a cold start, and a rotated `client_id` is the usual reason for a `401`.
     */
    private suspend fun attempt(
        method: String,
        url: String,
        jsonBody: String?,
        timeoutMs: Long,
        contentType: String,
        profile: Long,
    ): BridgeResponse = callMutex.withLock {
        // Switched since: the token is another account's now, and so would the write be.
        if (session.profile.value != profile) return@withLock BridgeResponse(0, "account_changed")
        val startedAt = System.currentTimeMillis()
        var token = session.accessToken
        var response = executeOnce(method, url, jsonBody, timeoutMs, contentType, token)
        if (response.transport && (method != "POST" || response.unsent)) {
            if (response.body == "page_unavailable") reloadPage()
            token = session.accessToken
            response = executeOnce(method, url, jsonBody, timeoutMs, contentType, token)
        }
        if (response.code == 401) {
            val rejected = token
            val clientId = clientIdProvider.cached()
            val updated = rejected?.let { recoverSessionLocked(it) }
            val changedId = updated == null && clientIdProvider.refresh(force = true) != clientId
            if (session.profile.value != profile) return@withLock BridgeResponse(0, "account_changed")
            if (updated != null || changedId || session.accessToken != rejected) {
                token = session.accessToken
                response = executeOnce(method, url, jsonBody, timeoutMs, contentType, token)
            }
        }
        if (response.code == TOO_MANY) limit.hit(null)
        eventLog.diagnostic(
            DiagnosticEvent.SOUNDCLOUD_WEB_REQUEST,
            code = response.code,
            elapsedMs = System.currentTimeMillis() - startedAt,
        ) {
            put("method", method)
            put("path", url.substringAfter("soundcloud.com").substringBefore('?'))
            put("body_kind", bodyKind(response.body))
            put("body_len", response.body.length)
            // An empty 403 body is the edge answering; a JSON one is api-v2 refusing the call itself.
            // The two need opposite fixes, and the status code alone cannot tell them apart.
            if (bodyKind(response.body) == "json") {
                put("reason", apiReason(response.body))
            }
            val (cookieCount, hasSession) = cookieSnapshot()
            put("cookies", cookieCount)
            put("session_cookie", hasSession)
            put("app_token", session.accessToken != null)
        }
        android.util.Log.d(
            TAG,
            "$method ${url.substringAfter("soundcloud.com").substringBefore('?')} -> ${response.code} " +
                "in ${System.currentTimeMillis() - startedAt}ms (${bodyKind(response.body)})",
        )
        response
    }

    private suspend fun executeOnce(
        method: String,
        url: String,
        jsonBody: String?,
        timeoutMs: Long,
        contentType: String = "application/json",
        token: String?,
    ): BridgeResponse {
        val wv = webView ?: return BridgeResponse(0, "no_webview")
        if (System.currentTimeMillis() < pageUnhealthyUntil) return BridgeResponse(0, "page_unavailable")
        val generation = awaitPage(wv) ?: run {
            pageUnhealthyUntil = System.currentTimeMillis() + PAGE_UNHEALTHY_MS
            return BridgeResponse(0, "page_unavailable")
        }
        if (webView !== wv || pageGeneration != generation) return BridgeResponse(0, "page_reloaded")

        // An empty `client_id=` is a request the server refuses; say why instead of sending it.
        val clientId = clientIdProvider.cached() ?: clientIdProvider.refresh()
        if (clientId.isNullOrBlank()) return BridgeResponse(0, "no_client_id")
        val fullUrl = buildString {
            append(url)
            append(if ('?' in url) '&' else '?')
            append("client_id=").append(clientId)
            appVersion(wv, generation)?.let { append("&app_version=").append(it) }
            append("&app_locale=en")
        }
        val slot = "__norppaCall${nextCallId++}"
        val readJs = "(function () { var s = window.$slot; return (s && s.done) ? s.result : null; })()"

        val script = buildString {
            append("(function () {\n")
            append("  window.$slot = { done: false, result: null };\n")
            append("  try {\n")
            append("    var xhr = new XMLHttpRequest();\n")
            append("    xhr.open(${JSONObject.quote(method)}, ${JSONObject.quote(fullUrl)}, true);\n")
            append("    xhr.withCredentials = true;\n")
            append("    xhr.timeout = ${timeoutMs - 500};\n")
            append("    xhr.setRequestHeader('Accept', 'application/json, text/javascript, */*; q=0.1');\n")
            token?.takeIf { it.isNotBlank() }?.let {
                append("    xhr.setRequestHeader('Authorization', ${JSONObject.quote("OAuth $it")});\n")
            }
            if (jsonBody != null) {
                append("    xhr.setRequestHeader('Content-Type', ${JSONObject.quote(contentType)});\n")
            }
            append("    function finish(code, body, error) {\n")
            append("      if (!window.$slot) return;\n")
            append("      window.$slot.result = JSON.stringify({ code: code, body: body, error: error });\n")
            append("      window.$slot.done = true;\n")
            append("    }\n")
            append("    xhr.onload = function () { finish(xhr.status, xhr.responseText, null); };\n")
            append("    xhr.onerror = function () { finish(0, null, 'network_or_cors'); };\n")
            append("    xhr.ontimeout = function () { finish(0, null, 'request_timeout'); };\n")
            append("    xhr.onabort = function () { finish(0, null, 'request_aborted'); };\n")
            append("    xhr.send(${if (jsonBody == null) "null" else JSONObject.quote(jsonBody)});\n")
            append("  } catch (e) {\n")
            append("    window.$slot.result = JSON.stringify({ code: 0, body: null, error: String(e) });\n")
            append("    window.$slot.done = true;\n")
            append("  }\n")
            append("})();")
        }

        evalOnMain(wv, script)
        val raw = try {
            withTimeoutOrNull(timeoutMs + 2_500L) {
                var result: String? = null
                while (result == null && webView === wv && pageGeneration == generation) {
                    result = evalOnMain(wv, readJs)
                    if (result == null) delay(120)
                }
                result
            }
        } finally {
            withContext(kotlinx.coroutines.NonCancellable) {
                if (webView === wv) evalOnMain(wv, "try { delete window.$slot; } catch (e) {}")
            }
        }
        return decode(raw)
    }

    private fun decode(raw: String?): BridgeResponse {
        val json = runCatching { JSONTokener(raw.orEmpty()).nextValue() as? String }.getOrNull()
            ?: return BridgeResponse(0, if (raw.isNullOrBlank()) "no_result" else raw.take(120))
        val payload = runCatching { JSONObject(json) }.getOrNull() ?: return BridgeResponse(0, json.take(120))
        val code = payload.optInt("code")
        val body = payload.opt("body") as? String
        return if (code == 0) {
            BridgeResponse(0, payload.optString("error").ifBlank { "transport_error" })
        } else {
            BridgeResponse(code, body.orEmpty())
        }
    }

    /**
     * A usable document can be interactive before `onPageFinished`, and a redirect can leave that
     * callback pointing at a different document, so ask the page itself instead of trusting events.
     */
    private suspend fun awaitPage(wv: WebView): Int? {
        val deadline = System.currentTimeMillis() + PAGE_WAIT_MS
        while (System.currentTimeMillis() < deadline) {
            val generation = pageGeneration
            if (evalOnMain(wv, PAGE_READY_JS) == "true" && webView === wv && pageGeneration == generation) {
                return generation
            }
            delay(150)
        }
        return null
    }

    /**
     * Forgets the edge's verdict on this client: its `datadome` on every origin, and what it keeps in local
     * storage. A blocked client is answered with the block page; an unknown one with a check it can pass.
     */
    suspend fun resetEdgeIdentity() {
        withContext(Dispatchers.Main) {
            runCatching {
                val jar = CookieManager.getInstance()
                for (origin in EDGE_ORIGINS) {
                    jar.setCookie(origin, "datadome=; Max-Age=0; Domain=.soundcloud.com; Path=/")
                    jar.setCookie(origin, "datadome=; Max-Age=0; Path=/")
                }
                jar.flush()
            }
            webView?.let { wv ->
                runCatching {
                    wv.evaluateJavascript(
                        "(function(){ try { localStorage.removeItem('ddSession');" +
                            " sessionStorage.removeItem('ddSession'); } catch (e) {} })()",
                        null,
                    )
                }
            }
        }
        eventLog.diagnostic(DiagnosticEvent.BRIDGE_SESSION) { put("edge_reset", true) }
        reloadPage()
    }

    private suspend fun reloadPage() {
        val wv = webView ?: return
        withContext(Dispatchers.Main) { wv.loadUrl(BRIDGE_PAGE) }
        pageGeneration++
        awaitPage(wv)
    }

    /** `app_version` the web player would send; absent is fine, it only affects analytics. */
    private suspend fun appVersion(wv: WebView, generation: Int): String? {
        if (versionForGeneration == generation) return appVersion
        val raw = evalOnMain(wv, "(function () { return window.__sc_version || null; })()")
        val value = raw?.removeSurrounding("\"")?.takeIf { it.isNotBlank() && it != "null" }
        if (webView === wv && pageGeneration == generation) {
            versionForGeneration = generation
            appVersion = value
        }
        return value
    }

    private suspend fun evalOnMain(wv: WebView, js: String): String? = withContext(Dispatchers.Main) {
        val result = CompletableDeferred<String?>()
        wv.evaluateJavascript(js) { value -> result.complete(value?.takeIf { it != "null" }) }
        withTimeoutOrNull(3_000) { result.await() }
    }

    /** One edge-identity reset per [EDGE_RESET_COOLDOWN_MS], however many writes are refused. */
    private fun claimEdgeReset(): Boolean = synchronized(resetLock) {
        val now = System.currentTimeMillis()
        if (now - lastEdgeReset < EDGE_RESET_COOLDOWN_MS) return false
        lastEdgeReset = now
        true
    }

    private companion object {
        const val TAG = "NorppaBridge"

        /** Counts animation frames for ~90 ms: a painted page ticks, an occluded one does not. */
        const val PROBE_JS =
            "(function () {" +
                "  var d = {" +
                "    w: window.innerWidth, h: window.innerHeight," +
                "    dpr: Math.round(window.devicePixelRatio || 0)," +
                "    wd: (navigator.webdriver === true) ? 1 : 0," +
                "    pl: (navigator.plugins ? navigator.plugins.length : -1)," +
                "    ch: (window.chrome ? 1 : 0)," +
                "    uad: (navigator.userAgentData ? 1 : 0)," +
                "    hw: navigator.hardwareConcurrency || 0," +
                "    tou: ('ontouchstart' in window) ? 1 : 0," +
                "    vis: (document.visibilityState === 'visible') ? 1 : 0," +
                "    raf: -1," +
                "    ual: (navigator.userAgent || '').length" +
                "  };" +
                "  window.__norppaProbe = d;" +
                "  var n = 0;" +
                "  var start = Date.now();" +
                "  var tick = function () {" +
                "    n++;" +
                "    if (Date.now() - start < 90) { requestAnimationFrame(tick); }" +
                "    else { window.__norppaProbe.raf = n; }" +
                "  };" +
                "  try { requestAnimationFrame(tick); } catch (e) {}" +
                "  return 'pending';" +
                "})()"

        /** Reads the probe back once the frames above have had time to tick. */
        const val PROBE_READ_JS =
            "(function () { var d = window.__norppaProbe; return d ? JSON.stringify(d) : null; })()"
        const val BRIDGE_PAGE = "https://soundcloud.com/discover"

        /** The origin every write goes to; its cookie jar is the one that has to hold the session. */
        const val API_HOST = "https://api-v2.soundcloud.com"

        /** Every origin the edge can hand a `datadome` to. */
        val EDGE_ORIGINS = listOf("https://soundcloud.com", "https://api-v2.soundcloud.com", "https://graph.soundcloud.com")

        /** How long after a reset the app will not try another: a verdict needs time to be re-reached. */
        const val EDGE_RESET_COOLDOWN_MS = 10 * 60_000L
        const val PAGE_WAIT_MS = 8_000L
        const val SESSION_REFRESH_WAIT_MS = 4_000L
        const val ATTACH_WAIT_MS = 1_000L
        const val SESSION_REFRESH_COOLDOWN_MS = 60_000L

        /** How long a bridge that failed to load is reported unavailable instead of waited on. */
        const val PAGE_UNHEALTHY_MS = 20_000L
        /**
         * Must evaluate to a boolean: `evaluateJavascript` hands strings back JSON-quoted, so a
         * `'true'`/`'false'` string result would never compare equal to the literal below.
         */
        const val PAGE_READY_JS =
            "((location.origin === 'https://soundcloud.com' || " +
                "location.origin === 'https://m.soundcloud.com') && " +
                "(document.readyState === 'interactive' || document.readyState === 'complete'))"
    }
}
