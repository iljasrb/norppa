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
}

/**
 * Writes (likes, follows, playlist edits) are refused by SoundCloud's edge protection (DataDome)
 * when they arrive from a plain HTTP client, even with perfect headers — it fingerprints the TLS
 * stack. They are allowed from a real browser context, so this runs them as `XMLHttpRequest`s
 * inside a 1px WebView that shares the login session.
 *
 * Three things matter for this to be reliable:
 *  - the document has to be a live soundcloud.com page before the call is made ([awaitPage]),
 *    otherwise the script runs on an error page and every call fails;
 *  - every call carries the session's cookies (`withCredentials`), because the edge weighs them
 *    per request: a read passes without them, a write is answered 403. Measured on `PUT
 *    playlists/{id}`: **200** on the `GET` and **403** on the `PUT` when the cookies were left
 *    out. api-v2 answers `access-control-allow-credentials: true`, so they are allowed;
 *  - the result is *polled* out of a slot on `window` instead of being pushed back through
 *    `addJavascriptInterface`, so a lost callback cannot turn a fast failure into a timeout.
 *
 * The WebView has to live in a window (Chromium throttles detached ones), so [attach] is called
 * once from the activity and the WebView stays parked at 1x1 px.
 */
@Singleton
class WebBridge @Inject constructor(
    private val session: SessionStore,
    private val clientIdProvider: ClientIdProvider,
    private val eventLog: EventLog,
    private val challenge: ChallengeGate,
    private val limit: RateLimit,
    private val vault: CookieVault,
    @ApplicationScope private val scope: CoroutineScope,
) {

    /**
     * [webView] and [pageGeneration] are written on the main thread and read from the IO coroutines
     * that call [request], so they are volatile: a stale read would either accept a result from a
     * page that has since been replaced or touch a WebView that is already destroyed.
     */
    @Volatile private var webView: WebView? = null
    @Volatile private var attaching = false
    /** The jar was emptied for another account to sign in, and is not the current one's. */
    private var signingIn = false
    /** Bumped on every navigation, so a result from a page that has since been replaced is dropped. */
    @Volatile private var pageGeneration = 0
    private val callMutex = Mutex()
    private var nextCallId = 0
    private var lastSessionRefreshAt: Long? = null
    private var lastRejectedToken: String? = null
    @Volatile private var sessionRefresh: CompletableDeferred<String>? = null

    @Volatile private var versionForGeneration = -1
    @Volatile private var appVersion: String? = null

    /**
     * After a page that would not load, the next calls would each pay the full page wait before
     * giving up, serialized behind one mutex. This parks them instead: a bridge that cannot load is
     * reported as unavailable at once, and the callers fall back immediately.
     */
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
     * Parks the bridge in [activity]'s window. Attaching twice to the same activity is a no-op;
     * attaching to a different one (a rotation, a re-created window) replaces the parked WebView,
     * because the old one belongs to a destroyed window: Chromium throttles a detached WebView, so
     * keeping it would both leak the Activity and make every write answer `page_unavailable`.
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
                                decodePageToken(raw)?.takeIf { it != previous }?.let(refresh::complete)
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
        // Full size, and behind the activity's own content rather than a 1x1 box in the corner. A
        // WebView whose viewport is one pixel is not a browser: the page's own scripts can measure
        // `innerWidth`, and a document that is 1 px wide while claiming a phone's screen is another
        // signal the edge reads. The size is free — the view is transparent and sits under the UI, so
        // it never takes a touch.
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
        // Under the activity's content, first in the decor's child order. On top it would be drawn
        // over the UI and — a WebView being a touch target in its own right — swallow every tap; the
        // app went unresponsive when it was placed there. Behind the content nothing reaches it, and
        // the page still lays out at the window's size rather than a 1x1 box.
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

    suspend fun forgetSession(profile: Long) = vault.forget(profile)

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

    /**
     * The site rotates `oauth_token` whenever it loads, which invalidates the token this app stored
     * at login: every authenticated call starts returning 401 while the bridge page keeps working.
     * Reading the cookie back after each load keeps the stored session in step with the browser.
     */
    private fun syncSessionFromCookies() {
        // Signing out clears cookies asynchronously; a page that finishes loading in between must
        // not write a token back into a session the user just ended.
        val previous = session.accessToken ?: return
        if (!vault.holds(session.profile.value)) return
        val jar = CookieManager.getInstance()
        val web = webSession(lastRejectedToken) { jar.getCookie(it) }
        val cookie = web?.cookies ?: jar.getCookie("https://soundcloud.com") ?: return
        if (cookie.isBlank()) return
        val token = web?.token
        if (token != null && token != previous) {
            sessionRefresh?.complete(token) ?: session.refreshToken(previous, token)
        }
        if (cookie != session.cookies) session.setCookies(cookie)
        scope.launch { vault.keep() }
    }

    /** A single page reload for concurrent 401s. The site can supply a token through a cookie or its own API calls. */
    suspend fun recoverSession(rejectedToken: String): String? = callMutex.withLock {
        recoverSessionLocked(rejectedToken)
    }

    private suspend fun recoverSessionLocked(rejectedToken: String): String? = withContext(Dispatchers.Main) {
        session.accessToken?.takeIf { it != rejectedToken }?.let { return@withContext it }
        // The first requests of a cold start can be refused before the bridge is there.
        if (attaching) withTimeoutOrNull(ATTACH_WAIT_MS) { while (attaching) delay(20) }
        val wv = webView ?: return@withContext null
        if (wv.windowVisibility != View.VISIBLE || session.accessToken != rejectedToken) return@withContext null
        val now = SystemClock.elapsedRealtime()
        if (lastRejectedToken == rejectedToken && lastSessionRefreshAt?.let { now - it < SESSION_REFRESH_COOLDOWN_MS } == true) {
            return@withContext null
        }
        lastRejectedToken = rejectedToken
        lastSessionRefreshAt = now
        val refresh = CompletableDeferred<String>()
        sessionRefresh = refresh
        val token = try {
            syncSessionFromCookies()
            if (!refresh.isCompleted) {
                pageUnhealthyUntil = 0L
                pageGeneration++
                wv.loadUrl(BRIDGE_PAGE)
            }
            withTimeoutOrNull(SESSION_REFRESH_WAIT_MS) { refresh.await() }
        } finally {
            sessionRefresh = null
        }
        if (token != null && wv === webView) session.refreshToken(rejectedToken, token)
        eventLog.diagnostic(DiagnosticEvent.BRIDGE_SESSION) { put("session_refreshed", token != null && wv === webView) }
        session.accessToken?.takeIf { it != rejectedToken }
    }

    /**
     * The shape of a response body, as a fixed name: `empty`, `json`, `html`, `edge_challenge` or
     * `text`. A 403 whose body is the edge's challenge page means the request was never weighed on
     * its merits; a 403 whose body is api-v2's own JSON means it was, and was refused. The status
     * code is the same both times, which is what made this undiagnosable from the export.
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
     * What the WebView's cookie jar holds: how many cookies api-v2 gets, and whether the web page has
     * a session cookie, which can be scoped to the page's own host. Values are never written down —
     * only the presence, because a bridge that is signed out is the one failure that looks identical
     * to a broken login.
     */
    private fun cookieSnapshot(): Pair<Int, Boolean> = runCatching {
        val raw = CookieManager.getInstance().getCookie(API_HOST).orEmpty()
        val names = raw.split(';').map { it.trim().substringBefore('=') }.filter { it.isNotEmpty() }
        names.size to (webSession(null) { CookieManager.getInstance().getCookie(it) } != null)
    }.getOrDefault(0 to false)

    /**
     * Writes down what the page's own JavaScript says about its environment: viewport, plugins,
     * `window.chrome`, `userAgentData`, `navigator.webdriver`, animation-frame liveness. These are the
     * questions bot detection asks, and they are the ones a WebView cannot answer the way a browser
     * does. Numbers and booleans only — nothing here identifies the account.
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

    /**
     * Writes down whether the page the bridge just loaded is a signed-in one. A `200` on the read and
     * a `403` on the write is what an anonymous bridge looks like from a button, and this is the one
     * line in the export that says which of the two it is.
     */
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
     * A create the edge refuses comes back as its check, and that check is the one thing the app cannot
     * code around: it follows the client, survives a cookie wipe, and only clears when it is answered.
     * So a refused write asks [ChallengeGate] to put it on screen (`solveChallenge`, on for everything
     * that creates something), waits for the answer, reloads this page — the site's own scripts have to
     * run again to pick up the new `datadome` — and asks the edge once more. Reads never take this path;
     * they are served as they are.
     *
     * The lock is deliberately not held across a solve: a check can take minutes, and deletes and page
     * loads must keep working while it is on screen.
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

        // A block verdict is not a question. While the client's `datadome` carries one, every ask is
        // answered with the block page, which has nothing to answer — so drop the verdict first and let
        // the rest of this run ask a client the edge has not seen. Measured: with the verdict, the sheet
        // shows "you have been blocked"; after the drop, the same address draws the slider, and answering
        // it makes the write land. One reset per cooldown, so a refusal cannot become a reset loop.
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
        if (response.transport && (method != "POST" || response.body in PRE_SEND_FAILURES)) {
            if (response.body == "page_unavailable") reloadPage()
            token = session.accessToken
            response = executeOnce(method, url, jsonBody, timeoutMs, contentType, token)
        }
        if (response.code == 401) {
            val rejected = token
            val updated = rejected?.let { recoverSessionLocked(it) }
            val clientId = clientIdProvider.cached()
            val changedId = updated == null && clientIdProvider.refresh(force = true) != clientId
            if (updated != null || changedId) {
                token = session.accessToken
                response = executeOnce(method, url, jsonBody, timeoutMs, contentType, token)
            }
            if (response.code == 401) token?.let(session::requireSignIn)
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
     * Forgets the edge's own identity for this client and starts a fresh one.
     *
     * `datadome` is not a login cookie — it is the verdict DataDome has reached about this client, and a
     * client holding a "blocked" one is answered with the block page until that verdict ages out. Dropping
     * it (here, on every origin a write goes to, and the session blob the edge keeps in local storage)
     * makes the next page load a first sighting, which is the only state in which the edge asks a question
     * instead of refusing outright. Measured: with the verdict still in the jar every create is refused
     * with the block page; after this, the same write is answered with the check a person can answer.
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
        val PRE_SEND_FAILURES = setOf("no_webview", "page_unavailable", "page_reloaded")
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
