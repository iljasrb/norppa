package app.norppa.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.data.model.FeedPost
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.LocalPlayback
import app.norppa.ui.components.Artwork
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.LocalTrackMenu
import app.norppa.ui.components.PlayingIndicator
import app.norppa.ui.components.RefreshBox
import app.norppa.ui.components.SectionHeader
import app.norppa.ui.components.TabHeader
import app.norppa.ui.components.TrackListSkeleton
import app.norppa.ui.components.coverRadius
import app.norppa.ui.components.formatAge
import app.norppa.ui.components.trackCountLabel
import app.norppa.ui.theme.Dimens
import app.norppa.ui.theme.itemMotion

@Composable
fun FeedScreen(viewModel: FeedViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val playback = LocalPlayback.current
    val playbackState by playback.nowPlaying.collectAsStateWithLifecycle()
    val bottom = LocalBottomInset.current

    val sections = remember(state.posts) { state.posts.byAge() }
    val tracks = remember(state.posts) { state.posts.mapNotNull { it.track } }

    RefreshBox(
        refreshing = state.refreshing,
        onRefresh = viewModel::refresh,
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = bottom + 24.dp),
        ) {
            item { TabHeader("Feed") }
            when {
                state.loading -> item(key = "skeleton") { TrackListSkeleton(itemMotion()) }
                state.posts.isEmpty() -> item {
                    EmptyState(if (state.failed) "Couldn’t load your feed. Pull down to try again." else "Nothing from artists you follow")
                }
                else -> {
                    sections.forEach { (age, posts) ->
                        item(key = age.name) {
                            SectionHeader(age.label, itemMotion().padding(top = if (age == sections.first().first) 0.dp else 16.dp))
                        }
                        items(posts, key = { it.key }) { post ->
                            FeedRow(
                                post = post,
                                modifier = itemMotion(),
                                isCurrent = post.track != null && playbackState.current?.id == post.track.id,
                                isPlaying = playbackState.isPlaying,
                                onClick = {
                                    val track = post.track
                                    if (track != null) actions.play(tracks, tracks.indexOf(track), true)
                                    else post.playlist?.let { actions.openPlaylist(it.routeKey) }
                                },
                            )
                        }
                    }
                    if (state.next != null) {
                        item(key = "more") {
                            LaunchedEffect(state.next) { viewModel.loadMore() }
                            TrackListSkeleton(rows = 2)
                        }
                    }
                }
            }
        }
    }
}

/** A post: whose it is and when on top, the music under it. */
@Composable
private fun FeedRow(
    post: FeedPost,
    modifier: Modifier,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
) {
    val openMenu = LocalTrackMenu.current
    val colors = MaterialTheme.colorScheme
    val quiet = MaterialTheme.typography.bodySmall
    val size = Dimens.largeThumbnail
    val playlist = post.playlist
    Row(
        modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = post.track?.let { { openMenu(it) } })
            .padding(horizontal = Dimens.screenPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Artwork(post.track?.artwork_url ?: playlist?.artwork_url, size, radius = coverRadius(size))
            if (isCurrent) {
                Box(
                    Modifier.size(size).clip(RoundedCornerShape(coverRadius(size))).background(Color.Black.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center,
                ) { PlayingIndicator(isPlaying) }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            post.repostedBy?.let { by ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Repeat, contentDescription = null, tint = colors.primary, modifier = Modifier.size(13.dp))
                    Text(
                        "${by.displayName} reposted",
                        style = quiet,
                        color = colors.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }
            Text(
                post.track?.title ?: playlist?.title.orEmpty(),
                style = MaterialTheme.typography.bodyLarge,
                color = if (isCurrent) colors.primary else colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Artwork(post.artist?.avatar_url, 16.dp, radius = Dimens.thumbnailRadius, icon = Icons.Filled.Person)
                Text(
                    listOfNotNull(
                        post.artist?.username,
                        playlist?.let { "${if (it.isAlbum) "Album" else "Playlist"}, ${trackCountLabel(it.track_count)}" },
                    ).joinToString("  ·  "),
                    style = quiet,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        }
        formatAge(post.postedAt)?.let { age ->
            Text(age, style = quiet, color = colors.onSurfaceVariant, modifier = Modifier.padding(start = 12.dp))
        }
    }
}
