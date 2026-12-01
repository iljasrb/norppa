package app.norppa.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.data.scrobble.ScrobbleAccount
import app.norppa.data.scrobble.ScrobbleService
import app.norppa.ui.theme.Dimens
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Where the scrobbling services are set up: one row each, the switch that turns it on, and the two
 * dialogs the setup needs — credentials, and the page the service approves on.
 */
@Composable
fun ScrobblingScreen(
    onBack: () -> Unit,
    viewModel: ScrobblingViewModel = hiltViewModel(),
) {
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val auth by viewModel.auth.collectAsStateWithLifecycle()

    var editing by remember { mutableStateOf<ScrobbleService?>(null) }
    var editingWasConnected by remember { mutableStateOf(false) }

    // A service that just got connected closes the dialog it was set up from. One that was already
    // connected stays open, or "Manage" would flash and vanish.
    LaunchedEffect(accounts, auth) {
        val service = editing ?: return@LaunchedEffect
        val connected = accounts.firstOrNull { it.service == service }?.connected == true
        if (!editingWasConnected && connected && auth == null) editing = null
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState()),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text(
                "Scrobbling",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(start = 4.dp),
            )
        }

        Spacer(Modifier.height(8.dp))

        accounts.forEach { account ->
            ScrobbleRow(
                account = account,
                onToggle = { enabled -> viewModel.setEnabled(account.service, enabled) },
                onManage = {
                    editingWasConnected = account.connected
                    editing = account.service
                },
            )
        }
        Spacer(Modifier.height(24.dp))
    }

    val sheet = auth?.takeIf { it.url != null }
    if (sheet != null) {
        ScrobbleAuthSheet(
            state = sheet,
            onToken = viewModel::onTokenApproved,
            onApproved = viewModel::confirmApproval,
            onClose = viewModel::cancelAuth,
        )
    }

    val service = editing
    if (service != null && sheet == null) {
        val account = accounts.firstOrNull { it.service == service } ?: ScrobbleAccount(service)
        CredentialsDialog(
            account = account,
            busy = auth?.takeIf { it.service == service }?.busy == true,
            error = auth?.takeIf { it.service == service }?.error,
            savedKey = viewModel.savedKey(service),
            savedSecret = viewModel.savedSecret(service),
            onConnect = { key, secret ->
                if (service.isAudioscrobbler) {
                    viewModel.beginAuth(service, key, secret)
                } else {
                    viewModel.connectListenBrainz(key)
                }
            },
            onDisconnect = { viewModel.disconnect(service) },
            onDismiss = {
                editing = null
                viewModel.cancelAuth()
            },
        )
    }
}

@Composable
private fun ScrobbleRow(
    account: ScrobbleAccount,
    onToggle: (Boolean) -> Unit,
    onManage: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = Dimens.screenPadding, end = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier
                .weight(1f)
                .clickable(onClick = onManage)
                .padding(vertical = 2.dp),
        ) {
            Text(account.service.label, style = MaterialTheme.typography.bodyLarge)
            // State only — what is connected, or what went wrong. Never an explanation.
            accountStatus(account)?.let { status ->
                Text(
                    status,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (account.error != null) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = account.enabled,
            // A switch on a service that was never set up opens the setup instead of doing nothing.
            onCheckedChange = { wanted -> if (account.connected) onToggle(wanted) else onManage() },
        )
    }
}

private fun accountStatus(account: ScrobbleAccount): String? = when {
    account.error != null -> account.error
    account.connected && account.username != null -> "Connected as ${account.username}"
    account.connected -> "Connected"
    else -> "Not connected"
}

/**
 * Where a service is set up. Last.fm and Libre.fm want the API key and shared secret the user
 * registered; ListenBrainz wants a token. Both fields are entries in `norppa_scrobbling`, prefilled
 * here so a reconnect does not mean retyping a secret.
 */
