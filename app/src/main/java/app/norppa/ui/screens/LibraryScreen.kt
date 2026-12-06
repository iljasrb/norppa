package app.norppa.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.components.Artwork
import app.norppa.ui.components.CollectionCard
import app.norppa.ui.components.countLabel
import app.norppa.ui.theme.Dimens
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
            Text(
                "Library",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(horizontal = Dimens.screenPadding, vertical = 4.dp)
                    .semantics { heading() },
            )
        }

        item {
            val userId = state.userId
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.screenPadding),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier
                            .weight(1f)
                            .clickable {
                                if (state.signedIn && userId != null) {
                                    actions.openArtist(userId)
                                } else {
                                    actions.openLogin()
                                }
                            }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Artwork(state.avatarUrl, 48.dp, radius = 24.dp, icon = Icons.Filled.Person)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (state.signedIn) state.username ?: "Your profile" else "Sign in",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!state.signedIn || state.username != null) {
                                Text(
                                    if (state.signedIn) "View profile" else "Connect your SoundCloud account",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (!state.signedIn) {
                            Icon(Icons.Filled.ChevronRight, contentDescription = null)
                        }
                    }
                    if (state.signedIn) {
                        IconButton(
                            onClick = { viewModel.logout(actions.openLogin) },
                            modifier = Modifier.padding(end = 4.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Sign out")
                        }
                    }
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
                onClick = actions.openLiked,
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
                onClick = actions.openPlaylists,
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
