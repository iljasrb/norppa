package app.norppa.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.ui.components.countLabel
import app.norppa.ui.theme.Dimens

/**
 * The scrobbling block in settings: where the services are set up, and when a play counts. The
 * services themselves live one page down, so adding a fourth one never lengthens this screen.
 */
@Composable
fun ScrobbleSection(viewModel: SettingsViewModel, onOpenScrobbling: () -> Unit) {
    val enabled by viewModel.scrobblingEnabled.collectAsStateWithLifecycle()
    val accounts by viewModel.scrobbleAccounts.collectAsStateWithLifecycle()
    val sendNowPlaying by viewModel.sendNowPlaying.collectAsStateWithLifecycle()
    val smartScrobble by viewModel.smartScrobble.collectAsStateWithLifecycle()
    val leadArtistOnly by viewModel.leadArtistOnly.collectAsStateWithLifecycle()
    val percent by viewModel.scrobblePercent.collectAsStateWithLifecycle()
    val cap by viewModel.scrobbleCapMinutes.collectAsStateWithLifecycle()

    Text(
        "SCROBBLING",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = Dimens.screenPadding, top = 24.dp, bottom = 4.dp),
    )

    // The master switch: off gates the whole feature, smart scrobbling included, and greys out
    // everything below it.
    SettingSwitch(
        title = "Scrobbling",
        description = "Send plays to your services; off also turns off smart scrobbling",
        checked = enabled,
        onCheckedChange = viewModel::setScrobblingEnabled,
    )

    val dim = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onOpenScrobbling)
            .padding(horizontal = Dimens.screenPadding, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Connect a scrobbling service",
            style = MaterialTheme.typography.bodyLarge,
            color = dim,
            modifier = Modifier.weight(1f),
        )
        Text(
            countLabel(accounts.count { it.connected }, "service"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Icon(
            Icons.Filled.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    SettingSwitch(
        title = "Send now playing",
        checked = sendNowPlaying,
        onCheckedChange = viewModel::setSendNowPlaying,
        enabled = enabled,
    )

    StepperRow(
        title = "Scrobble after",
        description = "of the song",
        value = "$percent%",
        onDecrease = { viewModel.setScrobblePercent(percent - 5) },
        onIncrease = { viewModel.setScrobblePercent(percent + 5) },
        decreaseEnabled = percent > 5,
        increaseEnabled = percent < 100,
        enabled = enabled,
    )
    StepperRow(
        title = "At most",
        description = "cap for long tracks",
        value = "${cap}m",
        onDecrease = { viewModel.setScrobbleCapMinutes(cap - 1) },
        onIncrease = { viewModel.setScrobbleCapMinutes(cap + 1) },
        decreaseEnabled = cap > 1,
        increaseEnabled = cap < 15,
        enabled = enabled,
    )

    SettingSwitch(
        title = "Smart scrobbling",
        description = "Experimental · cleans up titles and artists, asks MusicBrainz",
        checked = smartScrobble,
        onCheckedChange = viewModel::setSmartScrobble,
        enabled = enabled,
    )

    SettingSwitch(
        title = "First artist only",
        description = "Last.fm and Libre.fm hold one artist · off sends the whole credit",
        checked = leadArtistOnly,
        onCheckedChange = viewModel::setLeadArtistOnly,
        enabled = enabled,
    )
}

@Composable
private fun StepperRow(
    title: String,
    description: String?,
    value: String,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    decreaseEnabled: Boolean,
    increaseEnabled: Boolean,
    enabled: Boolean = true,
) {
    val titleColor = if (enabled) MaterialTheme.colorScheme.onSurface
    else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.screenPadding, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = titleColor)
            description?.let { hint ->
                Text(
                    hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        TextButton(
            onClick = onDecrease,
            enabled = enabled && decreaseEnabled,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Text("−", style = MaterialTheme.typography.titleMedium)
        }
        Text(
            value,
            style = MaterialTheme.typography.bodyLarge,
            color = titleColor,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(42.dp),
        )
        TextButton(
            onClick = onIncrease,
            enabled = enabled && increaseEnabled,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Text("+", style = MaterialTheme.typography.titleMedium)
        }
    }
}
