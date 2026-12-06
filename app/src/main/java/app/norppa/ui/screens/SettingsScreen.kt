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
import androidx.compose.material.icons.filled.ChevronRight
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
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import app.norppa.BuildConfig
import app.norppa.R

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onScrobbling: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val stationMode by viewModel.stationMode.collectAsStateWithLifecycle()
    val continueAfterQueue by viewModel.continueAfterQueue.collectAsStateWithLifecycle()
    val deviceRecents by viewModel.deviceRecents.collectAsStateWithLifecycle()

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState()),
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
            "PLAYBACK",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = Dimens.screenPadding, top = 16.dp, bottom = 4.dp),
        )

        SettingSwitch(
            title = "Start a station from a single track",
            description = "Play similar tracks after a search result or a single track.",
            checked = stationMode,
            onCheckedChange = viewModel::setStationMode,
        )
        SettingSwitch(
            title = "Start a station after the playlist ends",
            description = "When the playlist reaches the end, populate the queue with recommended tracks.",
            checked = continueAfterQueue,
            onCheckedChange = viewModel::setContinueAfterQueue,
        )
        SettingSwitch(
            title = "Local history for “Recently Played”",
            description = "Disable to use server-sided history.",
            checked = deviceRecents,
            onCheckedChange = viewModel::setDeviceRecents,
        )

        Spacer(Modifier.height(8.dp))
        ScrobbleSection(viewModel, onOpenScrobbling = onScrobbling)

        AdvancedSection(viewModel)

        // Debug builds only: what is left of the request budget is a development aid, and a
        // release should not advertise it. BuildConfig.DEBUG is a constant there, so R8 drops this
        // branch, the section and what it pulls in.
        if (BuildConfig.DEBUG) StreamQuotaSection(viewModel)

        AboutSection()
    }
}

/**
 * Housekeeping for what smart scrobbling learned from the catalogue.
 *
 * A verdict is cached for ninety days and a miss for a week, which is the right trade for an answer
 * that was right and the wrong one for an answer that was not: a reading can outlive the version of
 * the code that produced it, and there has to be a way to say "ask again". It is a cache of what a
 * public service said, so clearing it costs request time and nothing else; the listener's own
 * corrections are not a cache and are left alone.
 */
@Composable
private fun AdvancedSection(viewModel: SettingsViewModel) {
    val cleared by viewModel.cleared.collectAsStateWithLifecycle()
    var confirming by remember { mutableStateOf(false) }

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Clear smart scrobble cache?") },
            text = {
                Text(
                    "Forgets every title and artist the catalogue answered for, and every spelling it " +
                        "taught, so the next play asks again. Corrections you typed in the player are kept.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = false
                        viewModel.clearSmartScrobbleCache()
                    },
                ) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
        )
    }

    Text(
        "ADVANCED",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = Dimens.screenPadding, top = 24.dp, bottom = 4.dp),
    )
    Column(
        Modifier
            .fillMaxWidth()
            .clickable { confirming = true }
            .padding(horizontal = Dimens.screenPadding, vertical = 12.dp),
    ) {
        Text("Clear smart scrobble cache", style = MaterialTheme.typography.bodyLarge)
        Text(
            if (cleared > 0) {
                "Cleared — the next play asks the catalogue again."
            } else {
                "Forget what MusicBrainz said about your titles and artists, so the next play asks again."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

/**
 * SoundCloud allows 1,500 stream lookups per 24 h for a client id, so a debug build shows what is
 * left of it instead of finding out through a 429.
 */
@Composable
private fun StreamQuotaSection(viewModel: SettingsViewModel) {
    val quota by viewModel.streamQuota.collectAsStateWithLifecycle()
    val usage by viewModel.streamUsage.collectAsStateWithLifecycle()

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

@Composable
private fun AboutSection() {
    val context = LocalContext.current
    var showLicences by remember { mutableStateOf(false) }
    val repo = "https://github.com/iljasrb/norppa"
    var unbrowsable by remember { mutableStateOf<String?>(null) }
    fun open(url: String) {
        // A phone without a browser should still get the address instead of a dead tap.
        val launched = runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.isSuccess
        if (!launched) unbrowsable = url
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

    Text(
        "ABOUT",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = Dimens.screenPadding, top = 24.dp, bottom = 4.dp),
    )
    Row(
        Modifier.padding(horizontal = Dimens.screenPadding, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painterResource(R.drawable.ic_norppa_logo),
            contentDescription = null,
            modifier = Modifier.size(48.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column {
            Text("norppa", style = MaterialTheme.typography.titleMedium)
            Text(
                buildString {
                    append("Version ").append(BuildConfig.VERSION_NAME)
                    append(" (").append(BuildConfig.VERSION_CODE).append(")")
                    if (BuildConfig.DEBUG) append(" · debug")
                    append(" · MIT")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Unofficial client, not affiliated with SoundCloud.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    AboutLinkRow("Contributors") { open("$repo/graphs/contributors") }
    AboutLinkRow("Source code") { open(repo) }
    AboutLinkRow("Licenses") { showLicences = true }
    Spacer(Modifier.height(24.dp))
}

@Composable
private fun AboutLinkRow(label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = Dimens.screenPadding, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Icon(
            Icons.Filled.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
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
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}
