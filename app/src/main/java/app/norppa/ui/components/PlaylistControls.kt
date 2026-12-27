package app.norppa.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

import app.norppa.data.PlaylistSource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaylistTabs(selected: PlaylistSource, includeLiked: Boolean, selection: PlaylistSelection? = null, onSelect: (PlaylistSource) -> Unit) {
    val tabs = PlaylistSource.entries.filter { includeLiked || it != PlaylistSource.Liked }
    PrimaryTabRow(selectedTabIndex = tabs.indexOf(selected)) {
        tabs.forEach { source ->
            val count = selection?.count(source == PlaylistSource.Local) ?: 0
            Tab(
                selected = source == selected,
                onClick = { if (source != selected) onSelect(source) },
                text = { Text(if (count > 0) "${source.name} ($count)" else source.name) },
            )
        }
    }
}

@Composable
internal fun NewPlaylistDialog(
    onDevice: Boolean,
    busy: Boolean,
    onDismiss: () -> Unit,
    existing: List<String> = emptyList(),
    staging: Boolean = false,
    onCreate: (String, Boolean) -> Unit,
) {
    var title by rememberSaveable { mutableStateOf("") }
    var isPrivate by rememberSaveable { mutableStateOf(false) }
    val error = when {
        onDevice && title.trim().length > 160 -> "Use up to 160 characters"
        existing.any { it.equals(title.trim(), ignoreCase = true) } -> "Name already in use"
        else -> null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (onDevice) "New local playlist" else "New SoundCloud playlist") },
        text = {
            Column {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Name") },
                    singleLine = true,
                    isError = error != null,
                    supportingText = error?.let { { Text(it) } },
                )
                if (onDevice) Text("Everyone using Norppa on this device can edit this playlist.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                else Row(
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
                onClick = { onCreate(title.trim(), isPrivate) },
                enabled = title.isNotBlank() && !busy && error == null,
            ) { Text(if (busy) "Creating…" else if (staging) "Select" else "Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
