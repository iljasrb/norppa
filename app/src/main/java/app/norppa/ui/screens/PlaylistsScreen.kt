package app.norppa.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.norppa.data.model.Playlist
import app.norppa.data.remote.attempt
import app.norppa.data.repo.LibraryRepository
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.components.AppMenu
import app.norppa.ui.components.ChoiceChips
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.PageHeader
import app.norppa.ui.components.PlaylistRow
import app.norppa.ui.components.SearchField
import app.norppa.ui.components.ShareButton
import app.norppa.ui.components.SoundCloudPages
import app.norppa.ui.components.TrackListSkeleton
import app.norppa.ui.components.countLabel
import app.norppa.ui.theme.Dimens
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
) : ViewModel() {

    private val _state = MutableStateFlow(PlaylistsUiState())
    val state: StateFlow<PlaylistsUiState> = _state.asStateFlow()

    init {
        load()
        viewModelScope.launch {
            library.likedPlaylists.collect { liked -> _state.update { it.copy(liked = liked) } }
        }
        viewModelScope.launch {
            // Read before in this session: the sync would say it is too soon and change nothing.
            attempt { library.syncLikes(force = library.likedPlaylists.value == null) }
            _state.update { it.copy(liked = it.liked ?: emptyList()) }
        }
    }

    fun load() {
        viewModelScope.launch {
            val playlists = runCatching { library.myPlaylists() }.getOrDefault(emptyList())
            _state.update { it.copy(loading = false, playlists = playlists) }
        }
    }

    fun create(title: String, isPrivate: Boolean) {
        if (title.isBlank() || _state.value.creating) return
        _state.update { it.copy(creating = true, createFailed = false) }
        viewModelScope.launch {
            val created = library.createPlaylist(title, emptyList(), isPrivate)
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
    var showLiked by rememberSaveable { mutableStateOf(false) }
    val all = if (showLiked) state.liked.orEmpty() else state.playlists
    val loading = if (showLiked) state.liked == null else state.loading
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
            busy = state.creating,
            onDismiss = { creating = false },
            onCreate = { title, isPrivate ->
                creating = false
                viewModel.create(title, isPrivate)
            },
        )
    }
    if (failure) {
        AlertDialog(
            onDismissRequest = { failure = false },
            title = { Text("Could not create the playlist") },
            text = { Text("Try again.") },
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
                title = "Playlists",
                subtitle = countLabel(playlists.size, "playlist"),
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
                // The same list on the site, under your library — a link worth handing to another
                // app, titled so it does not arrive indistinguishable from the likes link.
                ShareButton(SoundCloudPages.LIBRARY, "Your playlists")
            }
        }

        item {
            ChoiceChips(
                options = listOf(false, true),
                selected = showLiked,
                label = { liked -> if (liked) "Liked" else "Yours" },
                onSelect = { showLiked = it },
                modifier = Modifier.padding(bottom = 12.dp),
            )
        }

        item { SearchField(query, "Search playlists", onQueryChange = { query = it }) }

        if (!showLiked) item {
            FilledTonalButton(
                onClick = { creating = true },
                modifier = Modifier.padding(horizontal = Dimens.screenPadding, vertical = 8.dp),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("New playlist")
            }
        }

        when {
            loading && all.isEmpty() -> item(key = "skeleton") { TrackListSkeleton(itemMotion()) }
            all.isEmpty() -> item { EmptyState(if (showLiked) "No liked playlists or albums" else "No playlists") }
            playlists.isEmpty() -> item { EmptyState("No playlists match your search") }
            else -> items(playlists, key = { it.likeKey }) { playlist ->
                PlaylistRow(playlist, itemMotion(), showOwner = showLiked) { actions.openPlaylist(playlist.routeKey) }
            }
        }
    }
}

@Composable
private fun NewPlaylistDialog(
    busy: Boolean,
    onDismiss: () -> Unit,
    onCreate: (String, Boolean) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var isPrivate by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New playlist") },
        text = {
            Column {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Name") },
                    singleLine = true,
                )
                Row(
                    Modifier.padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Switch(checked = isPrivate, onCheckedChange = { isPrivate = it })
                    Spacer(Modifier.width(12.dp))
                    Text("Private", style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onCreate(title, isPrivate) },
                enabled = title.isNotBlank() && !busy,
            ) { Text(if (busy) "Creating…" else "Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
