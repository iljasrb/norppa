package app.norppa.ui.screens

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.ui.components.countLabel
import app.norppa.ui.theme.Dimens

@Composable
fun ScrobbleSection(viewModel: SettingsViewModel, onOpenScrobbling: () -> Unit) {
    val enabled by viewModel.scrobblingEnabled.collectAsStateWithLifecycle()
    val accounts by viewModel.scrobbleAccounts.collectAsStateWithLifecycle()
    val sendNowPlaying by viewModel.sendNowPlaying.collectAsStateWithLifecycle()
    val smartScrobble by viewModel.smartScrobble.collectAsStateWithLifecycle()
    val leadArtistOnly by viewModel.leadArtistOnly.collectAsStateWithLifecycle()
    val useVersionArtist by viewModel.useVersionArtist.collectAsStateWithLifecycle()
    val percent by viewModel.scrobblePercent.collectAsStateWithLifecycle()
    val cap by viewModel.scrobbleCapMinutes.collectAsStateWithLifecycle()

    SettingsGroup("Scrobbling") {
        SettingSwitch(
            title = "Scrobbling",
            description = "Send plays to services you’ve connected after you’ve listened long enough.",
            checked = enabled,
            onCheckedChange = viewModel::setScrobblingEnabled,
        )
        val connected = accounts.count { it.connected }
        SettingLink(
            title = "Connect a scrobbling service",
            description = if (connected == 0) {
                "Set up Last.fm, Libre.fm, or ListenBrainz."
            } else {
                "${countLabel(connected, "service")} connected"
            },
            enabled = enabled,
            onClick = onOpenScrobbling,
        )
        SettingSwitch(
            title = "Send now playing",
            description = "Show the current track on your connected services as soon as it starts.",
            checked = sendNowPlaying,
            onCheckedChange = viewModel::setSendNowPlaying,
            enabled = enabled,
        )
        // Everything below is the same switch's detail — when a play counts, and what it is called — so it
        // stays inside this group instead of under headers of its own.
        Text(
            "For tracks at least 30 seconds long, log the play after $percent% or ${countLabel(cap, "minute")}, whichever comes first.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = Dimens.screenPadding, end = Dimens.screenPadding, top = 14.dp, bottom = 4.dp),
        )
        StepperRow(
            title = "Scrobble after",
            controlsLabel = "percentage listened",
            value = "$percent%",
            onDecrease = { viewModel.setScrobblePercent(percent - 5) },
            onIncrease = { viewModel.setScrobblePercent(percent + 5) },
            decreaseEnabled = enabled && percent > 5,
            increaseEnabled = enabled && percent < 100,
            enabled = enabled,
        )
        StepperRow(
            title = "At most",
            controlsLabel = "maximum time before scrobbling",
            value = "$cap min",
            onDecrease = { viewModel.setScrobbleCapMinutes(cap - 1) },
            onIncrease = { viewModel.setScrobbleCapMinutes(cap + 1) },
            decreaseEnabled = enabled && cap > 1,
            increaseEnabled = enabled && cap < 15,
            enabled = enabled,
        )
        SettingSwitch(
            title = "Smart scrobbling",
            description = "Tidy up track and artist names, and check uncertain credits with MusicBrainz.",
            checked = smartScrobble,
            onCheckedChange = viewModel::setSmartScrobble,
            enabled = enabled,
        )
        SettingSwitch(
            title = "Use edit or remix artist",
            description = if (smartScrobble) {
                "Use the named artist behind the version you played."
            } else {
                "Turn on Smart scrobbling to use the artist behind the version you played."
            },
            checked = useVersionArtist,
            onCheckedChange = viewModel::setUseVersionArtist,
            enabled = enabled && smartScrobble,
        )
        SettingSwitch(
            title = "First artist only",
            description = "Applies to plays sent to Last.fm and Libre.fm.",
            checked = leadArtistOnly,
            onCheckedChange = viewModel::setLeadArtistOnly,
            enabled = enabled,
        )
        MusicLookupReset(viewModel)
    }
}

@Composable
private fun MusicLookupReset(viewModel: SettingsViewModel) {
    val cleared by viewModel.cleared.collectAsStateWithLifecycle()
    var confirming by rememberSaveable { mutableStateOf(false) }
    SettingLink(
        title = "Clear smart scrobble cache",
        description = if (cleared > 0) {
            "Cleared. Norppa will look up tracks again as needed."
        } else {
            "Look up tracks again when their names are uncertain."
        },
        onClick = { confirming = true },
    )

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Clear smart scrobble cache?") },
            text = { Text("This clears saved matches and artist spellings learned from MusicBrainz.") },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    viewModel.clearSmartScrobbleCache()
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun StepperRow(
    title: String,
    controlsLabel: String,
    value: String,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    decreaseEnabled: Boolean,
    increaseEnabled: Boolean,
    enabled: Boolean,
) {
    val titleColor = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Dimens.screenPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = titleColor,
        )
        TimingButton("−", "Decrease $controlsLabel", decreaseEnabled, onDecrease)
        Text(
            value,
            style = MaterialTheme.typography.bodyLarge,
            color = titleColor,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 48.dp),
        )
        TimingButton("+", "Increase $controlsLabel", increaseEnabled, onIncrease)
    }
}

@Composable
private fun TimingButton(symbol: String, label: String, enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.semantics { contentDescription = label }) {
        Text(symbol, style = MaterialTheme.typography.titleMedium, modifier = Modifier.clearAndSetSemantics {})
    }
}
