package app.norppa.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.People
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.data.stats.Activity
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.components.Artwork
import app.norppa.ui.components.CollectionCard
import app.norppa.ui.components.CollectionGrid
import app.norppa.ui.components.CoverStack
import app.norppa.ui.components.RefreshBox
import app.norppa.ui.components.SectionHeader
import app.norppa.ui.components.SettingsButton
import app.norppa.ui.components.TabHeader
import app.norppa.ui.components.countLabel
import app.norppa.ui.components.springyClickable
import app.norppa.ui.theme.Dimens

@Composable
fun LibraryScreen(viewModel: LibraryViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val downloads by viewModel.downloadCovers.collectAsStateWithLifecycle()
    val mixes by viewModel.mixes.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val bottom = LocalBottomInset.current

    RefreshBox(
        refreshing = state.refreshing,
        onRefresh = viewModel::refresh,
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
    ) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottom + 24.dp),
        verticalArrangement = Arrangement.spacedBy(Dimens.cardGap),
    ) {
        item {
            TabHeader("Library") { SettingsButton(actions.openSettings) }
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

        if (state.historyCount > 0) {
            item { WeekCard(state.week, state.weekArtist, actions.openStats) }
        }

        item {
            CollectionGrid {
                tile(
                    title = "Liked tracks",
                    subtitle = when {
                        !state.signedIn -> "Sign in to see them"
                        state.likedCount == 0 -> "No tracks"
                        else -> countLabel(state.likedCount, "track")
                    },
                    covers = state.likedCovers,
                    icon = Icons.Filled.Favorite,
                    onClick = actions.openLiked,
                )
                tile(
                    title = "Playlists",
                    subtitle = when {
                        !state.signedIn -> "Sign in to see them"
                        state.playlistCount == null -> "Loading…"
                        state.playlistCount == 0 -> "No playlists"
                        else -> countLabel(state.playlistCount ?: 0, "playlist")
                    },
                    covers = state.playlistCovers,
                    icon = Icons.AutoMirrored.Filled.QueueMusic,
                    onClick = actions.openPlaylists,
                )
                tile(
                    title = "History",
                    subtitle = if (state.historyCount == 0) "No plays" else countLabel(state.historyCount, "play"),
                    covers = state.historyCovers,
                    icon = Icons.Filled.History,
                    onClick = actions.openHistory,
                )
                tile(
                    title = "Downloads",
                    subtitle = if (downloads.isEmpty()) "No tracks" else countLabel(downloads.size, "track"),
                    covers = downloads,
                    icon = Icons.Filled.Download,
                    onClick = actions.openDownloads,
                )
            }
        }

        if (state.signedIn) {
            item {
                CollectionCard(
                    title = "Following",
                    subtitle = when (val count = state.followingCount) {
                        null -> "Loading…"
                        0 -> "No artists"
                        else -> countLabel(count, "artist")
                    },
                    covers = state.followingCovers,
                    icon = Icons.Filled.People,
                    onClick = actions.openFollowing,
                )
            }
        }

        if (mixes.isNotEmpty()) {
            item { SectionHeader("Smart mixes", Modifier.padding(top = 8.dp)) }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = Dimens.screenPadding),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.cardGap),
                ) {
                    items(mixes, key = { it.mix }) { shown ->
                        Column(Modifier.width(Dimens.shelfCardWidth).springyClickable { actions.openMix(shown.mix) }) {
                            CoverStack(shown.covers, Icons.Filled.AutoAwesome, size = Dimens.shelfArtwork)
                            Text(
                                shown.mix.title,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                            Text(
                                countLabel(shown.tracks, "track"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
    }
}

/** This week in two lines, and the way to the rest of the statistics. */
@Composable
private fun WeekCard(week: Activity?, artist: String?, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .padding(horizontal = Dimens.screenPadding)
            .fillMaxWidth()
            .springyClickable(onClick = onClick)
            .clip(MaterialTheme.shapes.extraLarge)
            .background(colors.primaryContainer)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("This week", style = MaterialTheme.typography.labelLarge, color = colors.onPrimaryContainer)
            Text(
                listenedLabel(week?.listenedMs ?: 0L, week?.estimated == true),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onPrimaryContainer,
            )
            Text(
                if (artist == null) "Nothing played yet" else "Mostly $artist",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onPrimaryContainer.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(Icons.Filled.BarChart, contentDescription = "Statistics", tint = colors.onPrimaryContainer, modifier = Modifier.size(36.dp))
    }
}