@Composable
private fun CredentialsDialog(
    account: ScrobbleAccount,
    busy: Boolean,
    error: String?,
    savedKey: String?,
    savedSecret: String?,
    onConnect: (String, String) -> Unit,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit,
) {
    val service = account.service
    var key by remember(service) { mutableStateOf(savedKey.orEmpty()) }
    var secret by remember(service) { mutableStateOf(savedSecret.orEmpty()) }
    val ready = key.isNotBlank() && (!service.isAudioscrobbler || secret.isNotBlank())

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(service.label) },
        text = {
            Column {
                Text(
                    if (service.isAudioscrobbler) {
                        "Your own ${service.label} API key and secret."
                    } else {
                        "A user token from your ListenBrainz settings page."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    label = { Text(if (service.isAudioscrobbler) "API key" else "Token") },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                )
                if (service.isAudioscrobbler) {
                    OutlinedTextField(
                        value = secret,
                        onValueChange = { secret = it },
                        label = { Text("Shared secret") },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                    )
                }
                if (busy) {
                    Row(
                        Modifier.padding(top = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            "Contacting ${service.label}…",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
                error?.let { message ->
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                if (account.connected) {
                    Row(
                        Modifier.padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Connected as ${account.username ?: "you"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onDisconnect, enabled = !busy) { Text("Disconnect") }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConnect(key, secret) },
                enabled = ready && !busy,
            ) {
                Text(if (account.connected) "Reconnect" else "Connect")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

/**
 * The service's own approval page. Last.fm answers with a redirect carrying `?token=`, which is the
 * approval; GNU FM only shows a confirmation, so its sheet has an "I approved" button.
 */
@Composable
private fun ScrobbleAuthSheet(
    state: ScrobbleAuthState,
    onToken: (String) -> Unit,
    onApproved: () -> Unit,
    onClose: () -> Unit,
) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(start = Dimens.screenPadding, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Approve norppa on ${state.service.label}",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    if (state.needsApproval) {
                        TextButton(onClick = onApproved, enabled = !state.busy) { Text("I approved") }
                    }
                    IconButton(onClick = onClose) {
                        Icon(Icons.Filled.Close, contentDescription = "Close")
                    }
                }
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                state.error?.let { message ->
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = Dimens.screenPadding, vertical = 8.dp),
                    )
                }
                Box(Modifier.weight(1f)) {
                    state.url?.let { url ->
                        ApprovalWebView(
                            url = url,
                            // Only Last.fm redirects with the token; Libre.fm's own auth URL carries
                            // the request token, and reading that as an approval would be wrong.
                            interceptToken = state.service == ScrobbleService.LASTFM,
                            onToken = onToken,
                        )
                    }
                }
                if (state.needsApproval) {
                    Text(
                        "Approve norppa on the page above, then tap I approved.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .navigationBarsPadding()
                            .padding(horizontal = Dimens.screenPadding, vertical = 8.dp),
                    )
                } else {
                    Spacer(Modifier.navigationBarsPadding().height(8.dp))
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ApprovalWebView(
    url: String,
    interceptToken: Boolean,
    onToken: (String) -> Unit,
) {
    val latestOnToken by rememberUpdatedState(onToken)
    val delivered = remember(url) { AtomicBoolean(false) }
    var web by remember { mutableStateOf<WebView?>(null) }

    fun deliver(target: String?): Boolean {
        if (!interceptToken) return false
        val token = redirectedToken(target) ?: return false
        val first = delivered.compareAndSet(false, true)
        web?.stopLoading()
        if (first) latestOnToken(token)
        return true
    }

    val client = remember {
        object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest,
            ): Boolean = deliver(request.url.toString())

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                deliver(url)
            }
        }
    }

    DisposableEffect(url) {
        onDispose {
            web?.stopLoading()
            web?.destroy()
            web = null
        }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = true
                CookieManager.getInstance().setAcceptCookie(true)
                webViewClient = client
                loadUrl(url)
                web = this
            }
        },
    )
}

/** A `token` query parameter on a page that is not the service itself: the approval redirect. */
private fun redirectedToken(url: String?): String? {
    val parsed = url?.let { runCatching { Uri.parse(it) }.getOrNull() } ?: return null
    val token = parsed.getQueryParameter("token")?.takeIf { it.isNotBlank() } ?: return null
    val host = parsed.host.orEmpty()
    if (host.endsWith("last.fm") || host.endsWith("libre.fm")) return null
    return token
}
