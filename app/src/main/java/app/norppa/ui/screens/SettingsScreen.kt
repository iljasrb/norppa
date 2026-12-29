package app.norppa.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Update
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.GraphicEq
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.BuildConfig
import app.norppa.R
import app.norppa.data.local.BlockedArtistEntity
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.components.Artwork
import app.norppa.ui.components.Haptic
import app.norppa.ui.components.PageHeader
import app.norppa.ui.components.countLabel
import app.norppa.ui.components.openExternal
import app.norppa.ui.components.rememberHaptics
import app.norppa.ui.theme.Dimens

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onScrobbling: () -> Unit,
    onPlayback: () -> Unit,
    onPlayer: () -> Unit,
    onLibrary: () -> Unit,
    onSignInAgain: (() -> Unit)? = null,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val scrobblingEnabled by viewModel.scrobblingEnabled.collectAsStateWithLifecycle()
    val scrobbleAccounts by viewModel.scrobbleAccounts.collectAsStateWithLifecycle()

    SettingsPage(title = "Settings", onBack = onBack) {
        if (onSignInAgain != null) {
            SettingsGroup("SoundCloud") {
                SettingLink("Sign in again", icon = Icons.AutoMirrored.Filled.Login, onClick = onSignInAgain)
            }
        }
        SettingsGroup {
            SettingLink("Playback", onPlayback, "Auto DJ, autoplay and casting", icon = Icons.Filled.Radio)
            SettingLink("Player", onPlayer, "Appearance, haptics, lyrics and comments", icon = Icons.Filled.GraphicEq)
            SettingLink("Library", onLibrary, "History, downloads and blocked artists", icon = Icons.Filled.History)
        }
        SettingsGroup("Services") {
            val connected = scrobbleAccounts.count { it.connected }
            SettingLink(
                title = "Scrobbling",
                icon = Icons.Filled.Podcasts,
                description = when {
                    !scrobblingEnabled -> "Off"
                    connected == 0 -> "Last.fm, Libre.fm or ListenBrainz"
                    else -> "${countLabel(connected, "service")} connected"
                },
                onClick = onScrobbling,
            )
        }
        LogExportSection(viewModel)
        AboutSection(viewModel)
    }
}

@Composable
internal fun PlaybackSettingsScreen(
    onBack: () -> Unit,
    onAutoDj: () -> Unit,
    viewModel: SettingsViewModel,
) {
    val stationMode by viewModel.stationMode.collectAsStateWithLifecycle()
    val continueAfterQueue by viewModel.continueAfterQueue.collectAsStateWithLifecycle()
    val castEnabled by viewModel.castEnabled.collectAsStateWithLifecycle()
    SettingsPage(title = "Playback", onBack = onBack) {
        SettingsGroup {
            val dj by viewModel.autoDj.collectAsStateWithLifecycle()
            SettingLink("Auto DJ (Beta)", onAutoDj, if (dj.enabled) "On" else "Off", icon = Icons.Filled.GraphicEq)
            SettingSwitch(
                title = "Autoplay similar tracks",
                icon = Icons.Filled.Radio,
                description = "When you pick a single track from search or a feed.",
                checked = stationMode,
                onCheckedChange = viewModel::setStationMode,
            )
            SettingSwitch(
                title = "Keep playing after the queue",
                icon = Icons.Filled.AllInclusive,
                checked = continueAfterQueue,
                onCheckedChange = viewModel::setContinueAfterQueue,
            )
            SettingSwitch(
                title = "Cast to nearby devices",
                icon = Icons.Filled.Cast,
                checked = castEnabled,
                onCheckedChange = viewModel::setCastEnabled,
            )
        }
    }
}

@Composable
internal fun PlayerSettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel,
) {
    val coverBackdrop by viewModel.coverBackdrop.collectAsStateWithLifecycle()
    val coverColour by viewModel.coverColour.collectAsStateWithLifecycle()
    val lyrics by viewModel.lyrics.collectAsStateWithLifecycle()
    val wordLyrics by viewModel.wordLyrics.collectAsStateWithLifecycle()
    val timedComments by viewModel.timedComments.collectAsStateWithLifecycle()
    val tracklists by viewModel.tracklists.collectAsStateWithLifecycle()
    SettingsPage(title = "Player", onBack = onBack) {
        SettingsGroup {
            val feedback by viewModel.haptics.collectAsStateWithLifecycle()
            SettingSwitch(
                title = "Haptic feedback",
                description = "Vary touch feedback by action on supported phones.",
                icon = Icons.Filled.Vibration,
                checked = feedback,
                onCheckedChange = viewModel::setHaptics,
            )
            SettingSwitch(
                title = "Colours from the cover",
                icon = Icons.Filled.Palette,
                checked = coverColour,
                onCheckedChange = viewModel::setCoverColour,
            )
            SettingSwitch(
                title = "Blurred cover in the background",
                icon = Icons.Filled.BlurOn,
                checked = coverBackdrop,
                onCheckedChange = viewModel::setCoverBackdrop,
            )
            SettingSwitch(
                title = "Lyrics",
                icon = Icons.Filled.Lyrics,
                description = "Looks up the artist and title on lrclib.net.",
                checked = lyrics,
                onCheckedChange = viewModel::setLyrics,
            )
            SettingSwitch(
                title = "Lyrics word by word",
                icon = Icons.Filled.Mic,
                description = "Where there are any. Also sends the album and length, to betterlyrics.org.",
                checked = wordLyrics,
                onCheckedChange = viewModel::setWordLyrics,
                enabled = lyrics,
            )
            SettingSwitch(
                title = "Comments while playing",
                icon = Icons.AutoMirrored.Filled.Comment,
                checked = timedComments,
                onCheckedChange = viewModel::setTimedComments,
            )
            SettingSwitch(
                title = "Tracklists in mixes",
                icon = Icons.Filled.FormatListNumbered,
                description = "Shows which track of a mix is playing.",
                checked = tracklists,
                onCheckedChange = viewModel::setTracklists,
            )
        }
    }
}

