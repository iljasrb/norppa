package app.norppa.data.remote

import android.annotation.SuppressLint
import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

data class BridgeResponse(val code: Int, val body: String) {
    val ok: Boolean get() = code in 200..299
}

/**
 * Writes (likes, follows, playlist edits) are refused by SoundCloud's edge protection (DataDome)
 * when they arrive from a plain HTTP client, even with perfect headers — it fingerprints the TLS
 * stack. They are allowed from a real browser context, so this runs them as `fetch()` inside a
 * 1px WebView that shares the login session's cookies.
 *
 * The WebView has to live in a window (Android throttles detached ones), so [attach] is called once
 * from the activity and the WebView stays parked at 1x1 px.
 */
@Singleton
class WebBridge @Inject constructor(private val session: SessionStore) {

    private var webView: WebView? = null
    private var loaded = false
    private val callMutex = Mutex()
    private val sequence = AtomicLong(0)
    private val pending = ConcurrentHashMap<String, CompletableDeferred<BridgeResponse>>()

    val available: Boolean get() = webView != null

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    fun attach(activity: Activity) {
        if (webView != null) return
        val wv = WebView(activity.applicationContext).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.userAgentString = BROWSER_USER_AGENT
            setBackgroundColor(0x00000000)
            alpha = 0.01f
            addJavascriptInterface(Bridge(this@WebBridge), "NorppaBridge")
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String?) {
                    loaded = true
                    syncSession()
                }
            }
            loadUrl("https://soundcloud.com/discover")
        }
        val container = FrameLayout(activity).apply {
            addView(wv, 1, 1)
            alpha = 0.01f
            isFocusable = false
        }
        (activity.window.decorView as? ViewGroup)?.addView(container, 1, 1)
        container.visibility = View.VISIBLE
        // Keep the cookies the player/auth flows already collected for this session.
        CookieManager.getInstance().setAcceptCookie(true)
        webView = wv
    }

    /**
     * The site rotates `oauth_token` whenever it loads, which invalidates the token this app stored
     * at login: every authenticated call starts returning 401 while the bridge page keeps working.
     * Reading the cookie back after each load keeps the stored session in step with the browser.
     */
    private fun syncSession() {
        val cookie = CookieManager.getInstance().getCookie("https://soundcloud.com") ?: return
        if (cookie.isBlank()) return
        val token = cookie.split(';')
            .map { it.trim() }
            .firstOrNull { it.startsWith("oauth_token=") }
            ?.substringAfter('=')
            ?.takeIf { it.length > 20 && !it.startsWith("null") }
        if (token != null && token != session.accessToken) {
            session.accessToken = token
            android.util.Log.d("NorppaBridge", "session token refreshed from cookies")
        }
        if (cookie != session.cookies) session.cookies = cookie
    }

    suspend fun request(
        method: String,
        url: String,
        jsonBody: String? = null,
        timeoutMs: Long = 20_000L,
    ): BridgeResponse = callMutex.withLock {
        val wv = webView ?: return@withLock BridgeResponse(0, "no_webview")
        val id = sequence.incrementAndGet().toString()
        val deferred = CompletableDeferred<BridgeResponse>()
        pending[id] = deferred
        val script = buildScript(id, method, url, jsonBody)
        wv.post { wv.evaluateJavascript(script, null) }
        try {
            withTimeout(timeoutMs) { deferred.await() }
        } catch (e: TimeoutCancellationException) {
            BridgeResponse(0, "timeout")
        } finally {
            pending.remove(id)
        }
    }

    private fun complete(id: String, code: Int, body: String) {
        pending.remove(id)?.complete(BridgeResponse(code, body))
    }

    private fun buildScript(id: String, method: String, url: String, jsonBody: String?): String {
        val bodyPart = if (jsonBody == null) "null" else JSONObject.quote(jsonBody)
        return """
            (function() {
              var headers = { 'Accept': 'application/json, text/javascript, */*; q=0.1' };
              var body = $bodyPart;
              if (body !== null) { headers['Content-Type'] = 'application/json'; }
              fetch(${JSONObject.quote(url)}, {
                method: $method,
                credentials: 'include',
                headers: headers,
                body: body
              }).then(function(r) {
                return r.text().then(function(t) {
                  window.NorppaBridge.onResult(${JSONObject.quote(id)}, r.status, t || '');
                });
              }).catch(function(e) {
                window.NorppaBridge.onResult(${JSONObject.quote(id)}, 0, String(e));
              });
              return 'sent';
            })();
        """.trimIndent()
    }

    private class Bridge(private val owner: WebBridge) {
        @JavascriptInterface
        fun onResult(id: String, code: Int, body: String) {
            owner.complete(id, code, body)
        }
    }

    fun detach() {
        webView?.let { wv ->
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.destroy()
        }
        webView = null
        loaded = false
    }
}

/** Browser-shaped UA shared by the client_id scraper and the API client. */
internal const val WEB_UA = BROWSER_USER_AGENT
