package app.norppa.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.norppa.data.remote.Account
import app.norppa.data.remote.GUEST
import app.norppa.data.remote.Sessions
import app.norppa.ui.theme.Dimens

/** Every profile on this phone, to change between, add to, or sign out of. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountSheet(
    sessions: Sessions,
    onSwitch: (Long) -> Unit,
    onAdd: () -> Unit,
    onSignOut: (id: Long, erase: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var leaving by remember { mutableStateOf<Account?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
            sessions.accounts.forEach { account ->
                ProfileRow(account.name, account.avatarUrl, account.id == sessions.profile, { onSwitch(account.id) }) {
                    IconButton(onClick = { leaving = account }) {
                        Icon(
                            Icons.AutoMirrored.Filled.Logout,
                            contentDescription = "Sign out of ${account.name}",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            ProfileRow("Guest", null, sessions.profile == GUEST, { onSwitch(GUEST) })
            Row(
                Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClick = onAdd).padding(horizontal = Dimens.screenPadding),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.padding(8.dp).size(24.dp))
                Text("Add account", style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
    leaving?.let { account ->
        SignOutDialog(
            name = account.name,
            onConfirm = { erase ->
                leaving = null
                onSignOut(account.id, erase)
            },
            onDismiss = { leaving = null },
        )
    }
}

private val Account.name: String get() = username ?: "SoundCloud account"

@Composable
private fun ProfileRow(
    name: String,
    avatarUrl: String?,
    selected: Boolean,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(start = Dimens.screenPadding, end = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(avatarUrl, 40.dp, radius = 20.dp, icon = Icons.Filled.Person)
        Row(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (selected) Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
        trailing()
    }
}

@Composable
private fun SignOutDialog(name: String, onConfirm: (erase: Boolean) -> Unit, onDismiss: () -> Unit) {
    var erase by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sign out of $name?") },
        text = {
            Row(
                Modifier.fillMaxWidth().toggleable(value = erase, role = Role.Checkbox) { erase = it },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = erase, onCheckedChange = null, modifier = Modifier.padding(end = 12.dp))
                Text("Also delete its history, stats and blocked artists from this phone")
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(erase) }) { Text("Sign out") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
