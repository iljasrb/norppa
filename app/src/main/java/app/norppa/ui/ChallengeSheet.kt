package app.norppa.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.norppa.data.remote.ChallengeGate
import app.norppa.data.remote.EdgePage
import app.norppa.data.remote.EdgePageSignals
import app.norppa.data.remote.PendingChallenge
import app.norppa.data.remote.androidWebUserAgent
import kotlinx.coroutines.delay
import org.json.JSONTokener

/**
 * Shows the edge's check, and takes the cookie the answer earns.
 *
 * Two ways to show the same address, because the edge's two answers need different things:
 *
 *  - **framed** (the default) — the check runs inside a host page on `https://soundcloud.com`. That is
 *    the integration DataDome expects: when the check is passed it does not redirect, it `postMessage`s
 *    the cookie it earned to the page that framed it, and the host page writes it into the document. A
 *    top-level pass has nobody to tell — measured: the slider showed its green tick and the jar was left
 *    holding the same challenge-state token, so the write was refused again;
 *  - **full page** (the button) — the address loaded on its own. Framed, the edge sometimes answers with
 *    its "you have been blocked" page instead of the widget; loaded on its own it draws the widget. There
 *    is no message to catch in that mode, so the cookie is read from the jar, and the block page is
 *    recognised and reported instead of being left on screen.
 *
 * Both modes poll the jar as well, and the page presents the same user agent as the bridge that will make
 * the write: a check answered under a different agent earns a token for a different client.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ChallengeSheet(
    challenge: PendingChallenge,
    onPassed: (String) -> Unit,
    onBlocked: () -> Unit,
    onDismiss: () -> Unit,
) {
    var webView by remember(challenge.url) { mutableStateOf<WebView?>(null) }
    var framed by remember(challenge.url) { mutableStateOf(true) }
    // Bumped by "Reload" so the poller restarts its baseline along with the page.
    var attempt by remember(challenge.url) { mutableIntStateOf(0) }
    // The token the edge refused with: a pass shows up as a *different* value in the jar.
    val openedWith = remember(challenge.url, attempt, framed) { jarToken() }
    // When the document on screen finished loading, so "nothing to answer" is only believed once the page
    // has had time to mount whatever it was going to mount.
    var loadedAt by remember(challenge.url, attempt, framed) { mutableStateOf(0L) }

    LaunchedEffect(webView, challenge.url, attempt, framed) {
        val view = webView ?: return@LaunchedEffect
        while (true) {
            delay(400)
            val fromPage = if (framed) hostCookie(view) else null
            if (fromPage != null) {
                onPassed("datadome=$fromPage")
                return@LaunchedEffect
            }
            val now = jarToken()
            if (now != null && now != openedWith) {
                onPassed("datadome=$now")
                return@LaunchedEffect
            }
            // Only in full-page mode: the document on screen is then the check itself, so its own
            // structure is readable. Framed, the widget is a different origin and nothing can be read.
            if (!framed) {
                val signals = readEdgePage(view, loadedAt)
                if (signals != null) {
                    if (signals.loaded && loadedAt == 0L) loadedAt = android.os.SystemClock.elapsedRealtime()
                    if (signals.page == EdgePage.BLOCKED) {
                        onBlocked()
                        return@LaunchedEffect
                    }
                }
            }
        }
    }

    // A change of mode is a different document with different rules; load it in the view that is here.
    LaunchedEffect(framed, webView) {
        val view = webView ?: return@LaunchedEffect
        if (framed) {
            view.loadDataWithBaseURL("https://soundcloud.com/", hostPage(challenge.url), "text/html", "utf-8", null)
        } else {
            view.loadUrl(challenge.url)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.padding(end = 8.dp)) {
                        Text("One-time check", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (framed) {
                                "SoundCloud asks this before a like, a repost or a playlist edit is saved. " +
                                    "Answer it and the tap goes through."
                            } else {
                                "Opened as its own page: answer the check, and the tap goes through."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row {
                        TextButton(onClick = { framed = !framed }) {
                            Text(if (framed) "Full page" else "Framed")
                        }
                        TextButton(onClick = { attempt++; webView?.reload() }) { Text("Reload") }
                        TextButton(onClick = onDismiss) { Text("Close") }
                    }
                }
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                Box(Modifier.fillMaxSize().padding(top = 8.dp)) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { context ->
                            WebView(context).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.userAgentString = androidWebUserAgent()
                                settings.javaScriptCanOpenWindowsAutomatically = false
                                settings.setSupportMultipleWindows(false)
                                CookieManager.getInstance().setAcceptCookie(true)
                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView,
                                        request: WebResourceRequest,
                                    ): Boolean = false
                                }
                                if (framed) {
                                    loadDataWithBaseURL(
                                        "https://soundcloud.com/",
                                        hostPage(challenge.url),
                                        "text/html",
                                        "utf-8",
                                        null,
                                    )
                                } else {
                                    loadUrl(challenge.url)
                                }
                                webView = this
                            }
                        },
                        onRelease = { view -> view.destroy() },
                    )
                }
            }
        }
    }
}

/** The cookie the host page caught from the frame, if it has caught one yet. */
private suspend fun hostCookie(view: WebView): String? {
    val raw = evaluate(view, "window.__norppaChallengeCookie") ?: return null
    return runCatching {
        ChallengeGate.cookieValue(JSONTokener(raw).nextValue() as? String ?: "")
    }.getOrNull()
}

