package app.norppa.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.BuildConfig
import app.norppa.R
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.components.Haptic
import app.norppa.ui.components.PageHeader
import app.norppa.ui.components.countLabel
import app.norppa.ui.components.formatCount
import app.norppa.ui.components.openExternal
import app.norppa.ui.components.rememberHaptics
import app.norppa.ui.theme.Dimens

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onScrobbling: () -> Unit,
    onSignInAgain: (() -> Unit)? = null,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val stationMode by viewModel.stationMode.collectAsStateWithLifecycle()
    val continueAfterQueue by viewModel.continueAfterQueue.collectAsStateWithLifecycle()
    val deviceRecents by viewModel.deviceRecents.collectAsStateWithLifecycle()
    val castEnabled by viewModel.castEnabled.collectAsStateWithLifecycle()
    val coverBackdrop by viewModel.coverBackdrop.collectAsStateWithLifecycle()
    val scrobblingEnabled by viewModel.scrobblingEnabled.collectAsStateWithLifecycle()
    val scrobbleAccounts by viewModel.scrobbleAccounts.collectAsStateWithLifecycle()

    SettingsPage(title = "Settings", onBack = onBack) {
        if (onSignInAgain != null) {
            SettingsGroup("SoundCloud") {
                TextButton(onClick = onSignInAgain) { Text("Sign in again") }
            }
        }
        SettingsGroup("Playback") {
            SettingSwitch(
                title = "Autoplay similar tracks",
                description = "When you pick a single track from search or a feed.",
                checked = stationMode,
                onCheckedChange = viewModel::setStationMode,
            )
            SettingSwitch(
                title = "Keep playing after the queue",
                description = "Continue with similar tracks.",
                checked = continueAfterQueue,
                onCheckedChange = viewModel::setContinueAfterQueue,
            )
            SettingSwitch(
                title = "Cast to nearby devices",
                description = "Chromecast, FreeCast, DLNA and Sonos on this network.",
                checked = castEnabled,
                onCheckedChange = viewModel::setCastEnabled,
            )
            SettingSwitch(
                title = "History from this device only",
                description = "Leave out what you played elsewhere on SoundCloud.",
                checked = deviceRecents,
                onCheckedChange = viewModel::setDeviceRecents,
            )
            SettingSwitch(
                title = "Blurred cover behind the player",
                checked = coverBackdrop,
                onCheckedChange = viewModel::setCoverBackdrop,
            )
        }

        SettingsGroup("Services") {
            val connected = scrobbleAccounts.count { it.connected }
            SettingLink(
                title = "Scrobbling",
                description = when {
                    !scrobblingEnabled -> "Off"
                    connected == 0 -> "Last.fm, Libre.fm or ListenBrainz"
                    else -> "${countLabel(connected, "service")} connected"
                },
                onClick = onScrobbling,
            )
        }
        LogExportSection(viewModel)
        AboutSection()

        if (BuildConfig.DEBUG) {
            SettingsGroup("Stream quota") { StreamQuotaSection(viewModel) }
        }
    }
}

@Composable
internal fun SettingsPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val bottomInset = LocalBottomInset.current
    Column(
        Modifier.fillMaxSize().statusBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PageHeader(title, onBack, Modifier.widthIn(max = 640.dp))
        Column(
            Modifier.widthIn(max = 640.dp).fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = Dimens.screenPadding, end = Dimens.screenPadding, top = 8.dp, bottom = bottomInset + 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            content = content,
        )
    }
}

@Composable
internal fun SettingsGroup(
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title != null) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 4.dp).semantics { heading() },
            )
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(content = content)
        }
    }
}

