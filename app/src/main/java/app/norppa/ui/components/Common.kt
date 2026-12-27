package app.norppa.ui.components

import app.norppa.data.model.ArtworkUrls
import androidx.compose.ui.graphics.Shape
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.toShape
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.model.User
import app.norppa.ui.theme.Dimens
import app.norppa.ui.theme.Motion
import coil.compose.AsyncImage
import coil.request.ImageRequest
import java.util.Locale

@Composable
fun Artwork(
    url: String?,
    size: Dp,
    modifier: Modifier = Modifier,
    radius: Dp = Dimens.thumbnailRadius,
    icon: ImageVector = Icons.Filled.Album,
    /** The same cover at a size that is in memory already, shown until this one is loaded. */
    small: Pair<String?, Dp>? = null,
) {
    val pixels = with(LocalDensity.current) { size.toPx().toInt() }
    val model = ArtworkUrls.at(url, pixels)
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
            if (small != null) CoverInMemory(small.first, small.second)
            AsyncImage(
                model = model,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * The cover at [url] as it was already shown somewhere at [size], stretched over the whole place. It is
 * there in the first frame, which a larger one never is.
 */
@Composable
fun CoverInMemory(url: String?, size: Dp) {
    val context = LocalContext.current
    val pixels = with(LocalDensity.current) { size.toPx().toInt() }
    AsyncImage(
        model = remember(url, pixels) {
            ImageRequest.Builder(context).data(ArtworkUrls.at(url, pixels)).size(pixels).crossfade(false).build()
        },
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
    )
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

private fun rowHeight(cover: Dp): Dp = cover + 16.dp

/** Larger covers are rounder ones. */
internal fun coverRadius(cover: Dp): Dp = if (cover > Dimens.thumbnail) 12.dp else Dimens.thumbnailRadius

/** A dense, tappable track row: artwork, two lines of text, and one or two trailing actions. */
@Composable
fun TrackRow(
    track: Track,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
    cover: Dp = Dimens.thumbnail,
    /** On an album, where every cover would be the same one and every name the album's. */
    place: Int? = null,
    byline: Boolean = true,
    /** How often it was played, which helps to choose; a list somebody made is already a choice. */
    plays: Boolean = true,
    trailing: @Composable (() -> Unit)? = null,
) {
    // A list knows a track, not what the app can do with it: the menu is asked for from the host.
    val openMenu = LocalTrackMenu.current
    Row(
        modifier
            .fillMaxWidth()
            .height(rowHeight(cover))
            .combinedClickable(onClick = onClick, onLongClick = { openMenu(track) })
            .padding(horizontal = Dimens.screenPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (place == null) {
                Artwork(track.artwork_url, cover, radius = coverRadius(cover))
            } else {
                Text(
                    place.toString(),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(cover),
                )
            }
            this@Row.AnimatedVisibility(visible = isCurrent, enter = Motion.appear, exit = Motion.vanish) {
                Box(
                    Modifier
                        .size(cover)
                        .clip(RoundedCornerShape(coverRadius(cover)))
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
            if (byline) {
                Text(
                    if (!plays || track.playback_count == null) track.artist
                    else "${track.artist}, ${formatCount(track.playback_count)} plays",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing?.invoke()
    }
}

/** Albums and playlists: a cover and what it is, and for an album whose. */
@Composable
fun PlaylistShelf(playlists: List<Playlist>, onOpen: (String) -> Unit) {
    Shelf {
        // No item keys: SoundCloud repeats a playlist across the same shelf (a mix can be both in
        // Recently Played and in "Mixed for you"), and duplicate keys crash a lazy list.
        items(playlists.size) { index ->
            val playlist = playlists[index]
            val link = rememberCoverLink(playlistCover(playlist.routeKey), playlist.artwork_url, Dimens.shelfArtwork, Dimens.shelfCorner)
            Column(
                Modifier.width(Dimens.shelfArtwork).then(link.touch).springyClickable { onOpen(playlist.routeKey) },
            ) {
                Artwork(playlist.artwork_url, Dimens.shelfArtwork, link.cover, radius = Dimens.shelfCorner)
                CardName(playlist.title, Modifier.padding(top = 8.dp))
                // Whose album it is matters; who put a playlist together rarely does.
                playlist.user?.username?.takeIf { playlist.isAlbum }?.let { CardByline(it) }
            }
        }
    }
}

/** Stations: a cover in a shape of its own, because a tap plays it instead of opening a page. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun StationShelf(stations: List<Playlist>, onStart: (String) -> Unit) {
    val shape: Shape = MaterialShapes.Cookie9Sided.toShape()
    Shelf {
        items(stations.size) { index ->
            val station = stations[index]
            Column(
                Modifier.width(Dimens.shelfStation).springyClickable { onStart(station.routeKey) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Artwork(station.artwork_url, Dimens.shelfStation, Modifier.clip(shape), radius = 0.dp)
                CardName(station.title, Modifier.padding(top = 8.dp), center = true)
            }
        }
    }
}

/** People: round, close together, and nothing but their names. */
@Composable
fun ArtistShelf(artists: List<User>, onOpen: (Long) -> Unit) {
    Shelf {
        items(artists.size) { index ->
            val user = artists[index]
            val link = rememberCoverLink(profileCover(user.id), user.avatar_url, Dimens.shelfAvatar, Dimens.shelfAvatar / 2)
            Column(
                Modifier.width(Dimens.shelfAvatar).then(link.touch).springyClickable { onOpen(user.id) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Artwork(user.avatar_url, Dimens.shelfAvatar, link.cover, radius = Dimens.shelfAvatar / 2, icon = Icons.Filled.Person)
                CardName(user.displayName, Modifier.padding(top = 8.dp), center = true)
            }
        }
    }
}

@Composable
private fun Shelf(content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = Dimens.screenPadding),
        horizontalArrangement = Arrangement.spacedBy(Dimens.cardGap),
        content = content,
    )
}

@Composable
internal fun CardName(text: String, modifier: Modifier = Modifier, center: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        textAlign = if (center) TextAlign.Center else TextAlign.Start,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

@Composable
internal fun CardByline(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** "1 track", "12 tracks", "1 playlist", "12 playlists". */
fun countLabel(count: Int, noun: String): String = if (count == 1) "1 $noun" else "$count ${noun}s"

fun trackCountLabel(count: Int): String = countLabel(count, "track")

/** A playlist its owner made seldom has a cover, so it borrows that of its first track. */
val Playlist.coverUrl: String? get() = artwork_url ?: tracks?.firstNotNullOfOrNull { it.artwork_url }

@Composable
fun PlaylistRow(playlist: Playlist, modifier: Modifier = Modifier, showOwner: Boolean = true, onClick: () -> Unit) {
    val artwork = playlist.coverUrl
    val link = rememberCoverLink(playlistCover(playlist.routeKey), artwork, Dimens.thumbnail, Dimens.thumbnailRadius)
    PlaylistRowContent(playlist, modifier.then(link.touch).clickable(onClick = onClick), showOwner, link.cover)
}

@Composable
internal fun PlaylistRowContent(
    playlist: Playlist,
    modifier: Modifier,
    showOwner: Boolean,
    cover: Modifier = Modifier,
    detail: String = trackCountLabel(playlist.track_count),
    trailing: @Composable () -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = Dimens.screenPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(playlist.coverUrl, Dimens.thumbnail, cover, icon = Icons.AutoMirrored.Filled.QueueMusic)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(playlist.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (playlist.isPrivate) {
                    Icon(Icons.Filled.Lock, "Private", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(4.dp))
                }
                CardByline(if (showOwner && !playlist.user?.username.isNullOrBlank()) "$detail, ${playlist.user.username}" else detail)
            }
        }
        trailing()
    }
}

@Composable
fun ArtistRow(user: User, modifier: Modifier = Modifier, cover: Dp = Dimens.thumbnail, onClick: () -> Unit) {
    val link = rememberCoverLink(profileCover(user.id), user.avatar_url, cover, cover / 2)
    Row(
        modifier
            .then(link.touch)
            .fillMaxWidth()
            .height(rowHeight(cover))
            .clickable(onClick = onClick)
            .padding(horizontal = Dimens.screenPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(user.avatar_url, cover, link.cover, radius = cover / 2, icon = Icons.Filled.Person)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                user.displayName,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LoadingBox(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
}

/** Something small is under way, in a button or at the end of a row. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun BusyIndicator(size: Dp) {
    LoadingIndicator(Modifier.size(size), color = androidx.compose.material3.LocalContentColor.current)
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

/** Time spent listening, to the minute: `45 min`, `3 h`, `3 h 12 min`. */
fun formatListened(ms: Long): String {
    val minutes = ms / 60_000
    return when {
        minutes < 60 -> "$minutes min"
        minutes % 60 == 0L -> "${minutes / 60} h"
        else -> "${minutes / 60} h ${minutes % 60} min"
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
