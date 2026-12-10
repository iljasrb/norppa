package app.norppa.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.remote.SessionStore
import app.norppa.data.remote.attempt
import app.norppa.data.repo.LibraryRepository
import app.norppa.data.repo.MusicRepository
import app.norppa.di.ApplicationScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class LoginUiState(
    val busy: Boolean = false,
    val signedIn: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class LoginViewModel @Inject constructor(
    private val session: SessionStore,
    private val music: MusicRepository,
    private val library: LibraryRepository,
    @ApplicationScope private val scope: CoroutineScope,
) : ViewModel() {

    private val _state = MutableStateFlow(LoginUiState())
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    /**
     * Called when the login WebView hands over the session it just created. The token is the same
     * OAuth token soundcloud.com itself uses; the cookies keep the WebView bridge working for writes.
     */
    fun onSessionCaptured(token: String, cookies: String?) {
        if (token.length < 20 || _state.value.busy) return
        viewModelScope.launch {
            _state.value = LoginUiState(busy = true)
            val profile = attempt { music.me(token) }
            if (profile == null) {
                _state.value = LoginUiState(error = "Could not sign in to SoundCloud. Try again.")
            } else {
                session.cookies = cookies?.takeIf { it.isNotBlank() }
                session.accessToken = token
                _state.value = LoginUiState(signedIn = true)
                scope.launch { library.syncLikes(force = true) }
            }
        }
    }

    fun browseAsGuest() {
        _state.value = _state.value.copy(signedIn = true)
    }
}
