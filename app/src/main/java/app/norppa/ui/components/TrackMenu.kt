package app.norppa.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.norppa.data.model.Track
import app.norppa.ui.theme.Dimens

/**
 * What a long press on a track offers, for whichever list drew the row.
 *
 * Every list in the app draws its tracks with [TrackRow] or [TrackTableRow], and none of them can answer
 * this themselves: a row knows a track, not the queue it could join or the library it could be filed in.
 * The host that can is the app's own root, so the action is read from here instead of being threaded
 * through every screen — the same arrangement as [app.norppa.ui.LocalAppActions].
 */
val LocalTrackMenu = staticCompositionLocalOf<(Track) -> Unit> { {} }

/**
 * The actions a long press on a track offers: what to do with it *next*, and where to go from it.
 *
 * Play next and add to queue are the two that are not reachable from a list otherwise — playing a row
 * starts it and replaces whatever was playing. Start station seeds an endless station from the track,
 * the same recommender a station-mode tap uses, but asked for directly. Like, repost, download and
 * share used to live only in the player; they are here because a long press on any list is where a
 * listener looks for them, and each is null when it does not apply (guest, no permalink). The rest are
 * here because a long press is where a listener looks for them: adding to a playlist, or opening the
 * act behind the upload.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackMenuSheet(
    track: Track,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onPlayNow: () -> Unit,
    onStartStation: () -> Unit,
    onAddToPlaylist: (() -> Unit)?,
    onOpenArtist: (() -> Unit)?,
    /** Write actions, null when they do not apply (guest, no permalink, nothing to remove). */
    onLike: (() -> Unit)? = null,
    liked: Boolean = false,
    onRepost: (() -> Unit)? = null,
    reposted: Boolean = false,
    onDownload: (() -> Unit)? = null,
    downloaded: Boolean = false,
    onShare: (() -> Unit)? = null,
    onBlock: (() -> Unit)? = null,
    blocked: Boolean = false,
    onDismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            Row(
                Modifier.padding(start = Dimens.screenPadding, end = Dimens.screenPadding, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Artwork(track.artworkBig ?: track.artwork_url, 52.dp, radius = 14.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        track.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                    track.artist.takeIf { it.isNotBlank() }?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            MenuAction(Icons.AutoMirrored.Filled.PlaylistPlay, "Play next", onPlayNext)
            MenuAction(Icons.AutoMirrored.Filled.QueueMusic, "Add to queue", onAddToQueue)
            MenuAction(Icons.Filled.PlayArrow, "Play now", onPlayNow)
            MenuAction(Icons.Filled.Radio, "Start station", onStartStation)
            onLike?.let {
                MenuAction(
                    if (liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    if (liked) "Remove like" else "Like",
                    it,
                )
            }
            onRepost?.let {
                MenuAction(
                    Icons.Filled.Repeat,
                    if (reposted) "Remove repost" else "Repost",
                    it,
                )
            }
            onDownload?.let {
                MenuAction(
                    Icons.Filled.Download,
                    if (downloaded) "Remove offline download" else "Save offline",
                    it,
                )
            }
            onShare?.let { MenuAction(Icons.Filled.Share, "Share track", it) }
            onAddToPlaylist?.let {
                MenuAction(Icons.AutoMirrored.Filled.PlaylistAdd, "Add to playlist", it)
            }
            onOpenArtist?.let { MenuAction(Icons.Filled.Person, "Go to artist", it) }
            onBlock?.let {
                MenuAction(Icons.Filled.Block, if (blocked) "Allow this artist again" else "Don’t play this artist", it)
            }
        }
    }
}

/** One line of the sheet: the icon, the words, and the whole row is the button. */
@Composable
private fun MenuAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = Dimens.screenPadding, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}
