package app.norppa.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.norppa.data.LastPlayed
import app.norppa.data.model.ArtworkUrls
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.ui.theme.Dimens
import coil.compose.AsyncImage

private val TileGap = 8.dp
private val TileShape = RoundedCornerShape(16.dp)

/** Tracks as small tiles, two across and three down (three and two in a wide window); more of them are a swipe to the side. */
@Composable
fun TrackTiles(tracks: List<Track>, onPlay: (Int) -> Unit) {
    val wide = isWide()
    val columns = if (wide) 3 else 2
    val most = if (wide) 2 else 3
    val perPage = columns * most
    // Only full pages after the first: a last page of one tile is a page of nothing.
    val pages = (tracks.size / perPage).coerceAtLeast(1)
    val rows = if (tracks.size >= perPage) most else (tracks.size + columns - 1) / columns
    HorizontalPager(
        state = rememberPagerState { pages },
        contentPadding = PaddingValues(horizontal = Dimens.screenPadding),
        pageSpacing = TileGap,
        verticalAlignment = Alignment.Top,
    ) { page ->
        Column(verticalArrangement = Arrangement.spacedBy(TileGap)) {
            repeat(rows) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(TileGap)) {
                    repeat(columns) { column ->
                        val index = page * perPage + row * columns + column
                        val track = tracks.getOrNull(index)
                        if (track == null) {
                            Spacer(Modifier.weight(1f))
                        } else {
                            TrackTile(track, Modifier.weight(1f)) { onPlay(index) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackTile(track: Track, modifier: Modifier, onPlay: () -> Unit) {
    val openMenu = LocalTrackMenu.current
    Row(
        modifier
            .springyClickable(onLongClick = { openMenu(track) }, onClick = onPlay)
            .clip(TileShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(track.artwork_url, Dimens.homeTile, radius = 0.dp)
        Text(
            track.title,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp),
        )
    }
}

/** Large whole covers that stop at the page's margin. For mixes, whose covers have their name on them. */
@Composable
fun LargeCovers(playlists: List<Playlist>, onOpen: (String) -> Unit) {
    val scroll = rememberLazyListState()
    LazyRow(
        state = scroll,
        contentPadding = PaddingValues(horizontal = Dimens.screenPadding),
        horizontalArrangement = Arrangement.spacedBy(Dimens.cardGap),
        flingBehavior = rememberSnapFlingBehavior(scroll, SnapPosition.Start),
    ) {
        items(playlists, key = { it.routeKey }) { playlist ->
            val link = rememberCoverLink(playlistCover(playlist.routeKey), playlist.artwork_url, Dimens.homeMix, Dimens.shelfCorner)
            Artwork(
                playlist.artwork_url,
                Dimens.homeMix,
                link.cover
                    .then(link.touch)
                    .springyClickable { onOpen(playlist.routeKey) }
                    .semantics {
                        contentDescription = playlist.title
                        role = Role.Button
                    },
                radius = Dimens.shelfCorner,
            )
        }
    }
}

/** A card across the screen for each: the few playlists that are made anew every day or week. */
@Composable
fun WideCards(playlists: List<Playlist>, onOpen: (String) -> Unit) {
    Column(
        Modifier.padding(horizontal = Dimens.screenPadding),
        verticalArrangement = Arrangement.spacedBy(TileGap),
    ) {
        playlists.forEach { playlist ->
            val link = rememberCoverLink(playlistCover(playlist.routeKey), playlist.artwork_url, Dimens.homeWideCover, 0.dp)
            Row(
                link.touch
                    .fillMaxWidth()
                    .springyClickable { onOpen(playlist.routeKey) }
                    .clip(RoundedCornerShape(Dimens.shelfCorner))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Artwork(playlist.artwork_url, Dimens.homeWideCover, link.cover, radius = 0.dp)
                Text(
                    playlist.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 16.dp),
                )
            }
        }
    }
}

/** Tall covers with the name on them, for what SoundCloud thinks will be liked. */
@Composable
fun Posters(playlists: List<Playlist>, onOpen: (String) -> Unit) {
    val pixels = with(LocalDensity.current) { Dimens.shelfPosterHeight.roundToPx() }
    LazyRow(
        contentPadding = PaddingValues(horizontal = Dimens.screenPadding),
        horizontalArrangement = Arrangement.spacedBy(TileGap),
    ) {
        items(playlists.size) { index ->
            val playlist = playlists[index]
            Box(
                Modifier
                    .size(Dimens.shelfPoster, Dimens.shelfPosterHeight)
                    .springyClickable { onOpen(playlist.routeKey) }
                    .clip(RoundedCornerShape(Dimens.shelfCorner))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            ) {
                AsyncImage(
                    model = ArtworkUrls.at(playlist.artwork_url, pixels),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Text(
                    playlist.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))))
                        .padding(start = 12.dp, end = 12.dp, top = 40.dp, bottom = 12.dp),
                )
            }
        }
    }
}

/**
 * The song, mix, playlist or album that was played last, as large as Home gets. The button goes on
 * from the track it stopped at; the card opens it, or does the same as the button for a song, which
 * has no page. [onOpen] is null for those.
 */
@Composable
fun LastPlayedCard(last: LastPlayed, isPlaying: Boolean, onOpen: (() -> Unit)?, onPlay: () -> Unit) {
    val openMenu = LocalTrackMenu.current
    val haptics = rememberHaptics()
    val pixels = with(LocalDensity.current) { 480.dp.roundToPx() }
    val playlist = last.playlist
    val track = last.track
    Box(
        Modifier
            .padding(horizontal = Dimens.screenPadding)
            .fillMaxWidth()
            .height(if (isWide()) Dimens.homeHeroWide else Dimens.homeHero)
            .springyClickable(onLongClick = { openMenu(track) }, onClick = onOpen ?: onPlay)
            .clip(MaterialTheme.shapes.extraLarge)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        AsyncImage(
            model = ArtworkUrls.at(playlist?.artwork_url ?: track.artwork_url, pixels),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        // White on black in either theme: what is behind the words is the cover, not the page.
        Row(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
                .padding(start = 20.dp, end = 16.dp, top = 56.dp, bottom = 16.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    playlist?.title ?: track.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (playlist == null) track.artist else track.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FilledIconButton(
                onClick = {
                    haptics(if (isPlaying) Haptic.PAUSE else Haptic.PLAY)
                    onPlay()
                },
                modifier = Modifier.size(56.dp),
            ) {
                Icon(
                    if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Continue",
                    modifier = Modifier.size(28.dp),
                )
            }
        }
    }
}
