package app.norppa.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.remote.SoundCloudLink
import app.norppa.data.remote.SoundCloudLinks
import app.norppa.data.repo.LinkResolver
import app.norppa.data.repo.LinkTarget
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class DeepLinkUiState(
    /** Where the link landed. Cleared once the screen it names is on the stack. */
    val target: LinkTarget? = null,
    /** What to say when the link could not be opened at all. */
    val message: String? = null,
)

/**
 * Opens the link the activity was started or resumed with.
 *
 * Resolution is asynchronous and can fail, which is why this is not done inline in the activity: a
 * dead link has to end in a sentence on screen rather than an artist page that never fills. Holding
 * the result here also lets a link wait out the sign-in flow instead of being replaced by it.
 */
@HiltViewModel
class DeepLinkViewModel @Inject constructor(
    private val resolver: LinkResolver,
) : ViewModel() {

    private val _state = MutableStateFlow(DeepLinkUiState())
    val state: StateFlow<DeepLinkUiState> = _state.asStateFlow()

    /** Takes one address; the caller drops it afterwards, so the same link twice opens twice. */
    fun open(raw: String) {
        val link = SoundCloudLinks.parse(raw)
        if (link == null) {
            _state.value = DeepLinkUiState(message = "Norppa cannot open that link")
            return
        }
        viewModelScope.launch {
            val target = resolver.resolve(link)
            _state.value = if (target != null) {
                DeepLinkUiState(target = target)
            } else {
                DeepLinkUiState(message = failureMessage(link))
            }
        }
    }

    fun consumeTarget() = _state.update { it.copy(target = null) }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    /** A spent share link is a different kind of nothing from a permalink that never existed. */
    private fun failureMessage(link: SoundCloudLink): String =
        if (link is SoundCloudLink.ShortLink) "That short link is dead or has expired"
        else "SoundCloud could not find anything at that link"
}
