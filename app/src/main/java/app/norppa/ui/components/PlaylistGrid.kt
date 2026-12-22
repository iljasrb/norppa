package app.norppa.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.norppa.data.model.Playlist
import app.norppa.ui.theme.Dimens

/** Playlists or albums by their covers, two across on a phone. */
@Composable
fun PlaylistGrid(playlists: List<Playlist>, empty: String, bottom: Dp, onOpen: (String) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp),
        contentPadding = PaddingValues(
            start = Dimens.screenPadding,
            end = Dimens.screenPadding,
            top = 12.dp,
            bottom = bottom + 24.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(Dimens.cardGap),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        if (playlists.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { EmptyState(empty) }
        items(playlists, key = { it.likeKey }) { playlist ->
            Column(Modifier.animateItem().springyClickable { onOpen(playlist.routeKey) }) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    // A playlist without a cover of its own goes by its first track's.
                    val cover = playlist.artwork_url ?: playlist.tracks?.firstNotNullOfOrNull { it.artwork_url }
                    Artwork(cover, maxWidth, radius = Dimens.shelfCorner)
                }
                Text(
                    playlist.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Text(
                    listOfNotNull(playlist.user?.username, trackCountLabel(playlist.track_count))
                        .joinToString("  ·  "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