@Composable
internal fun SettingLink(
    title: String,
    onClick: () -> Unit,
    description: String? = null,
    enabled: Boolean = true,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = Dimens.screenPadding, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (description != null) {
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LogExportSection(viewModel: SettingsViewModel) {
    val resolver = LocalContext.current.contentResolver
    val exportState by viewModel.logExport.collectAsStateWithLifecycle()
    val createFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        uri?.let { viewModel.exportLogs(resolver, it) }
    }
    SettingsGroup("Help") {
        SettingLink(
            title = "Export logs",
            description = "One text file for a bug report. It lists the tracks you scrobbled.",
            enabled = !exportState.saving,
            onClick = { createFile.launch("norppa-logs.txt") },
        )
        val status = if (exportState.saving) "Saving…" else exportState.message
        if (status != null) {
            Text(
                status,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Dimens.screenPadding, vertical = 10.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

@Composable
private fun StreamQuotaSection(viewModel: SettingsViewModel) {
    val quota by viewModel.streamQuota.collectAsStateWithLifecycle()
    val usage by viewModel.streamUsage.collectAsStateWithLifecycle()

    Column(Modifier.padding(horizontal = Dimens.screenPadding, vertical = 12.dp)) {
        Text("SoundCloud stream requests", style = MaterialTheme.typography.bodyLarge)
        Text(
            quota?.let {
                "${formatCount(it.remaining.toLong())} of ${formatCount(it.limit.toLong())} left. Resets at ${resetClock(it.resetEpochSeconds)}."
            } ?: "${usage.lookups} requests this session. Reused ${usage.cacheHits} stream links.",
            style = MaterialTheme.typography.bodySmall,
            color = if (quota?.remaining == 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
private fun AboutSection() {
    val context = LocalContext.current
    var showLicences by remember { mutableStateOf(false) }
    val repo = "https://github.com/iljasrb/norppa"
    var unbrowsable by remember { mutableStateOf<String?>(null) }
    fun open(url: String) {
        // A phone without a browser should still get the address instead of a dead tap.
        if (!openExternal(context, url)) unbrowsable = url
    }

    unbrowsable?.let { url ->
        AlertDialog(
            onDismissRequest = { unbrowsable = null },
            title = { Text("No browser on this phone") },
            text = { Text(url, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = { TextButton(onClick = { unbrowsable = null }) { Text("Close") } },
        )
    }

    if (showLicences) {
        AlertDialog(
            onDismissRequest = { showLicences = false },
            title = { Text("Licenses") },
            text = {
                Column {
                    AboutLicenceRow("norppa", "MIT")
                    AboutLicenceRow("Android Jetpack, Compose, Media3, Room", "Apache 2.0")
                    AboutLicenceRow("Hilt, Dagger", "Apache 2.0")
                    AboutLicenceRow("Retrofit, OkHttp, Coil", "Apache 2.0")
                    AboutLicenceRow("Kotlin, kotlinx.coroutines, kotlinx.serialization", "Apache 2.0")
                }
            },
            confirmButton = { TextButton(onClick = { showLicences = false }) { Text("Close") } },
        )
    }

    SettingsGroup("About") {
        Row(
            Modifier.padding(horizontal = Dimens.screenPadding, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painterResource(R.drawable.ic_norppa_logo),
                contentDescription = null,
                modifier = Modifier.size(48.dp),
            )
            Column {
                Text("norppa", style = MaterialTheme.typography.titleMedium)
                Text(
                    buildString {
                        append("Version ").append(BuildConfig.VERSION_NAME)
                        if (BuildConfig.DEBUG) append(" · Debug build ").append(BuildConfig.VERSION_CODE)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        SettingLink("Source code", onClick = { open(repo) })
        SettingLink("Contributors", onClick = { open("$repo/graphs/contributors") })
        SettingLink("Licenses", onClick = { showLicences = true })
    }
}

@Composable
private fun AboutLicenceRow(name: String, licence: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(name, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Text(
            licence,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The quota window resets at an epoch second; show it as a wall clock time. */
private fun resetClock(epochSeconds: Long): String = runCatching {
    java.time.format.DateTimeFormatter.ofPattern("HH:mm")
        .format(java.time.Instant.ofEpochSecond(epochSeconds).atZone(java.time.ZoneId.systemDefault()))
}.getOrDefault("soon")

@Composable
internal fun SettingSwitch(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    description: String? = null,
    enabled: Boolean = true,
) {
    val haptics = rememberHaptics()
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch) { on ->
                haptics(if (on) Haptic.ON else Haptic.OFF)
                onCheckedChange(on)
            }
            .padding(horizontal = Dimens.screenPadding, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            description?.let { hint ->
                Text(
                    hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Spacer(Modifier.width(16.dp))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}
