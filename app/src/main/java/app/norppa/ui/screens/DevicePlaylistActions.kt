package app.norppa.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.remote.attempt
import app.norppa.data.repo.DevicePlaylists
import app.norppa.data.repo.PlaylistTransfer
import app.norppa.playback.PlaybackConnection
import app.norppa.ui.components.AppMenu
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.launch

@HiltViewModel
class DevicePlaylistViewModel @Inject constructor(
    private val device: DevicePlaylists,
    private val transfer: PlaylistTransfer,
    private val playback: PlaybackConnection,
) : ViewModel() {
    val playlists = device.playlists
    var importing by mutableStateOf(false)
        private set

    fun importFile(uri: Uri) {
        if (importing) return
        importing = true
        viewModelScope.launch {
            try {
                val result = attempt { transfer.importFile(uri) }
                playback.showMessage(if (result == null) "Import failed. Check the file and connection for SoundCloud links."
                    else with(result) { "$created new playlists, $added tracks added, $duplicates duplicates, $skipped skipped" })
            } finally {
                importing = false
            }
        }
    }

    fun export(uri: Uri, route: String?, m3u: Boolean) {
        viewModelScope.launch {
            val ok = attempt { transfer.export(uri, route, m3u) }
            playback.showMessage(if (ok != null) "Export saved" else "Could not save export")
        }
    }
}

@Composable
internal fun DeviceBackupMenu(hasLists: Boolean, model: DevicePlaylistViewModel = hiltViewModel()) {
    var open by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        it?.let(model::importFile)
    }
    val backup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        if (it != null) model.export(it, null, false)
    }
    if (importing) AlertDialog(
        onDismissRequest = { importing = false },
        title = { Text("Import playlists") },
        text = { Text("Choose a Norppa JSON backup or an M3U or text file with SoundCloud track links. Links need internet access. Matching names merge and new tracks go at the end.") },
        confirmButton = { TextButton(onClick = { importing = false; picker.launch(arrayOf("*/*")) }) { Text("Choose file") } },
        dismissButton = { TextButton(onClick = { importing = false }) { Text("Cancel") } },
    )
    Box {
        IconButton(onClick = { open = true }, enabled = !model.importing) {
            if (model.importing) CircularProgressIndicator(Modifier.size(22.dp))
            else Icon(Icons.Filled.MoreVert, contentDescription = "Local playlist options")
        }
        AppMenu(expanded = open, onDismiss = { open = false }) {
            DropdownMenuItem(text = { Text("Import") }, onClick = { open = false; importing = true })
            DropdownMenuItem(text = { Text("Back up all") }, enabled = hasLists,
                onClick = { open = false; backup.launch("Norppa playlists.json") })
        }
    }
}

@Composable
internal fun rememberPlaylistExport(route: String, title: String, model: DevicePlaylistViewModel = hiltViewModel()): () -> Unit {
    var open by remember { mutableStateOf(false) }
    val name = title.filter { it.isLetterOrDigit() || it in " -_" }.trim().take(80).ifEmpty { "Playlist" }
    val json = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        if (it != null) model.export(it, route, false)
    }
    val m3u = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/x-mpegurl")) {
        if (it != null) model.export(it, route, true)
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Export this playlist") },
        text = {
            Column {
                TextButton(onClick = { open = false; json.launch("$name.json") }) { Text("Norppa backup (JSON)") }
                TextButton(onClick = { open = false; m3u.launch("$name.m3u") }) { Text("SoundCloud links (M3U)") }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
    )
    return { open = true }
}
