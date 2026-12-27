package app.norppa.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.norppa.data.PlaylistSource
import app.norppa.data.SettingsStore
import app.norppa.data.model.Playlist
import app.norppa.data.remote.attempt
import app.norppa.data.repo.LibraryRepository
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.components.AppMenu
import app.norppa.ui.components.PlaylistTabs
import app.norppa.ui.components.NewPlaylistDialog
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.PageHeader
import app.norppa.ui.components.PlaylistRow
import app.norppa.ui.components.SearchField
import app.norppa.ui.components.ShareButton
import app.norppa.ui.components.SoundCloudPages
import app.norppa.ui.components.TrackListSkeleton
import app.norppa.ui.components.countLabel
import app.norppa.ui.theme.itemMotion
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlaylistsUiState(
    val loading: Boolean = true,
    val playlists: List<Playlist> = emptyList(),
    val creating: Boolean = false,
    val createFailed: Boolean = false,
    /** Set once a playlist exists, so the screen can open it. */
    val created: Playlist? = null,
    /** Playlists, albums and mixes of others that this account liked; null until they are read. */
    val liked: List<Playlist>? = null,
)

@HiltViewModel
class PlaylistsViewModel @Inject constructor(
    private val library: LibraryRepository,
    private val settings: SettingsStore,
    private val device: app.norppa.data.repo.DevicePlaylists,
    private val session: app.norppa.data.remote.SessionStore,
) : ViewModel() {

    internal var lastTab: PlaylistSource
        get() = settings.playlistTab(writable = false)
        set(value) = settings.rememberPlaylistTab(value)

    val local = device.playlists
    private val _state = MutableStateFlow(PlaylistsUiState())
    val state: StateFlow<PlaylistsUiState> = _state.asStateFlow()

    init {
        if (session.loggedIn.value) load()
        viewModelScope.launch {
            library.likedPlaylists.collect { liked -> _state.update { it.copy(liked = liked) } }
        }
        viewModelScope.launch {
            // Read before in this session: the sync would say it is too soon and change nothing.
            if (session.loggedIn.value) attempt { library.syncLikes(force = library.likedPlaylists.value == null) }
            _state.update { it.copy(liked = it.liked ?: emptyList()) }
        }
    }

    fun load() {
        if (!session.loggedIn.value) return
        viewModelScope.launch {
            val playlists = runCatching { library.myPlaylists() }.getOrDefault(emptyList())
            _state.update { it.copy(loading = false, playlists = playlists) }
        }
    }

    fun create(title: String, isPrivate: Boolean, onDevice: Boolean) {
        if (title.isBlank() || _state.value.creating) return
        _state.update { it.copy(creating = true, createFailed = false) }
        viewModelScope.launch {
            val created = if (onDevice) attempt { device.create(title) } else library.createPlaylist(title, emptyList(), isPrivate)
            _state.update {
                it.copy(creating = false, createFailed = created == null, created = created)
            }
        }
    }

    fun consumeCreated() = _state.update { it.copy(created = null) }

    fun dismissFailure() = _state.update { it.copy(createFailed = false) }
}

