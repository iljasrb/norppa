package app.norppa.ui.screens

import app.norppa.ui.components.BusyIndicator
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Block
import app.norppa.data.at
import app.norppa.data.repo.at
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButtonShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.norppa.data.model.Comment
import app.norppa.data.model.Track
import app.norppa.data.repo.ExportProgress
import app.norppa.playback.DownloadStatus
import app.norppa.ui.components.AppMenu
import app.norppa.ui.components.Haptic
import app.norppa.ui.components.collectIsHeldAsState
import app.norppa.ui.components.neighbours
import app.norppa.ui.components.rememberHaptics
import app.norppa.ui.theme.Motion

/** What can be done with a track besides playing it; null where it does not apply. */
internal class TrackOptions(
    val onStartStation: () -> Unit,
    val onOpenArtist: (() -> Unit)?,
    val reposted: Boolean,
    val repostBusy: Boolean,
    val onRepost: (() -> Unit)?,
    val onRepostWithCaption: (() -> Unit)?,
    val onShare: (() -> Unit)?,
    /** What is left on the sleep timer, or null when it is off. */
    val sleep: String?,
    val onSleep: () -> Unit,
    val blocked: Boolean,
    val onBlock: (() -> Unit)?,
)

/** What the player can do that has no button of its own. */
@Composable
private fun TrackOptionsMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    options: TrackOptions,
    /** Null while Track info has its own button. */
    onDetails: (() -> Unit)?,
    onAdd: (() -> Unit)?,
) {
    @Composable
    fun Option(text: String, icon: ImageVector, enabled: Boolean = true, action: () -> Unit) = DropdownMenuItem(
        text = { Text(text) },
        leadingIcon = { Icon(icon, contentDescription = null) },
        enabled = enabled,
        onClick = {
            onDismiss()
            action()
        },
    )
    AppMenu(expanded = expanded, onDismiss = onDismiss) {
        options.onShare?.let { Option("Share", Icons.Filled.Share, action = it) }
        options.onRepost?.let {
            Option(if (options.reposted) "Remove repost" else "Repost", Icons.Filled.Repeat, !options.repostBusy, it)
        }
        options.onRepostWithCaption?.let {
            Option("Repost with a caption…", Icons.Filled.EditNote, !options.repostBusy, it)
        }
        Option(options.sleep?.let { "Sleep timer: $it" } ?: "Sleep timer", Icons.Filled.Bedtime, action = options.onSleep)
        Option("Start station", Icons.Filled.Radio, action = options.onStartStation)
        options.onBlock?.let {
            Option(if (options.blocked) "Allow this artist again" else "Don’t play this artist", Icons.Filled.Block, action = it)
        }
        onAdd?.let { Option("Add to playlist", Icons.AutoMirrored.Filled.PlaylistAdd, action = it) }
        onDetails?.let { Option("Track info", Icons.Filled.Info, action = it) }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TrackActions(
    modifier: Modifier,
    track: Track,
    shuffle: Boolean,
    onShuffle: () -> Unit,
    repeatAll: Boolean,
    onRepeat: () -> Unit,
    /** Null hides the action — the guest gate: this write needs an account. */
    onAddToPlaylist: (() -> Unit)?,
    onComments: () -> Unit,
    commentCount: Long,
    download: DownloadStatus?,
    pendingDownload: Boolean,
    export: ExportProgress?,
    canExport: Boolean,
    onDownload: () -> Unit,
    onRemoveDownload: () -> Unit,
    onExportOriginal: () -> Unit,
    onDetails: () -> Unit,
    onReview: (() -> Unit)?,
    options: TrackOptions,
) {
    val downloading = pendingDownload || download?.isActive == true
    val cached = download?.isComplete == true
    var downloadMenu by remember(track.id) { mutableStateOf(false) }
    var moreMenu by remember(track.id) { mutableStateOf(false) }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        // On a narrow screen Track info moves into the menu.
        val roomy = maxWidth >= ActionHeight * (if (onAddToPlaylist != null) 7 else 6)
        val showInfo = roomy && onReview == null
        val moveAdd = !roomy && onReview != null
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        ) {
            ActionButton(
                label = "Shuffle",
                onClick = onShuffle,
                shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
                selected = shuffle,
                toggles = true,
                haptic = if (shuffle) Haptic.OFF else Haptic.SHUFFLE,
            ) {
                Icon(Icons.Filled.Shuffle, contentDescription = null, modifier = Modifier.size(20.dp))
            }

            ActionButton(
                label = "Repeat",
                onClick = onRepeat,
                selected = repeatAll,
                toggles = true,
                haptic = if (repeatAll) Haptic.OFF else Haptic.REPEAT,
            ) {
                Icon(Icons.Filled.Repeat, contentDescription = null, modifier = Modifier.size(20.dp))
            }

            ActionButton(
                label = if (commentCount > 0) "Comments, $commentCount" else "Comments",
                onClick = onComments,
            ) {
                Icon(Icons.AutoMirrored.Filled.Comment, contentDescription = null, modifier = Modifier.size(20.dp))
            }

            ActionButton(
                label = when {
                    export != null -> "Exporting original file"
                    downloading -> "Downloading, manage download"
                    cached -> "Saved offline, manage download"
                    canExport -> "Free download"
                    track.requiresOnlineLicense -> "Offline playback unavailable for licensed tracks"
                    else -> "Download"
                },
                onClick = {
                    if (canExport || cached || downloading) downloadMenu = true else onDownload()
                },
                selected = cached || downloading,
                enabled = export == null && (cached || downloading || canExport || !track.requiresOnlineLicense),
                menu = {
                    AppMenu(expanded = downloadMenu, onDismiss = { downloadMenu = false }) {
                        when {
                            downloading -> DropdownMenuItem(
                                text = { Text("Cancel download") },
                                onClick = {
                                    downloadMenu = false
                                    onRemoveDownload()
                                },
                            )
                            cached -> DropdownMenuItem(
                                text = { Text("Remove offline download") },
                                onClick = {
                                    downloadMenu = false
                                    onRemoveDownload()
                                },
                            )
                            !track.requiresOnlineLicense -> DropdownMenuItem(
                                text = { Text("Save for offline playback") },
                                onClick = {
                                    downloadMenu = false
                                    onDownload()
                                },
                            )
                        }
                        if (canExport) {
                            DropdownMenuItem(
                                text = { Text("Export original file") },
                                onClick = {
                                    downloadMenu = false
                                    onExportOriginal()
                                },
                            )
                        }
                    }
                },
            ) {
                when {
                    export != null -> ProgressWithPercent(export.fraction)
                    pendingDownload -> BusyIndicator(20.dp)
                    downloading -> ProgressWithPercent(download?.progress ?: 0f)
                    cached -> Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(20.dp))
                    canExport -> FreeDownloadIcon()
                    else -> Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(20.dp))
                }
            }

            onAddToPlaylist?.takeUnless { moveAdd }?.let { addToPlaylist ->
                ActionButton(label = "Add to playlist", onClick = addToPlaylist) {
                    Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null, modifier = Modifier.size(20.dp))
                }
            }

            if (onReview != null) {
                ActionButton(
                    label = "Check artist or title",
                    onClick = onReview,
                    selected = true,
                    widthShare = 1.25f,
                ) {
                    Icon(Icons.Filled.Warning, contentDescription = null, modifier = Modifier.size(26.dp))
                }
            } else if (showInfo) {
                ActionButton(label = "Track info", onClick = onDetails) {
                    Icon(Icons.Filled.Info, contentDescription = null, modifier = Modifier.size(20.dp))
                }
            }

            ActionButton(
                label = if (options.sleep != null) "More, sleep timer on" else "More",
                onClick = { moreMenu = true },
                selected = options.sleep != null,
                shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                menu = {
                    TrackOptionsMenu(
                        moreMenu, { moreMenu = false }, options,
                        onDetails.takeUnless { showInfo }, onAddToPlaylist.takeIf { moveAdd },
                    )
                },
            ) {
                if (options.repostBusy) {
                    BusyIndicator(20.dp)
                } else {
                    Icon(
                        if (options.sleep != null) Icons.Filled.Bedtime else Icons.Filled.MoreVert,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

private val ActionHeight = 48.dp

@Composable
internal fun RepostCaptionDialog(
    track: Track,
    draft: String,
    onDraft: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Repost with a caption") },
        text = {
            Column {
                Text(
                    track.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = draft,
                    onValueChange = { onDraft(it.take(140)) },
                    placeholder = { Text("Say something about it") },
                    supportingText = { Text("${draft.length}/140") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text("Repost") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

/**
 * One part of the joined group under the transport. It widens under the finger at its neighbours'
 * expense and rounds off while [selected]. [toggles] is for one that is on or off, rather than one
 * that opens something; [menu] is what it opens, if that hangs from the button.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RowScope.ActionButton(
    label: String,
    onClick: () -> Unit,
    shapes: ToggleButtonShapes = ButtonGroupDefaults.connectedMiddleButtonShapes(),
    selected: Boolean = false,
    toggles: Boolean = false,
    widthShare: Float = 1f,
    haptic: Haptic = Haptic.PRESS,
    enabled: Boolean = true,
    menu: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val haptics = rememberHaptics()
    val interaction = remember { MutableInteractionSource() }
    val held by interaction.collectIsHeldAsState()
    val share by animateFloatAsState(if (held) 1.35f else widthShare, Motion.fastSpatial(), label = "Action width")
    Box(Modifier.weight(share)) {
        FilledTonalIconToggleButton(
            checked = selected,
            onCheckedChange = {
                haptics(haptic)
                onClick()
            },
            shapes = IconToggleButtonShapes(shapes.shape, shapes.pressedShape, shapes.checkedShape),
            modifier = Modifier.fillMaxWidth().height(ActionHeight).semantics {
                contentDescription = label
                if (!toggles) role = Role.Button
            },
            enabled = enabled,
            colors = IconButtonDefaults.filledTonalIconToggleButtonColors(
                containerColor = QuietContainer,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ),
            interactionSource = interaction,
            content = content,
        )
        menu()
    }
}

/** The artist gives the original file away, which is more than saving the track for offline. */
@Composable
private fun FreeDownloadIcon() {
    val colour = MaterialTheme.colorScheme.primary
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Filled.Download, contentDescription = null, tint = colour, modifier = Modifier.size(20.dp))
        Text(
            "FREE",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 10.sp),
            fontWeight = FontWeight.Bold,
            color = colour,
        )
    }
}

/** A download ring with the percentage inside it, in the space a 20dp glyph would take. */
@Composable
private fun ProgressWithPercent(fraction: Float) {
    Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(
            progress = { fraction },
            modifier = Modifier.size(24.dp),
            strokeWidth = 2.5.dp,
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        )
        Text(
            "${(fraction * 100).toInt()}",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
            color = MaterialTheme.colorScheme.primary,
        )
    }
}
