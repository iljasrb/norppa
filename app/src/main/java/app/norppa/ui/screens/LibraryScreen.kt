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
import androidx.compose.foundation.layout.size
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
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
            Row(
                Modifier
                    .fillMaxWidth()
                    // Your own account is a profile like any other: the header opens it, which is the
                    // only way to reach your own uploads and reposts. A guest gets the sign-in screen.
                    .clickable {
                        val me = state.userId
                        if (state.signedIn && me != null) actions.openArtist(me) else actions.openLogin()
                    }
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
                        if (state.signedIn) "Your profile · tap to open" else "Browsing as a guest · tap to sign in",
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
