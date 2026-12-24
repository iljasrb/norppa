package app.norppa.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.Accounts
import app.norppa.data.remote.attempt
import app.norppa.data.repo.MusicRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class LoginUiState(
    val busy: Boolean = false,
    /** The page may be shown: nobody else's session is in it. */
    val ready: Boolean = false,
    val done: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class LoginViewModel @Inject constructor(
    private val music: MusicRepository,
    private val accounts: Accounts,
) : ViewModel() {

    private val _state = MutableStateFlow(LoginUiState())
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    private var prepared = false

    /** [renewing] an account keeps its web page as it is, which may still know who it is. */
    fun prepare(renewing: Boolean) {
        if (_state.value.ready) return
        viewModelScope.launch {
            if (!renewing) {
                prepared = true
                accounts.prepareSignIn().join()
            }
            _state.update { it.copy(ready = true) }
        }
    }

    override fun onCleared() {
        if (prepared && !_state.value.done) accounts.cancelSignIn()
    }

    /**
     * Called when the login WebView hands over the session it just created. The token is the same
     * OAuth token soundcloud.com itself uses; the cookies keep the WebView bridge working for writes.
     */
    fun onSessionCaptured(token: String, cookies: String?) {
        if (token.length < 20 || _state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            val profile = attempt { music.me(token) }
            if (profile == null) {
                _state.update { it.copy(busy = false, error = "Could not sign in to SoundCloud. Try again.") }
            } else {
                accounts.signedIn(profile, token, cookies).join()
                _state.update { it.copy(done = true) }
            }
        }
    }

    fun browseAsGuest() {
        viewModelScope.launch {
            accounts.browseAsGuest().join()
            _state.update { it.copy(done = true) }
        }
    }
}