/**
 * Reads what the check page is out of its own structure.
 *
 * Nothing here matches wording: the edge translates its templates, while the ids and attributes it puts
 * on them are DataDome's and stay put. A page that is still loading, or one whose shape is not recognised,
 * comes back `UNDECIDED` — the check stays on screen, because taking it away on a guess would deny the
 * person the one thing that can unblock them.
 */
private suspend fun readEdgePage(view: WebView, loadedAt: Long): EdgePageSignals? {
    val raw = evaluate(view, EDGE_PAGE_JS) ?: return null
    val text = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull() ?: return null
    val payload = runCatching { org.json.JSONObject(text) }.getOrNull() ?: return null
    val settled = if (loadedAt == 0L) 0L else android.os.SystemClock.elapsedRealtime() - loadedAt
    return EdgePageSignals(
        loaded = payload.optBoolean("loaded"),
        hasAnswerableWidget = payload.optBoolean("widget"),
        hasTemplateNotice = payload.optBoolean("contact"),
        settledMs = settled,
        title = payload.optString("title"),
    )
}

private const val EDGE_PAGE_JS =
    """(function(){ try {
  var res = performance.getEntriesByType('resource').map(function(e){ return e.name; });
  var bundle = res.some(function(n){ return n.indexOf('ct.captcha-delivery.com') >= 0 || n.indexOf('captcha.js') >= 0; });
  var contact = document.querySelector('[data-dd-captcha-contact-form], #show-human-auth') != null;
  var widget = document.querySelector('IFRAME, [role=slider], [class*=captcha__slider], [id*=ddv1], [data-dd-captcha-widget]') != null || bundle;
  return JSON.stringify({ loaded: document.readyState === 'complete', contact: contact, widget: widget, title: (document.title || '').slice(0, 80) });
} catch (e) { return JSON.stringify({ loaded: false, contact: false, widget: false, title: '' }); } })()"""

private suspend fun evaluate(view: WebView, js: String): String? =
    kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
        view.evaluateJavascript(js) { value -> continuation.resumeWith(Result.success(value)) }
    }

private fun jarToken(): String? {
    val raw = runCatching { CookieManager.getInstance().getCookie("https://soundcloud.com") }
        .getOrNull() ?: return null
    val pair = raw.split(';').map { it.trim() }.firstOrNull { it.startsWith("datadome=") } ?: return null
    return ChallengeGate.cookieValue(pair)
}

/**
 * A page whose only job is to frame the check and catch what it says when it is passed.
 *
 * The message is trusted by origin, not by shape: only `captcha-delivery.com` frames can set the slot,
 * and the value must be a `datadome` cookie. Once accepted it is written into this document as a
 * domain-wide cookie, which is what puts it in the jar the bridge's own requests read.
 */
private fun hostPage(challengeUrl: String): String = """
    <!doctype html>
    <html><head><meta name="viewport" content="width=device-width, initial-scale=1">
    <style>
      html,body{margin:0;height:100%;background:#fff}
      iframe{position:fixed;top:0;left:0;border:0;width:100%;height:100%}
    </style></head><body>
    <iframe src="${escapeAttribute(challengeUrl)}" allow="cross-origin-isolated"></iframe>
    <script>
      window.__norppaChallengeCookie = null;
      window.addEventListener('message', function (event) {
        var origin = '';
        try { origin = new URL(event.origin).hostname; } catch (e) { return; }
        if (!/(^|\.)captcha-delivery\.com$/.test(origin)) return;
        var data = event.data;
        try { if (typeof data === 'string') data = JSON.parse(data); } catch (e) { return; }
        if (!data || typeof data.cookie !== 'string') return;
        var match = /(?:^|;\s*)datadome=([^;]+)/.exec(data.cookie);
        if (!match) return;
        var value = match[1];
        try {
          document.cookie = 'datadome=' + value + '; domain=.soundcloud.com; path=/; secure; samesite=lax';
        } catch (e) {}
        window.__norppaChallengeCookie = 'datadome=' + value;
      });
    </script>
    </body></html>
""".trimIndent()

private fun escapeAttribute(value: String): String = value
    .replace("&", "&amp;")
    .replace("\"", "&quot;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")
