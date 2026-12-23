package app.norppa.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.SettingsStore
import app.norppa.data.scrobble.AudioscrobblerClient
import app.norppa.data.scrobble.ListenBrainzClient
import app.norppa.data.scrobble.ScrobbleAccount
import app.norppa.data.scrobble.ScrobbleAccountStore
import app.norppa.data.scrobble.ScrobbleException
import app.norppa.data.scrobble.ScrobbleService
import app.norppa.data.scrobble.ScrobbleSession
import app.norppa.data.scrobble.Scrobbler
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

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

/** The scrobbling page: the services, and how a play is written and counted. */
@HiltViewModel
class ScrobblingViewModel @Inject constructor(
    private val store: ScrobbleAccountStore,
    private val audioscrobbler: AudioscrobblerClient,
    private val listenBrainz: ListenBrainzClient,
    private val settings: SettingsStore,
    private val scrobbler: Scrobbler,
) : ViewModel() {

    val scrobblingEnabled: StateFlow<Boolean> = settings.scrobblingEnabled
    val sendNowPlaying: StateFlow<Boolean> = settings.sendNowPlaying
    val smartScrobble: StateFlow<Boolean> = settings.smartScrobble
    val leadArtistOnly: StateFlow<Boolean> = settings.leadArtistOnly
    val useVersionArtist: StateFlow<Boolean> = settings.useVersionArtist
    val scrobblePercent: StateFlow<Int> = settings.scrobblePercent
    val scrobbleCapMinutes: StateFlow<Int> = settings.scrobbleCapMinutes

    fun setScrobblingEnabled(enabled: Boolean) = settings.setScrobblingEnabled(enabled)
    fun setSendNowPlaying(enabled: Boolean) = settings.setSendNowPlaying(enabled)
    fun setSmartScrobble(enabled: Boolean) = settings.setSmartScrobble(enabled)
    fun setLeadArtistOnly(enabled: Boolean) = settings.setLeadArtistOnly(enabled)
    fun setUseVersionArtist(enabled: Boolean) = settings.setUseVersionArtist(enabled)
    val scrobbleChapters: StateFlow<Boolean> = settings.scrobbleChapters
    fun setScrobbleChapters(enabled: Boolean) = settings.setScrobbleChapters(enabled)

    fun setScrobblePercent(percent: Int) = settings.setScrobblePercent(percent)
    fun setScrobbleCapMinutes(minutes: Int) = settings.setScrobbleCapMinutes(minutes)

    /** Throw away what the catalogue answered: cached verdicts and remembered spellings alike. */
    fun clearSmartScrobbleCache() {
        viewModelScope.launch { scrobbler.forgetSmartScrobbleCache() }
    }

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
     *
     * Libre.fm's API does not register keys — GNU FM only checks that one is 32 characters — so for
     * it norppa generates its own (`norppa` + random hex) and the only real step is the login page.
     */
    fun beginAuth(service: ScrobbleService, apiKey: String, secret: String) {
        val generated = service == ScrobbleService.LIBREFM && apiKey.isBlank()
        val key = if (generated) generatedApiKey() else apiKey.trim()
        val shared = if (service == ScrobbleService.LIBREFM && secret.isBlank()) key else secret.trim()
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
            var session: ScrobbleSession? = null
            var lastError: Throwable? = null
            // Error 14 is "This token has not yet been authorised": the approval page can lag a
            // beat behind the tap, so poll for a while instead of failing the login on one answer.
            for (attempt in 0 until SESSION_ATTEMPTS) {
                val result = audioscrobbler.session(service, key, secret, token)
                result.fold(
                    onSuccess = { session = it },
                    onFailure = { error -> lastError = error },
                )
                val unresolved = lastError is ScrobbleException &&
                    (lastError as ScrobbleException).apiError == TOKEN_NOT_AUTHORIZED
                if (session != null || !unresolved || attempt + 1 >= SESSION_ATTEMPTS) break
                delay(SESSION_RETRY_DELAY_MS)
            }
            val done = session
            if (done == null) {
                _auth.value = ScrobbleAuthState(
                    service,
                    url = page,
                    error = lastError?.message ?: "Could not get a session key",
                )
                return@launch
            }
            store.setSession(service, done.key, done.username)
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

    private companion object {
        /** Audioscrobbler error 14: the request token is not authorized yet. */
        const val TOKEN_NOT_AUTHORIZED = 14
        const val SESSION_ATTEMPTS = 12
        const val SESSION_RETRY_DELAY_MS = 5_000L

        /** `norppa` + 26 hex chars = the 32-character key GNU FM expects; it validates nothing else. */
        fun generatedApiKey(): String {
            val bytes = ByteArray(13)
            java.security.SecureRandom().nextBytes(bytes)
            return "norppa" + bytes.toHexString()
        }
    }
}
