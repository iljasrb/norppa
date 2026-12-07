package app.norppa.data.remote

import app.norppa.data.DiagnosticEvent
import app.norppa.data.EventLog
import android.annotation.SuppressLint
import android.app.Activity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import javax.inject.Inject
import javax.inject.Singleton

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
) {

    /**
     * [webView] and [pageGeneration] are written on the main thread and read from the IO coroutines
     * that call [request], so they are volatile: a stale read would either accept a result from a
     * page that has since been replaced or touch a WebView that is already destroyed.
     */
    @Volatile private var webView: WebView? = null
    /** Bumped on every navigation, so a result from a page that has since been replaced is dropped. */
    @Volatile private var pageGeneration = 0
    private val callMutex = Mutex()
    private var nextCallId = 0

    @Volatile private var versionForGeneration = -1
    @Volatile private var appVersion: String? = null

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
        val wv = WebView(activity).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString = BROWSER_USER_AGENT
            setBackgroundColor(0x00000000)
            alpha = 0.01f
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                    if (view === webView || webView == null) pageGeneration++
                    versionForGeneration = -1
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    syncSessionFromCookies()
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
            loadUrl(BRIDGE_PAGE)
        }
        val container = FrameLayout(activity).apply {
            addView(wv, 1, 1)
            alpha = 0.01f
            isFocusable = false
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        (activity.window.decorView as? ViewGroup)?.addView(container, 1, 1)
        container.visibility = android.view.View.VISIBLE
        CookieManager.getInstance().setAcceptCookie(true)
        webView = wv
        pageGeneration++
    }

    /**
     * Signs the bridge page out: cookies, DOM storage and the caches the site keeps. Without it the
     * WebView stays authenticated after the app's session is gone, and the next page load would hand
     * the session straight back through [syncSessionFromCookies].
     */
    suspend fun clearSession() = withContext(Dispatchers.Main) {
        runCatching {
            CookieManager.getInstance().apply {
                removeAllCookies(null)
                flush()
            }
            WebStorage.getInstance().deleteAllData()
        }
        webView?.let { wv ->
            runCatching {
                wv.clearCache(true)
                wv.clearHistory()
                wv.clearFormData()
            }
            pageGeneration++
            // Reload so the document and its scripts run signed out instead of on the old session.
            wv.loadUrl(BRIDGE_PAGE)
        }
        versionForGeneration = -1
        appVersion = null
    }

    fun detach() {
        webView?.let { wv ->
            (wv.parent as? ViewGroup)?.removeView(wv)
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
        if (session.accessToken == null) return
        val cookie = CookieManager.getInstance().getCookie("https://soundcloud.com") ?: return
        if (cookie.isBlank()) return
        val token = cookie.split(';')
            .map { it.trim() }
            .firstOrNull { it.startsWith("oauth_token=") }
            ?.substringAfter('=')
            ?.takeIf { it.length > 20 && !it.startsWith("null") }
        if (token != null && token != session.accessToken) {
            session.accessToken = token
            android.util.Log.d(TAG, "session token refreshed from cookies")
        }
        if (cookie != session.cookies) session.cookies = cookie
    }

    /**
     * Runs a write inside the bridge page. Transport failures come back as code 0 and are retried
     * once (after reloading the page if it was not usable), because a page that is still loading is
     * the common case right after a cold start.
     */
    suspend fun request(
        method: String,
        url: String,
        jsonBody: String? = null,
        timeoutMs: Long = 10_000L,
    ): BridgeResponse = callMutex.withLock {
        val startedAt = System.currentTimeMillis()
        var response = executeOnce(method, url, jsonBody, timeoutMs)
        if (response.transport && (method != "POST" || response.body in PRE_SEND_FAILURES)) {
            if (response.body == "page_unavailable") reloadPage()
            response = executeOnce(method, url, jsonBody, timeoutMs)
        }
        // A rotated client_id is the usual reason a write comes back 401; a 403 is the edge wall and
        // repeating it unchanged would only spend the same refusal twice.
        if (response.code == 401) {
            clientIdProvider.refresh(force = true)
            response = executeOnce(method, url, jsonBody, timeoutMs)
        }
        eventLog.diagnostic(
            DiagnosticEvent.SOUNDCLOUD_WEB_REQUEST,
            code = response.code,
            elapsedMs = System.currentTimeMillis() - startedAt,
        )
        android.util.Log.d(
            TAG,
            "$method ${url.substringAfter("soundcloud.com")} -> ${response.code} " +
                "in ${System.currentTimeMillis() - startedAt}ms ${response.body.take(80)}",
        )
        response
    }

    private suspend fun executeOnce(
        method: String,
        url: String,
        jsonBody: String?,
        timeoutMs: Long,
    ): BridgeResponse {
        val wv = webView ?: return BridgeResponse(0, "no_webview")
        val generation = awaitPage(wv) ?: return BridgeResponse(0, "page_unavailable")
        if (webView !== wv || pageGeneration != generation) return BridgeResponse(0, "page_reloaded")

        val clientId = clientIdProvider.cached() ?: clientIdProvider.refresh().orEmpty()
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
            session.accessToken?.takeIf { it.isNotBlank() }?.let {
                append("    xhr.setRequestHeader('Authorization', ${JSONObject.quote("OAuth $it")});\n")
            }
            if (jsonBody != null) append("    xhr.setRequestHeader('Content-Type', 'application/json');\n")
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

    private companion object {
        const val TAG = "NorppaBridge"
        const val BRIDGE_PAGE = "https://soundcloud.com/discover"
        const val PAGE_WAIT_MS = 8_000L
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
