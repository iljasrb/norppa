package app.norppa.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.scrobble.AudioscrobblerClient
import app.norppa.data.scrobble.ListenBrainzClient
import app.norppa.data.scrobble.ScrobbleAccount
import app.norppa.data.scrobble.ScrobbleAccountStore
import app.norppa.data.scrobble.ScrobbleService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * What the scrobbling sheet is doing. With a [url] the sheet shows a WebView on that page; without one
 * it is still talking to the service — or refusing — and the setup dialog shows that inline.
 */
data class ScrobbleAuthState(
    val service: ScrobbleService,
    val url: String? = null,
    val busy: Boolean = false,
    val error: String? = null,
) {
    /** GNU FM keeps the request token instead of redirecting, so approving needs a confirmation. */
    val needsApproval: Boolean get() = service == ScrobbleService.LIBREFM && url != null
}

/** The configuration page behind "Connect a scrobbling service". */
@HiltViewModel
class ScrobblingViewModel @Inject constructor(
    private val store: ScrobbleAccountStore,
    private val audioscrobbler: AudioscrobblerClient,
    private val listenBrainz: ListenBrainzClient,
) : ViewModel() {

    val accounts: StateFlow<List<ScrobbleAccount>> = store.accounts

    private val _auth = MutableStateFlow<ScrobbleAuthState?>(null)
    val auth: StateFlow<ScrobbleAuthState?> = _auth.asStateFlow()

    /** The request token being approved; it is exchanged for a session key once the user says yes. */
    private var authToken: String? = null

    fun setEnabled(service: ScrobbleService, enabled: Boolean) = store.setEnabled(service, enabled)

    fun disconnect(service: ScrobbleService) = store.disconnect(service)

    /** Prefills the setup dialog, so reconnecting after a disconnect does not mean retyping a secret. */
    fun savedKey(service: ScrobbleService): String? = store.apiKey(service)

    fun savedSecret(service: ScrobbleService): String? = store.secret(service)

    /**
     * Store the key and secret the user registered, ask for a request token and hand back the page that
     * asks them to approve it. Last.fm redirects the approval to the callback with the token on it;
     * Libre.fm keeps the token and shows a confirmation page instead.
     */
    fun beginAuth(service: ScrobbleService, apiKey: String, secret: String) {
        val key = apiKey.trim()
        val shared = secret.trim()
        store.setCredentials(service, key, shared)
        authToken = null
        _auth.value = ScrobbleAuthState(service, busy = true)
        viewModelScope.launch {
            val token = audioscrobbler.requestToken(service, key, shared).getOrElse { error ->
                _auth.value = ScrobbleAuthState(
                    service,
                    error = error.message ?: "${service.label} refused the key",
                )
                return@launch
            }
            authToken = token
            _auth.value = ScrobbleAuthState(service, url = service.authPage(key, token))
        }
    }

    /** Last.fm's redirect carried the token, which is the approval itself. */
    fun onTokenApproved(token: String) {
        val service = _auth.value?.service ?: return
        authToken = token
        exchange(service)
    }

    /** Libre.fm's "you may now close this page": the token we already hold is approved. */
    fun confirmApproval() {
        val service = _auth.value?.service ?: return
        exchange(service)
    }

    private fun exchange(service: ScrobbleService) {
        val token = authToken ?: return
        val key = store.apiKey(service)
        val secret = store.secret(service)
        if (key.isNullOrBlank() || secret.isNullOrBlank()) {
            _auth.value = ScrobbleAuthState(service, error = "Enter the API key and secret first")
            return
        }
        // Keep the approval page on screen while the token is exchanged: a slow or refused exchange
        // should not throw the page away, because approving again is the only retry.
        val page = _auth.value?.url
        _auth.value = ScrobbleAuthState(service, url = page, busy = true)
        viewModelScope.launch {
            val session = audioscrobbler.session(service, key, secret, token).getOrElse { error ->
                _auth.value = ScrobbleAuthState(
                    service,
                    url = page,
                    error = error.message ?: "Could not get a session key",
                )
                return@launch
            }
            store.setSession(service, session.key, session.username)
            store.setError(service, null)
            authToken = null
            _auth.value = null
        }
    }

    /** ListenBrainz needs no browser: a token from the website is the whole setup. */
    fun connectListenBrainz(token: String) {
        val trimmed = token.trim()
        _auth.value = ScrobbleAuthState(ScrobbleService.LISTENBRAINZ, busy = true)
        viewModelScope.launch {
            val username = listenBrainz.validateToken(trimmed).getOrElse { error ->
                _auth.value = ScrobbleAuthState(
                    ScrobbleService.LISTENBRAINZ,
                    error = error.message ?: "That token was refused",
                )
                return@launch
            }
            store.setToken(ScrobbleService.LISTENBRAINZ, trimmed, username)
            store.setError(ScrobbleService.LISTENBRAINZ, null)
            _auth.value = null
        }
    }

    fun cancelAuth() {
        authToken = null
        _auth.value = null
    }
}
