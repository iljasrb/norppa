package app.norppa.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.ui.components.formatCount
import app.norppa.ui.theme.Dimens

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val stationMode by viewModel.stationMode.collectAsStateWithLifecycle()
    val continueAfterQueue by viewModel.continueAfterQueue.collectAsStateWithLifecycle()
    val deviceRecents by viewModel.deviceRecents.collectAsStateWithLifecycle()
    val quota by viewModel.streamQuota.collectAsStateWithLifecycle()
    val usage by viewModel.streamUsage.collectAsStateWithLifecycle()

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text(
                "Settings",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(start = 4.dp),
            )
        }

        Spacer(Modifier.height(8.dp))
        Text(
            "HOME",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = Dimens.screenPadding, top = 8.dp, bottom = 4.dp),
        )

        Text(
            "PLAYBACK",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = Dimens.screenPadding, top = 16.dp, bottom = 4.dp),
        )

        SettingSwitch(
            title = "Taps start a station",
            description = "A track tapped in a shelf, search or the feed is followed by SoundCloud's " +
                "similar sounds. Off: the whole visible list is queued instead, in its own order.",
            checked = stationMode,
            onCheckedChange = viewModel::setStationMode,
        )
        SettingSwitch(
            title = "Recently played from this device",
            description = "Off: the history SoundCloud keeps for your account. On: this phone's own " +
                "history, which also works offline and while signed out.",
            checked = deviceRecents,
            onCheckedChange = viewModel::setDeviceRecents,
        )
        SettingSwitch(
            title = "Keep playing after a playlist",
            description = "When a playlist, a mix or your liked tracks run out, continue with similar " +
                "sounds of the last track instead of stopping.",
            checked = continueAfterQueue,
            onCheckedChange = viewModel::setContinueAfterQueue,
        )

        // SoundCloud allows 1,500 stream lookups per 24 h for a client id. Showing what is left beats
        // finding out through a 429.
        Text(
            "STREAM QUOTA",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = Dimens.screenPadding, top = 16.dp, bottom = 4.dp),
        )
        Column(Modifier.padding(horizontal = Dimens.screenPadding, vertical = 4.dp)) {
            Text(
                quota?.let { "${formatCount(it.remaining.toLong())} of ${formatCount(it.limit.toLong())} lookups left" }
                    ?: "${usage.lookups} lookups · ${usage.cacheHits} answered from cache",
                style = MaterialTheme.typography.bodyLarge,
                color = if (quota?.remaining == 0) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                quota?.let { "Resets at ${resetClock(it.resetEpochSeconds)}" }
                    ?: "This session. Stream URLs are reused while SoundCloud keeps accepting them.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** The quota window resets at an epoch second; show it as a wall clock time. */
private fun resetClock(epochSeconds: Long): String = runCatching {
    java.time.format.DateTimeFormatter.ofPattern("HH:mm")
        .format(java.time.Instant.ofEpochSecond(epochSeconds).atZone(java.time.ZoneId.systemDefault()))
}.getOrDefault("soon")

@Composable
private fun SettingSwitch(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = Dimens.screenPadding, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Spacer(Modifier.width(16.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
