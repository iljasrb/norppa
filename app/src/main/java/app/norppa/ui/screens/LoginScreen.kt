package app.norppa.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.ViewGroup
import android.widget.FrameLayout
import android.util.Log
import android.webkit.ConsoleMessage
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.foundation.Image
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.R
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
                Image(
                    painter = painterResource(R.drawable.ic_norppa_logo),
                    contentDescription = "norppa",
                    modifier = Modifier
                        .width(190.dp)
                        .height(108.dp),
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

private const val SIGNIN_URL = "https://soundcloud.com/signin"

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SoundCloudLoginWeb(
    onClose: () -> Unit,
    onSession: (String, String?) -> Unit,
) {
    val captured = remember { AtomicReference<String?>(null) }
    val delivered = remember { AtomicBoolean(false) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val main = remember { AtomicReference<WebView?>(null) }
    val popup = remember { AtomicReference<WebView?>(null) }
    var popupOpen by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var pageError by remember { mutableStateOf<String?>(null) }
    var visitedUrl by remember { mutableStateOf(SIGNIN_URL) }

    fun cookieToken(url: String?): String? = CookieManager.getInstance()
        .getCookie(url ?: "https://soundcloud.com/")
        ?.split(';')
        ?.map { it.trim() }
        ?.firstOrNull { it.startsWith("oauth_token=") }
        ?.substringAfter('=')
        ?.takeIf { it.length > 20 }

    fun deliver(token: String) {
        if (captured.get() != null) return
        captured.set(token)
        mainHandler.post {
            if (delivered.compareAndSet(false, true)) {
                onSession(token, CookieManager.getInstance().getCookie("https://soundcloud.com/"))
            }
        }
    }

    // The session shows up as either the `oauth_token` cookie or the Authorization header the page's
    // own api-v2 calls carry. Polling catches the first, interception catches the second.
    LaunchedEffect(Unit) {
        var done = captured.get() != null
        while (!done) {
            delay(600)
            val token = cookieToken("https://soundcloud.com/")
            if (token != null) {
                deliver(token)
                done = true
            } else {
                done = captured.get() != null
            }
        }
    }

    val client = remember {
        object : WebViewClient() {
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
                if (view === main.get()) {
                    url?.let { visitedUrl = it }
                    pageError = null
                }
                cookieToken(url)?.let { deliver(it) }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                Log.d("NorppaLogin", "finished $url (popup=${view === popup.get()})")
                cookieToken(url)?.let { deliver(it) }
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                super.onReceivedError(view, request, error)
                Log.w("NorppaLogin", "error ${error.errorCode} ${error.description} ${stripQuery(request.url)}")
                if (request.isForMainFrame && view === main.get()) {
                    pageError = "${error.description} (${error.errorCode})"
                }
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse,
            ) {
                super.onReceivedHttpError(view, request, errorResponse)
                Log.w("NorppaLogin", "http ${errorResponse.statusCode} ${stripQuery(request.url)}")
                if (request.isForMainFrame && errorResponse.statusCode >= 500) {
                    pageError = "Server error ${errorResponse.statusCode}"
                }
            }
        }
    }

    val chrome = remember {
        object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                if (view === main.get()) progress = newProgress
            }

            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                Log.d(
                    "NorppaLogin",
                    "${message.messageLevel()} ${message.message()} @ ${message.sourceId()}:${message.lineNumber()}",
                )
                return true
            }

            // "Continue with Google" hands the auth flow to a window.open() popup. Without a real
            // window for it the script's handle is dead and the page stays blank, so give every
            // requested window its own WebView stacked over the sign-in form.
            override fun onCreateWindow(
                view: WebView,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message,
            ): Boolean {
                val frame = view.parent as? ViewGroup ?: return false
                val child = buildLoginWebView(view.context, client, this)
                frame.addView(child, ViewGroup.LayoutParams(-1, -1))
                popup.set(child)
                popupOpen = true
                (resultMsg.obj as WebView.WebViewTransport).webView = child
                resultMsg.sendToTarget()
                return true
            }

            override fun onCloseWindow(window: WebView) {
                if (window === popup.get()) {
                    (window.parent as? ViewGroup)?.removeView(window)
                    window.destroy()
                    popup.set(null)
                }
                popupOpen = false
            }
        }
    }

    fun closePopup() {
        popup.get()?.let { child ->
            (child.parent as? ViewGroup)?.removeView(child)
            child.destroy()
        }
        popup.set(null)
        popupOpen = false
    }

    // The Google window has no chrome of its own; the back gesture is how you leave it.
    BackHandler(enabled = popupOpen) { closePopup() }

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            factory = { context ->
                FrameLayout(context).also { frame ->
                    val web = buildLoginWebView(context, client, chrome).also {
                        main.set(it)
                        it.loadUrl(SIGNIN_URL)
                    }
                    frame.addView(web, ViewGroup.LayoutParams(-1, -1))
                }
            },
            onRelease = { frame ->
                val children = (0 until frame.childCount).map { frame.getChildAt(it) }
                children.forEach { if (it is WebView) it.destroy() }
            },
        )
        if (progress in 1..99 && pageError == null) {
            LinearProgressIndicator(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .fillMaxWidth(),
            )
        }
        pageError?.let { message ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Couldn't open $visitedUrl", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = message,
                    modifier = Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = {
                        pageError = null
                        main.get()?.reload()
                    },
                    modifier = Modifier.padding(top = 24.dp),
                ) {
                    Text("Retry")
                }
            }
        }
        // Google sometimes still refuses an in-app browser; say what to do instead of leaving the
        // user staring at "This browser or app may not be secure".
        Text(
            "Google can refuse sign-in inside apps — your SoundCloud email and password always works.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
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

@SuppressLint("SetJavaScriptEnabled")
private fun buildLoginWebView(
    context: Context,
    client: WebViewClient,
    chrome: WebChromeClient,
): WebView = WebView(context).apply {
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.databaseEnabled = true
    settings.javaScriptCanOpenWindowsAutomatically = true
    settings.setSupportMultipleWindows(true)
    settings.mediaPlaybackRequiresUserGesture = false
    // Google refuses its OAuth flow in an embedded browser. The system UA gives that away twice
    // (`; wv` and `Version/4.0`), so present a plain Chrome-for-Android UA instead — SoundCloud's
    // own sign-in form does not care either way.
    settings.userAgentString = chromeLikeUserAgent(context)
    CookieManager.getInstance().setAcceptCookie(true)
    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
    webViewClient = client
    webChromeClient = chrome
}

/** Scheme, host and path only: a redirect's query can carry an OAuth code or state. */
private fun stripQuery(url: Uri?): String {
    if (url == null) return "-"
    return "${url.scheme}://${url.host}${url.path.orEmpty()}"
}

/**
 * `Mozilla/5.0 (Linux; Android 16; <model>) AppleWebKit/537.36 (KHTML, like Gecko)
 * Chrome/<webview major>.0.0.0 Mobile Safari/537.36` — what Chrome for Android sends.
 */
private fun chromeLikeUserAgent(context: Context): String {
    val major = runCatching {
        WebView.getCurrentWebViewPackage()?.versionName?.substringBefore('.')
    }.getOrNull() ?: "131"
    return "Mozilla/5.0 (Linux; Android ${Build.VERSION.RELEASE}; ${Build.MODEL}) " +
        "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Mobile Safari/537.36"
}
