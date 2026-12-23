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
import app.norppa.ui.components.Haptic
import app.norppa.ui.components.rememberHaptics
import app.norppa.ui.theme.Dimens

/** Everything that shapes a scrobble, once a service is there to receive it. */
@Composable
internal fun ScrobbleSettings(viewModel: ScrobblingViewModel, enabled: Boolean) {
    val sendNowPlaying by viewModel.sendNowPlaying.collectAsStateWithLifecycle()
    val smartScrobble by viewModel.smartScrobble.collectAsStateWithLifecycle()
    val leadArtistOnly by viewModel.leadArtistOnly.collectAsStateWithLifecycle()
    val useVersionArtist by viewModel.useVersionArtist.collectAsStateWithLifecycle()
    val chapters by viewModel.scrobbleChapters.collectAsStateWithLifecycle()
    val percent by viewModel.scrobblePercent.collectAsStateWithLifecycle()
    val cap by viewModel.scrobbleCapMinutes.collectAsStateWithLifecycle()

    SettingsGroup("Artist and title") {
        SettingSwitch(
            title = "Smart scrobbling",
            description = "Tidy up names, and check unclear ones with MusicBrainz.",
            checked = smartScrobble,
            onCheckedChange = viewModel::setSmartScrobble,
            enabled = enabled,
        )
        SettingSwitch(
            title = "Credit the remixer",
            description = "Scrobble edits and remixes under whoever made them.",
            checked = useVersionArtist,
            onCheckedChange = viewModel::setUseVersionArtist,
            enabled = enabled && smartScrobble,
        )
        SettingSwitch(
            title = "First artist only",
            description = "For Last.fm and Libre.fm, which take one artist.",
            checked = leadArtistOnly,
            onCheckedChange = viewModel::setLeadArtistOnly,
            enabled = enabled,
        )
        SettingSwitch(
            title = "Scrobble the tracks in a mix",
            description = "Instead of the mix itself, when its description has a tracklist with times.",
            checked = chapters,
            onCheckedChange = viewModel::setScrobbleChapters,
            enabled = enabled,
        )
        MusicLookupReset(viewModel, enabled = enabled && smartScrobble)
    }

    SettingsGroup("Timing") {
        SettingSwitch(
            title = "Show what’s playing now",
            checked = sendNowPlaying,
            onCheckedChange = viewModel::setSendNowPlaying,
            enabled = enabled,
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
            title = "Or at the latest after",
            controlsLabel = "maximum time before scrobbling",
            value = "$cap min",
            onDecrease = { viewModel.setScrobbleCapMinutes(cap - 1) },
            onIncrease = { viewModel.setScrobbleCapMinutes(cap + 1) },
            decreaseEnabled = enabled && cap > 1,
            increaseEnabled = enabled && cap < 15,
            enabled = enabled,
        )
        Text(
            "Tracks shorter than 30 seconds are never scrobbled.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = Dimens.screenPadding, end = Dimens.screenPadding, top = 4.dp, bottom = 14.dp),
        )
    }
}

@Composable
private fun MusicLookupReset(viewModel: ScrobblingViewModel, enabled: Boolean) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    SettingLink(
        title = "Forget MusicBrainz matches",
        enabled = enabled,
        onClick = { confirming = true },
    )

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Forget MusicBrainz matches?") },
            text = { Text("Saved matches and learned artist spellings are deleted and looked up again when needed. Your own corrections stay.") },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    viewModel.clearSmartScrobbleCache()
                }) { Text("Forget") }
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
    val haptics = rememberHaptics()
    TextButton(
        onClick = {
            haptics(Haptic.STEP)
            onClick()
        },
        enabled = enabled,
        modifier = Modifier.semantics { contentDescription = label },
    ) {
        Text(symbol, style = MaterialTheme.typography.titleMedium, modifier = Modifier.clearAndSetSemantics {})
    }
}