@Composable
fun PlaylistsScreen(
    onBack: () -> Unit,
    viewModel: PlaylistsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val bottom = LocalBottomInset.current
    var creating by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var sortByTitle by rememberSaveable { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    val signedIn by app.norppa.ui.LocalSession.current.loggedIn.collectAsStateWithLifecycle()
    val local by viewModel.local.collectAsStateWithLifecycle(emptyList())
    var tab by rememberSaveable(signedIn) { mutableStateOf(if (signedIn) viewModel.lastTab else PlaylistSource.Local) }
    val onDevice = !signedIn || tab == PlaylistSource.Local
    val showLiked = signedIn && tab == PlaylistSource.Liked
    val all = if (onDevice) local else if (showLiked) state.liked.orEmpty() else state.playlists
    val loading = !onDevice && (if (showLiked) state.liked == null else state.loading)
    val playlists = remember(all, query, sortByTitle) {
        val filter = query.trim()
        val matches = if (filter.isEmpty()) all else all.filter {
            it.title.contains(filter, ignoreCase = true)
        }
        if (sortByTitle) matches.sortedBy { it.title.lowercase() } else matches
    }

    // Returning from a playlist must not show the list as it was before that playlist was edited
    // or deleted, so reload whenever this screen is resumed.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.load()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(state.created) {
        val created = state.created ?: return@LaunchedEffect
        viewModel.consumeCreated()
        viewModel.load()
        actions.openPlaylist(created.routeKey)
    }
    LaunchedEffect(state.createFailed) {
        if (state.createFailed) {
            failure = true
            viewModel.dismissFailure()
        }
    }

    if (creating) {
        NewPlaylistDialog(
            onDevice = onDevice,
            busy = state.creating,
            existing = if (onDevice) local.map { it.title } else emptyList(),
            onDismiss = { creating = false },
            onCreate = { title, isPrivate ->
                creating = false
                viewModel.create(title, isPrivate, onDevice)
            },
        )
    }
    if (failure) {
        AlertDialog(
            onDismissRequest = { failure = false },
            title = { Text("Could not create the playlist") },
            text = { Text(if (onDevice) "Choose a unique name up to 160 characters." else "Try again.") },
            confirmButton = { TextButton(onClick = { failure = false }) { Text("OK") } },
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(bottom = bottom + 24.dp),
    ) {
        item {
            PageHeader(
                title = if (signedIn) "Playlists" else "Local playlists",
                subtitle = if (loading) null else countLabel(playlists.size, "playlist"),
                onBack = onBack,
            ) {
                Box {
                    IconButton(onClick = { sortMenu = true }) {
                        Icon(Icons.Filled.FilterList, contentDescription = "Sort playlists")
                    }
                    AppMenu(expanded = sortMenu, onDismiss = { sortMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Recent first") },
                            onClick = {
                                sortByTitle = false
                                sortMenu = false
                            },
                            trailingIcon = if (!sortByTitle) {
                                { Icon(Icons.Filled.Check, contentDescription = "Selected") }
                            } else null,
                        )
                        DropdownMenuItem(
                            text = { Text("Title A–Z") },
                            onClick = {
                                sortByTitle = true
                                sortMenu = false
                            },
                            trailingIcon = if (sortByTitle) {
                                { Icon(Icons.Filled.Check, contentDescription = "Selected") }
                            } else null,
                        )
                    }
                }
                if (onDevice) DeviceBackupMenu(local.isNotEmpty())
                else ShareButton(SoundCloudPages.LIBRARY, "Your playlists")
            }
        }

        if (signedIn) item {
            PlaylistTabs(tab, includeLiked = true) {
                tab = it
                viewModel.lastTab = it
                query = ""
            }
        }
        if (all.isNotEmpty()) item {
            SearchField(query, "Search playlists", { query = it }, Modifier.padding(top = 12.dp))
        }
        if (!showLiked) item {
            FilledTonalButton(
                onClick = { creating = true },
                enabled = !state.creating,
                modifier = Modifier.padding(horizontal = app.norppa.ui.theme.Dimens.screenPadding, vertical = 12.dp),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(if (onDevice) "New local playlist" else "New SoundCloud playlist")
            }
        }

        when {
            loading && all.isEmpty() -> item(key = "skeleton") { TrackListSkeleton(itemMotion()) }
            all.isEmpty() -> item { EmptyState(if (showLiked) "No liked playlists or albums" else if (onDevice) "No local playlists" else "No SoundCloud playlists") }
            playlists.isEmpty() -> item { EmptyState("No playlists match your search") }
            else -> items(playlists, key = { it.routeKey }) { playlist ->
                PlaylistRow(playlist, itemMotion(), showOwner = showLiked) { actions.openPlaylist(playlist.routeKey) }
            }
        }
    }
}
