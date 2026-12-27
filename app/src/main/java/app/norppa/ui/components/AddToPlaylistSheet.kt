package app.norppa.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.norppa.data.PlaylistSource
import app.norppa.data.SettingsStore
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.remote.SessionStore
import app.norppa.data.remote.attempt
import app.norppa.data.repo.DevicePlaylists
import app.norppa.data.repo.LibraryRepository
import app.norppa.playback.PlaybackConnection
import app.norppa.ui.LocalSession
import app.norppa.ui.theme.Dimens
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.launch

internal data class PlaylistTarget(val local: Boolean, val playlist: Playlist, val draft: Boolean = false) {
    val key = if (draft) "new:$local:${playlist.title}" else playlist.routeKey
    fun containsTrack(id: Long) = playlist.tracks?.any { it.id == id } == true
}

internal class PlaylistSelection(private val trackId: Long) {
    private val targets = mutableStateMapOf<String, PlaylistTarget>()
    val size get() = targets.size
    fun snapshot() = targets.values.toList()
    fun count(local: Boolean) = targets.values.count { it.local == local }
    fun checked(target: PlaylistTarget) = target.key in targets
    fun select(target: PlaylistTarget, checked: Boolean) {
        if (checked && !target.containsTrack(trackId)) targets[target.key] = target
        else targets.remove(target.key)
    }
}

@HiltViewModel
internal class AddToPlaylistViewModel @Inject constructor(
    private val settings: SettingsStore,
    private val device: DevicePlaylists,
    private val library: LibraryRepository,
    private val session: SessionStore,
    private val playback: PlaybackConnection,
) : ViewModel() {
    internal var lastTab: PlaylistSource
        get() = settings.playlistTab(writable = true)
        set(value) = settings.rememberPlaylistTab(value)

    val local = device.playlists
    suspend fun remote() = attempt { library.myPlaylists() }.orEmpty()

    fun save(track: Track, profile: Long, targets: List<PlaylistTarget>) {
        viewModelScope.launch {
            val failed = targets.filterNot { target ->
                val list = target.playlist
                attempt {
                    when {
                        target.local && target.draft -> { device.create(list.title, track); true }
                        target.local -> { device.add(list.routeKey, track); true }
                        session.profile.value != profile || !session.loggedIn.value -> false
                        target.draft -> library.createPlaylist(list.title, listOf(track.id), list.isPrivate) != null
                        else -> library.addToPlaylist(list.id, listOf(track.id))
                    }
                } == true
            }
            val saved = targets.size - failed.size
            playback.showMessage(when {
                failed.isEmpty() -> "Saved to ${countLabel(saved, "playlist")}"
                targets.size == 1 -> "Could not save to “${targets.first().playlist.title}”"
                failed.size == 1 -> "$saved saved, failed to save to “${failed.first().playlist.title}”"
                else -> "$saved saved, ${failed.size} failed"
            })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddToPlaylistSheet(track: Track, onDismiss: () -> Unit, model: AddToPlaylistViewModel = hiltViewModel()) {
    val session = LocalSession.current
    val signedIn by session.loggedIn.collectAsStateWithLifecycle()
    val profile by session.profile.collectAsStateWithLifecycle()
    val local by model.local.collectAsStateWithLifecycle(emptyList())
    key(profile, signedIn, track.id) {
        val remote by produceState<List<Playlist>?>(null) {
            if (signedIn) value = model.remote()
        }
        var tab by remember { mutableStateOf(if (signedIn) model.lastTab else PlaylistSource.Local) }
        val onDevice = tab == PlaylistSource.Local
        val lists = if (onDevice) local else remote
        var query by remember(tab) { mutableStateOf("") }
        var creating by remember { mutableStateOf(false) }
        val drafts = remember { mutableStateListOf<PlaylistTarget>() }
        val selected = remember { PlaylistSelection(track.id) }
        val rows = remember(lists, drafts.toList(), query, tab) {
            (drafts.filter { it.local == onDevice } + lists.orEmpty().map { PlaylistTarget(onDevice, it) })
                .filter { it.playlist.title.contains(query.trim(), ignoreCase = true) }
        }
        if (creating) {
            NewPlaylistDialog(
                onDevice = onDevice,
                busy = false,
                staging = true,
                onDismiss = { creating = false },
                existing = drafts.filter { it.local == onDevice }.map { it.playlist.title } +
                    if (onDevice) local.map { it.title } else emptyList(),
                onCreate = { name, privateList ->
                    val list = Playlist(title = name, sharing = if (privateList) "private" else null)
                    val target = PlaylistTarget(onDevice, list, draft = true)
                    drafts.add(0, target)
                    selected.select(target, true)
                    query = ""
                    creating = false
                },
            )
        }
        ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxHeight(0.88f)) {
                Row(Modifier.padding(horizontal = Dimens.screenPadding), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Add to playlists", style = MaterialTheme.typography.titleLarge)
                        Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { creating = true }) {
                        Icon(Icons.Filled.Add, contentDescription = "New playlist")
                        Text("New")
                    }
                }
                if (signedIn) PlaylistTabs(tab, includeLiked = false, selection = selected) {
                    tab = it
                    model.lastTab = it
                }
                SearchField(query, "Search playlists", { query = it }, Modifier.padding(vertical = 8.dp))
                key(tab, query) {
                    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                        if (rows.isEmpty()) item {
                            if (lists == null) LoadingBox()
                            else EmptyState(when {
                                query.isNotBlank() -> "No matching playlists"
                                onDevice -> "No local playlists"
                                else -> "No SoundCloud playlists"
                            })
                        }
                        items(rows, key = { it.key }) { target ->
                            val checked = selected.checked(target)
                            val already = target.containsTrack(track.id)
                            PlaylistRowContent(
                                target.playlist,
                                modifier = Modifier.toggleable(checked || already, enabled = !already, role = Role.Checkbox) {
                                    selected.select(target, it)
                                },
                                showOwner = false,
                                detail = when {
                                    already -> "Already added"
                                    target.draft -> "New playlist"
                                    else -> trackCountLabel(target.playlist.track_count)
                                },
                            ) {
                                if (already) Icon(Icons.Filled.Check, null)
                                else Checkbox(checked, onCheckedChange = null)
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = Dimens.screenPadding, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Spacer(Modifier.weight(1f))
                    Button(enabled = selected.size > 0, onClick = {
                        model.save(track, profile, selected.snapshot())
                        onDismiss()
                    }) { Text(if (selected.size == 0) "Add" else "Add to ${countLabel(selected.size, "playlist")}") }
                }
            }
        }
    }
}
