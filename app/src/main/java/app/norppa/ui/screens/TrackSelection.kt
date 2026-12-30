package app.norppa.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.norppa.data.model.Track
import app.norppa.ui.LocalPlayback
import app.norppa.ui.components.AppMenu

internal class TrackSelection {
    var editing by mutableStateOf(false)
    var ids by mutableStateOf(emptySet<Long>())
    var pending by mutableStateOf(emptySet<Long>())

    fun toggle(id: Long) {
        ids = if (id in ids) ids - id else ids + id
    }

    fun finish() {
        editing = false
        ids = emptySet()
        pending = emptySet()
    }
}

@Composable
internal fun rememberSelection(source: String, onRemove: (Set<Long>) -> Unit): TrackSelection {
    val selection = remember(source) { TrackSelection() }
    BackHandler(selection.editing) { selection.finish() }
    val pending = selection.pending
    if (pending.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { selection.pending = emptySet() },
            title = { Text("Remove from $source?") },
            text = { Text(if (pending.size == 1) "Remove this track?" else "Remove ${pending.size} selected tracks?") },
            confirmButton = {
                TextButton(onClick = {
                    onRemove(pending)
                    selection.finish()
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { selection.pending = emptySet() }) { Text("Cancel") } },
        )
    }
    return selection
}

@Composable
internal fun SelectionActions(
    selection: TrackSelection,
    visible: List<Long>,
    playable: List<Track>,
    onPlay: (List<Track>) -> Unit,
    enabled: Boolean = true,
) {
    val playback = LocalPlayback.current
    var menu by remember { mutableStateOf(false) }
    if (!selection.editing) {
        IconButton(enabled = enabled && visible.isNotEmpty(), onClick = { selection.editing = true }) {
            Icon(Icons.Filled.Edit, contentDescription = "Edit tracks")
        }
        return
    }
    IconButton(onClick = selection::finish) {
        Icon(Icons.Filled.Check, contentDescription = "Finish editing")
    }
    Box {
        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Selection actions") }
        AppMenu(expanded = menu, onDismiss = { menu = false }) {
            val selected = playable.filter { it.id in selection.ids }
            val all = visible.isNotEmpty() && selection.ids.containsAll(visible)
            DropdownMenuItem(text = { Text(if (all) "Deselect all" else "Select all") }, onClick = {
                menu = false
                selection.ids = if (all) selection.ids - visible.toSet() else selection.ids + visible
            })
            DropdownMenuItem(text = { Text("Play") }, enabled = selected.isNotEmpty(), onClick = {
                menu = false
                onPlay(selected)
            })
            DropdownMenuItem(text = { Text("Add to queue") }, enabled = selected.isNotEmpty(), onClick = {
                menu = false
                playback.addToQueue(selected)
            })
            DropdownMenuItem(text = { Text("Remove") }, enabled = enabled && selection.ids.isNotEmpty(), onClick = {
                menu = false
                selection.pending = selection.ids
            })
        }
    }
}
