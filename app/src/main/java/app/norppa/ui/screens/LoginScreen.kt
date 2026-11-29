package app.norppa.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.ui.LocalSession
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Signing in is done in a real WebView against soundcloud.com, so nothing about the account — password,
 * second factor, Google/Apple/Facebook sign-in — ever passes through this app. When the page has a
 * session we lift two things out of it: the OAuth token the web player uses, and the cookies (which the
 * WebView bridge needs for writes). That is the whole login implementation.
 */
@Composable
fun LoginScreen(
    onSignedIn: () -> Unit,
    onShown: () -> Unit,
    viewModel: LoginViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val session = LocalSession.current
    var showWeb by rememberSaveable { mutableStateOf(false) }
    var guest by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) { onShown() }
    LaunchedEffect(state.signedIn) {
        if (state.signedIn) {
            if (guest) {
                session.guest = true
            } else {
                session.guest = false
            }
            onSignedIn()
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (showWeb) {
            SoundCloudLoginWeb(
                onClose = { showWeb = false },
                onSession = { token, cookies -> viewModel.onSessionCaptured(token, cookies) },
            )
        } else {
            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(horizontal = 32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "norppa",
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    "A small SoundCloud client.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 8.dp, bottom = 40.dp),
                )
                if (state.busy) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                } else {
                    Button(
                        onClick = { showWeb = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .width(280.dp),
                    ) {
                        Text("Sign in with SoundCloud")
                    }
                    TextButton(
                        onClick = {
                            guest = true
                            viewModel.browseAsGuest()
                        },
                    ) {
                        Text("Browse without an account")
                    }
                }
                state.error?.let { error ->
                    Text(
                        error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 24.dp),
                    )
                }
                Text(
                    "Your credentials are entered on soundcloud.com inside this screen — norppa never sees them.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 48.dp),
                )
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SoundCloudLoginWeb(
    onClose: () -> Unit,
    onSession: (String, String?) -> Unit,
) {
    val captured = remember { AtomicReference<String?>(null) }
    val delivered = remember { AtomicBoolean(false) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    fun readCookies(): String? = CookieManager.getInstance().getCookie("https://soundcloud.com/")

    fun deliver(token: String) {
        if (captured.get() != null) return
        captured.set(token)
        mainHandler.post {
            if (delivered.compareAndSet(false, true)) {
                onSession(token, readCookies())
            }
        }
    }

    // The session shows up as either the `oauth_token` cookie or the Authorization header the page's
    // own api-v2 calls carry. Polling catches the first, interception catches the second.
    LaunchedEffect(Unit) {
        var done = captured.get() != null
        while (!done) {
            delay(600)
            val token = readCookies()
                ?.split(';')
                ?.map { it.trim() }
                ?.firstOrNull { it.startsWith("oauth_token=") }
                ?.substringAfter('=')
                ?.takeIf { it.length > 20 }
            if (token != null) {
                deliver(token)
                done = true
            } else {
                done = captured.get() != null
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                WebView(context).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.databaseEnabled = true
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView,
                            request: WebResourceRequest,
                        ): WebResourceResponse? {
                            if (request.url.host == "api-v2.soundcloud.com") {
                                val auth = request.requestHeaders.entries
                                    .firstOrNull { it.key.equals("Authorization", ignoreCase = true) }
                                    ?.value
                                val token = auth
                                    ?.takeIf { it.startsWith("OAuth ") }
                                    ?.removePrefix("OAuth ")
                                    ?.trim()
                                if (token != null && token.length > 20) deliver(token)
                            }
                            return super.shouldInterceptRequest(view, request)
                        }

                        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                            super.onPageStarted(view, url, favicon)
                            if (url?.contains("/signin") == false) {
                                val cookies = CookieManager.getInstance().getCookie(url ?: "")
                                val token = cookies
                                    ?.split(';')
                                    ?.map { it.trim() }
                                    ?.firstOrNull { it.startsWith("oauth_token=") }
                                    ?.substringAfter('=')
                                if (token != null && token.length > 20) deliver(token)
                            }
                        }

                        override fun onPageFinished(view: WebView, url: String?) {
                            super.onPageFinished(view, url)
                            val cookies = CookieManager.getInstance().getCookie(url ?: "")
                            val token = cookies
                                ?.split(';')
                                ?.map { it.trim() }
                                ?.firstOrNull { it.startsWith("oauth_token=") }
                                ?.substringAfter('=')
                            if (token != null && token.length > 20) deliver(token)
                        }
                    }
                    loadUrl("https://soundcloud.com/signin")
                }
            },
        )
        IconButton(
            onClick = {
                CookieManager.getInstance().flush()
                onClose()
            },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(8.dp),
        ) {
            Icon(Icons.Filled.Close, contentDescription = "Close")
        }
    }
}
