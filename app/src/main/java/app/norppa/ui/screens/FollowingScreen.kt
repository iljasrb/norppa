package app.norppa.ui.screens

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.norppa.data.model.User
import app.norppa.data.remote.attempt
import app.norppa.data.repo.MusicRepository
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.components.ArtistRow
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.PageHeader
import app.norppa.ui.components.SearchField
import app.norppa.ui.components.TrackListSkeleton
import app.norppa.ui.components.countLabel
import app.norppa.ui.theme.Dimens
import app.norppa.ui.theme.itemMotion
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class FollowingViewModel @Inject constructor(private val music: MusicRepository) : ViewModel() {
    private val _artists = MutableStateFlow<List<User>?>(null)

    /** Null until they are read; the ones followed last come first. */
    val artists: StateFlow<List<User>?> = _artists.asStateFlow()

    init {
        viewModelScope.launch { _artists.value = attempt { music.followings() }.orEmpty().distinctBy { it.id } }
    }
}

@Composable
fun FollowingScreen(onBack: () -> Unit, viewModel: FollowingViewModel = hiltViewModel()) {
    val artists by viewModel.artists.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val bottom = LocalBottomInset.current
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(artists, query) {
        val filter = query.trim()
        artists.orEmpty().filter {
            it.displayName.contains(filter, ignoreCase = true) || it.username.contains(filter, ignoreCase = true)
        }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(bottom = bottom + 24.dp),
    ) {
        item { PageHeader("Following", onBack, subtitle = artists?.let { countLabel(shown.size, "artist") }) }
        item { SearchField(query, "Search artists", { query = it }, Modifier.padding(bottom = 8.dp)) }
        when {
            artists == null -> item(key = "skeleton") { TrackListSkeleton(itemMotion(), round = true) }
            shown.isEmpty() -> item { EmptyState(if (query.isBlank()) "No artists" else "No artists match your search") }
            else -> items(shown, key = { it.id }) { artist ->
                ArtistRow(artist, itemMotion(), cover = Dimens.largeThumbnail) { actions.openArtist(artist.id) }
            }
        }
    }
}
