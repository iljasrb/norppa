package app.norppa.ui.screens

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.data.model.ArtworkUrls
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.components.Artwork
import app.norppa.ui.components.countLabel
import app.norppa.ui.theme.Dimens
import coil.compose.AsyncImage

/**
 * The Library tab is a hub: your account, then one card per collection. Each card opens its own
 * page, so the lists (and their sort state) live where they are read instead of being stacked into
 * one long scroll.
 */
@Composable
fun LibraryScreen(viewModel: LibraryViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val downloadsReady by viewModel.downloadsReady.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val bottom = LocalBottomInset.current

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(top = 8.dp, bottom = bottom + 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .then(if (state.signedIn) Modifier else Modifier.clickable { actions.openLogin() })
                    .padding(horizontal = Dimens.screenPadding, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Artwork(state.avatarUrl, 56.dp, radius = 50.dp, icon = Icons.Filled.Person)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        state.username ?: "Not signed in",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (state.signedIn) "SoundCloud account" else "Browsing as a guest · tap to sign in",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.signedIn) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.primary,
                    )
                }
                if (state.signedIn) {
                    IconButton(onClick = { viewModel.logout { actions.openLogin() } }) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Sign out")
                    }
                } else {
                    Icon(
                        Icons.Filled.ChevronRight,
                        contentDescription = "Sign in",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            CollectionCard(
                title = "Liked tracks",
                subtitle = when {
                    !state.signedIn -> "Sign in to see your likes"
                    state.likedCount == 0 -> "Tracks you like show up here"
                    else -> countLabel(state.likedCount, "track")
                },
                covers = state.likedCovers,
                icon = Icons.Filled.Favorite,
                onClick = { if (state.signedIn) actions.openLiked() else actions.openLogin() },
            )
        }

        item {
            CollectionCard(
                title = "History",
                subtitle = when (state.historyCount) {
                    0 -> "Tracks you play show up here"
                    else -> "${countLabel(state.historyCount, "play")} · this device"
                },
                covers = state.historyCovers,
                icon = Icons.Filled.History,
                onClick = actions.openHistory,
            )
        }

        item {
            CollectionCard(
                title = "Playlists",
                subtitle = when {
                    !state.signedIn -> "Sign in to see your playlists"
                    state.playlistCount == 0 -> "Playlists you create are listed here"
                    else -> countLabel(state.playlistCount, "playlist")
                },
                covers = state.playlistCovers,
                icon = Icons.AutoMirrored.Filled.QueueMusic,
                onClick = { if (state.signedIn) actions.openPlaylists() else actions.openLogin() },
            )
        }

        item {
            CollectionCard(
                title = "Downloads",
                subtitle = if (downloadsReady == 0) "Music that plays offline"
                else "${countLabel(downloadsReady, "track")} ready",
                covers = emptyList(),
                icon = Icons.Filled.Download,
                accent = true,
                onClick = actions.openDownloads,
            )
        }
    }
}

/**
 * One row of the hub: a cover stack, what is inside, and where it goes.
 *
 * Big type, a 28dp corner and a whole finger's worth of card — the expressive side of Material 3,
 * built from what this Compose version actually ships (a tonal surface, a large shape, a press that
 * gives slightly). The count is the loudest thing on the card because it is what you come here to
 * check before opening a list.
 */
@Composable
private fun CollectionCard(
    title: String,
    subtitle: String,
    covers: List<String?>,
    icon: ImageVector,
    accent: Boolean = false,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = 900f),
        label = "card-press",
    )
    Card(
        onClick = onClick,
        interactionSource = interaction,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.screenPadding)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoverStack(covers, icon, accent = accent)
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.headlineSmall)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(26.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Up to four covers in a 2×2 tile, the way the official app brands a collection. One cover fills the
 * tile; none falls back to the collection's icon.
 */
@Composable
private fun CoverStack(
    covers: List<String?>,
    icon: ImageVector,
    size: Dp = 96.dp,
    accent: Boolean = false,
) {
    val urls = remember(covers) { covers.filterNotNull().distinct().take(4) }
    val cellPx = with(LocalDensity.current) { (size / 2).toPx().toInt() }
    when {
        urls.isEmpty() -> Box(
            Modifier
                .size(size)
                .clip(RoundedCornerShape(22.dp))
                .background(
                    if (accent) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainerHighest
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(size * 0.4f),
                tint = if (accent) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        urls.size == 1 -> Artwork(urls.first(), size, radius = 22.dp, icon = icon)
        else -> Column(
            Modifier
                .size(size)
                .clip(RoundedCornerShape(22.dp)),
        ) {
            repeat(2) { row ->
                Row(Modifier.weight(1f)) {
                    repeat(2) { column ->
                        val index = row * 2 + column
                        val url = urls.getOrNull(index) ?: urls[index % urls.size]
                        AsyncImage(
                            model = ArtworkUrls.at(url, cellPx),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    }
                }
            }
        }
    }
}
