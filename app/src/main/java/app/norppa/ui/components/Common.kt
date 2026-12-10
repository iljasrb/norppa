package app.norppa.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.model.User
import app.norppa.ui.theme.Dimens
import coil.compose.AsyncImage
import java.util.Locale

@Composable
fun Artwork(
    url: String?,
    size: Dp,
    modifier: Modifier = Modifier,
    radius: Dp = Dimens.thumbnailRadius,
    icon: ImageVector = Icons.Filled.Album,
) {
    val pixels = with(LocalDensity.current) { size.toPx().toInt() }
    val model = app.norppa.data.model.ArtworkUrls.at(url, pixels)
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(radius))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        if (url.isNullOrBlank()) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(size * 0.4f),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            AsyncImage(
                model = model,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
fun PlayingIndicator(playing: Boolean, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.primary) {
    val transition = if (playing) rememberInfiniteTransition(label = "Playing indicator") else null
    Row(
        modifier = modifier.height(14.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        repeat(3) { index ->
            val animated = transition?.animateFloat(
                initialValue = 0.25f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 420 + index * 130, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "bar$index",
            )
            Box(
                Modifier
                    .width(3.dp)
                    .height(14.dp)
                    .graphicsLayer {
                        scaleY = animated?.value ?: 0.35f
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
                    }
                    .background(tint, RoundedCornerShape(1.dp))
            )
        }
    }
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.screenPadding, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** A section label in a details sheet: small, tinted, and the only thing that names a group. */
@Composable
fun DetailSection(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 16.dp, bottom = 2.dp),
    )
}

/**
 * One row of a details table: what is being described on the left, what it is on the right, in the
 * sheet's monospaced value face. Values are never truncated — this panel is meant to be read.
 */
@Composable
fun DetailRow(label: String, value: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.42f),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            textAlign = TextAlign.End,
            modifier = Modifier.weight(0.58f),
        )
    }
}

