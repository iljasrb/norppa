package app.norppa.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.model.User
import app.norppa.data.remote.SessionStore
import app.norppa.data.repo.LibraryRepository
import app.norppa.data.repo.MusicRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class LoginUiState(
    val busy: Boolean = false,
    val signedIn: Boolean = false,
    val error: String? = null,
    val profile: User? = null,
)

@HiltViewModel
class LoginViewModel @Inject constructor(
    private val session: SessionStore,
    private val music: MusicRepository,
    private val library: LibraryRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(LoginUiState(signedIn = session.accessToken != null))
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    /**
     * Called when the login WebView hands over the session it just created. The token is the same
     * OAuth token soundcloud.com itself uses; the cookies keep the WebView bridge working for writes.
     */
    fun onSessionCaptured(token: String, cookies: String?) {
        if (token.length < 20) return
        viewModelScope.launch {
            _state.value = LoginUiState(busy = true)
            session.accessToken = token
            cookies?.takeIf { it.isNotBlank() }?.let { session.cookies = it }
            val profile = runCatching { music.me() }.getOrNull()
            if (profile == null) {
                _state.value = LoginUiState(error = "Signed in, but SoundCloud rejected the session")
            } else {
                runCatching { library.syncLikes(force = true) }
                _state.value = LoginUiState(signedIn = true, profile = profile)
            }
        }
    }

    fun onError(message: String) {
        _state.value = _state.value.copy(busy = false, error = message)
    }

    fun browseAsGuest() {
        _state.value = _state.value.copy(signedIn = true)
    }
}
