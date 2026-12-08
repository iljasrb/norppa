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
import app.norppa.data.remote.PendingChallenge
import app.norppa.data.remote.androidWebUserAgent
import kotlinx.coroutines.delay

/**
 * Shows the edge's check, and takes the cookie the answer earns.
 *
 * The check is loaded **top level**, as its own document, which is what a browser does when it is asked
 * this. That detail is load-bearing: framed inside a host page the same URL renders DataDome's "you have
 * been blocked" page instead of the widget a person can answer — measured on this device — and the widget
 * is the only thing that can hand back a usable `datadome`.
 *
 * Nothing is scraped from the page (it is a different origin, so nothing could be). The signal that the
 * check was passed is the cookie itself: the sheet remembers the `datadome` it opened with and treats a
 * *different* value in the jar as the answer, which [ChallengeGate] then applies to every origin the app
 * writes to and to the stored session. A reload is offered because a check that errored out is not a
 * refusal, and the page presents the same user agent as the bridge that will make the write — a captcha
 * answered under a different agent earns a token for a different client, which is the same as not
 * answering it at all.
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
    // Bumped by "Reload" so the poller below restarts its baseline along with the page.
    var attempt by remember(challenge.url) { mutableIntStateOf(0) }
    // The token the edge refused with. A pass shows up as a *different* value in the jar; without this
    // the challenge-state cookie already in the jar would read as success the moment the sheet opened.
    val openedWith = remember(challenge.url, attempt) { jarToken() }

    LaunchedEffect(webView, challenge.url, attempt) {
        val view = webView ?: return@LaunchedEffect
        while (true) {
            delay(400)
            val now = jarToken()
            if (now != null && now != openedWith) {
                onPassed("datadome=$now")
                return@LaunchedEffect
            }
            // What arrived may not be a check at all. The edge answers this client with its "you have
            // been blocked" page when it has already decided, and there is nothing to answer there — so
            // that is read off the page (this WebView is on its own document, so its text is readable)
            // and reported as a block rather than left on screen looking like a captcha nobody can solve.
            if (isBlockPage(view)) {
                onBlocked()
                return@LaunchedEffect
            }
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
                            "SoundCloud asks this before a like, a repost or a playlist edit is saved. " +
                                "Answer it and the tap goes through; reads never need it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row {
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
                                    // A site page after the check means it was answered and the edge
                                    // redirected back to it; the poller picks the cookie up.
                                    override fun onPageStarted(
                                        view: WebView,
                                        url: String?,
                                        favicon: android.graphics.Bitmap?,
                                    ) = Unit
                                }
                                // The same address the app was refused with, loaded as a document.
                                loadUrl(challenge.url)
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

/** True when the document the sheet is showing is the edge's block page, not a check. */
private suspend fun isBlockPage(view: WebView): Boolean {
    val text = runCatching {
        kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
            view.evaluateJavascript(
                "(function(){ try { return (document.body ? document.body.innerText : '').slice(0, 400); }" +
                    " catch (e) { return ''; } })()",
            ) { value -> continuation.resumeWith(Result.success(value.orEmpty())) }
        }
    }.getOrNull().orEmpty()
    return BLOCK_MARKERS.any { text.contains(it, ignoreCase = true) }
}

private val BLOCK_MARKERS = listOf("you have been blocked", "access denied", "you have been banned")

private fun jarToken(): String? {
    val raw = runCatching { CookieManager.getInstance().getCookie("https://soundcloud.com") }
        .getOrNull() ?: return null
    val pair = raw.split(';').map { it.trim() }.firstOrNull { it.startsWith("datadome=") } ?: return null
    return ChallengeGate.cookieValue(pair)
}