/** A dense, tappable track row: artwork, two lines of text, and one or two trailing actions. */
@Composable
fun TrackRow(
    track: Track,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
    trailing: @Composable (() -> Unit)? = null,
) {
    // A list knows a track, not what the app can do with it: the menu is asked for from the host.
    val openMenu = LocalTrackMenu.current
    Row(
        modifier
            .fillMaxWidth()
            .height(Dimens.listRowHeight)
            .combinedClickable(onClick = onClick, onLongClick = { openMenu(track) })
            .padding(horizontal = Dimens.screenPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Artwork(track.artwork_url, Dimens.thumbnail)
            this@Row.AnimatedVisibility(visible = isCurrent, enter = fadeIn(tween(160)), exit = fadeOut(tween(120))) {
                Box(
                    Modifier
                        .size(Dimens.thumbnail)
                        .clip(RoundedCornerShape(Dimens.thumbnailRadius))
                        .background(Color.Black.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center,
                ) {
                    PlayingIndicator(isPlaying)
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                buildString {
                    append(track.artist)
                    if (track.playback_count != null) {
                        append("  ·  ")
                        append(formatCount(track.playback_count))
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        trailing?.invoke()
    }
}

@Composable
fun LikeButton(liked: Boolean, onToggle: () -> Unit) {
    IconButton(
        onClick = onToggle,
        modifier = Modifier.semantics { contentDescription = if (liked) "Unlike" else "Like" },
    ) {
        AnimatedContent(
            targetState = liked,
            transitionSpec = { (fadeIn(tween(160)) + scaleIn(tween(160), initialScale = 0.8f)) togetherWith fadeOut(tween(100)) },
            modifier = Modifier.clearAndSetSemantics {},
            label = "Like state",
        ) { selected ->
            Icon(
                if (selected) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun TrackShelf(
    tracks: List<Track>,
    onPlay: (Int) -> Unit,
) {
    LazyRow(
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = Dimens.screenPadding),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(tracks, key = { it.id }) { track ->
            val openMenu = LocalTrackMenu.current
            Column(
                Modifier
                    .width(Dimens.shelfCardWidth)
                    .combinedClickable(
                        onClick = { onPlay(tracks.indexOf(track)) },
                        onLongClick = { openMenu(track) },
                    )
            ) {
                Artwork(track.artwork_url, Dimens.shelfArtwork, radius = Dimens.shelfCorner)
                Spacer(Modifier.height(6.dp))
                Text(
                    track.title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    track.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Horizontal shelf of playlist/album covers, as SoundCloud's home draws them. */
@Composable
fun PlaylistShelf(
    playlists: List<Playlist>,
    onOpen: (String) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = Dimens.screenPadding),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // No item keys: SoundCloud repeats a playlist across the same shelf (a mix can be both in
        // Recently Played and in "Mixed for you"), and duplicate keys crash a lazy list.
        items(playlists.size) { index ->
            val playlist = playlists[index]
            ShelfCard(
                artwork = playlist.artwork_url,
                title = playlist.title,
                subtitle = playlist.user?.username,
                icon = Icons.Filled.Album,
                onClick = { onOpen(playlist.routeKey) },
            )
        }
    }
}

/** Same shelf for people: round avatars, used by "New crew" and the artists in Recently Played. */
@Composable
fun ArtistShelf(
    artists: List<User>,
    onOpen: (Long) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = Dimens.screenPadding),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(artists.size) { index ->
            val user = artists[index]
            ShelfCard(
                artwork = user.avatar_url,
                title = user.displayName,
                subtitle = if (user.followers_count > 0) "${formatCount(user.followers_count)} followers" else null,
                icon = Icons.Filled.Person,
                round = true,
                onClick = { onOpen(user.id) },
            )
        }
    }
}

@Composable
private fun ShelfCard(
    artwork: String?,
    title: String,
    subtitle: String?,
    icon: ImageVector,
    round: Boolean = false,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .width(Dimens.shelfCardWidth)
            .clickable(onClick = onClick)
            .padding(bottom = 2.dp),
    ) {
        // The clip belongs to the artwork only: clipping the whole column rounded the text's
        // bottom corners and cut the second title line.
        Artwork(
            artwork,
            Dimens.shelfArtwork,
            radius = if (round) 50.dp else Dimens.shelfCorner,
            icon = icon,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle != null) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** "1 track", "12 tracks", "1 playlist", "12 playlists". */
fun countLabel(count: Int, noun: String): String = if (count == 1) "1 $noun" else "$count ${noun}s"

fun trackCountLabel(count: Int): String = countLabel(count, "track")

@Composable
fun PlaylistRow(playlist: Playlist, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier
            .fillMaxWidth()
            .height(Dimens.listRowHeight)
            .clickable(onClick = onClick)
            .padding(horizontal = Dimens.screenPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(playlist.artwork_url, Dimens.thumbnail, radius = 8.dp, icon = Icons.Filled.Album)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(playlist.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                buildString {
                    append(trackCountLabel(playlist.track_count))
                    playlist.user?.username?.let { append("  ·  ").append(it) }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun ArtistRow(user: User, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier
            .fillMaxWidth()
            .height(Dimens.listRowHeight)
            .clickable(onClick = onClick)
            .padding(horizontal = Dimens.screenPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(user.avatar_url, Dimens.thumbnail, radius = 50.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(user.displayName, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
            Text(
                formatCount(user.followers_count) + " followers",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp, horizontal = Dimens.screenPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun LoadingBox(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
    }
}

/**
 * `1.5M`, `21.3K`, `980`. One decimal at most, and the `.0` is dropped, so a round thousand reads as
 * `1K` rather than `1.0K` — which is why the format is pinned to [Locale.ROOT]: a locale with a comma
 * decimal separator would print `1,0K` and never match the trim.
 */
fun formatCount(count: Long?): String {
    val value = count ?: return "0"
    return when {
        value >= 1_000_000 -> String.format(Locale.ROOT, "%.1fM", value / 1_000_000.0).replace(".0M", "M")
        value >= 1_000 -> String.format(Locale.ROOT, "%.1fK", value / 1_000.0).replace(".0K", "K")
        else -> value.toString()
    }
}

fun formatDuration(ms: Long): String {
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds)
    else "%d:%02d".format(minutes, seconds)
}