@Composable
internal fun LibrarySettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel,
) {
    val deviceRecents by viewModel.deviceRecents.collectAsStateWithLifecycle()
    val separateDownloads by viewModel.separateDownloads.collectAsStateWithLifecycle()
    val blocked by viewModel.blockedArtists.collectAsStateWithLifecycle()
    var showBlocked by rememberSaveable { mutableStateOf(false) }
    if (showBlocked) BlockedArtistsDialog(blocked, viewModel::unblock) { showBlocked = false }
    SettingsPage(title = "Library", onBack = onBack) {
        SettingsGroup {
            SettingSwitch(
                title = "History from this device only",
                icon = Icons.Filled.History,
                description = "Turn off to load SoundCloud history and report new plays while signed in.",
                checked = deviceRecents,
                onCheckedChange = viewModel::setDeviceRecents,
            )
            if (viewModel.hasAccounts) {
                SettingSwitch(
                    title = "Separate downloads for each account",
                    icon = Icons.Filled.Download,
                    checked = separateDownloads,
                    onCheckedChange = viewModel::setSeparateDownloads,
                )
            }
            if (blocked.isNotEmpty()) {
                SettingLink(
                    title = "Blocked artists",
                    icon = Icons.Filled.Block,
                    description = blocked.size.toString(),
                    onClick = { showBlocked = true },
                )
            }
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
                modifier = Modifier.padding(horizontal = Dimens.screenPadding).semantics { heading() },
            )
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(content = content)
        }
    }
}

@Composable
private fun SettingIcon(icon: ImageVector) {
    Box(
        Modifier.size(40.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
internal fun SettingLink(
    title: String,
    onClick: () -> Unit,
    description: String? = null,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = Dimens.screenPadding, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { SettingIcon(it) }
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
    var choosing by rememberSaveable { mutableStateOf(false) }
    val summary = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        uri?.let { viewModel.exportLogs(resolver, it, detailed = false) }
    }
    val detailed = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        uri?.let { viewModel.exportLogs(resolver, it, detailed = true) }
    }
    if (choosing) {
        var includeDetails by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text("Export logs") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("The summary contains only diagnostic event counts and status codes.")
                    SettingSwitch(
                        title = "Include personal data",
                        description = "Adds detailed logs with track titles, artists, listening times and request paths that may contain account IDs.",
                        checked = includeDetails,
                        onCheckedChange = { includeDetails = it },
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    choosing = false
                    if (includeDetails) detailed.launch("norppa-detailed-logs.txt")
                    else summary.launch("norppa-summary.txt")
                }) { Text(if (includeDetails) "Export detailed logs" else "Export summary") }
            },
            dismissButton = { TextButton(onClick = { choosing = false }) { Text("Cancel") } },
        )
    }
    SettingsGroup("Help") {
        SettingLink(
            title = "Export logs",
            icon = Icons.Filled.BugReport,
            description = "Save a diagnostic summary or choose to include personal data.",
            enabled = !exportState.saving,
            onClick = { choosing = true },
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
private fun AboutSection(viewModel: SettingsViewModel) {
    val newer by viewModel.newer.collectAsStateWithLifecycle()
    val updateCheck by viewModel.updateCheck.collectAsStateWithLifecycle()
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
                        if (BuildConfig.DEBUG) append(", Debug build ").append(BuildConfig.VERSION_CODE)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        newer?.takeIf { updateCheck }?.let { release ->
            SettingLink(
                "Version ${release.version} is out",
                icon = Icons.Filled.NewReleases,
                onClick = { open(release.html_url) },
            )
        }
        SettingSwitch(
            title = "Look for new versions",
            icon = Icons.Filled.Update,
            description = "Asks GitHub when you open Settings.",
            checked = updateCheck,
            onCheckedChange = viewModel::setUpdateCheck,
        )
        SettingLink("Source code", icon = Icons.Filled.Code, onClick = { open(repo) })
        SettingLink("Licenses", icon = Icons.Filled.Description, onClick = { showLicences = true })
    }
}

@Composable
private fun BlockedArtistsDialog(artists: List<BlockedArtistEntity>, onUnblock: (Long) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Blocked artists") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (artists.isEmpty()) Text("Nobody is blocked.")
                artists.forEach { artist ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Artwork(artist.avatarUrl, 40.dp, radius = 20.dp, icon = Icons.Filled.Person)
                        Text(artist.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        TextButton(onClick = { onUnblock(artist.id) }) { Text("Unblock") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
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

@Composable
internal fun SettingSwitch(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    description: String? = null,
    enabled: Boolean = true,
    icon: ImageVector? = null,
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
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { SettingIcon(it) }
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
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}
