package app.norppa.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.SwitchAccount
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.zIndex
import app.norppa.data.model.ArtworkUrls
import app.norppa.ui.components.AccountSheet
import coil.compose.AsyncImage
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
import androidx.compose.material.icons.automirrored.filled.QueueMusic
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.data.stats.Activity
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.components.Artwork
import app.norppa.ui.components.CollectionGrid
import app.norppa.ui.components.RefreshBox
import app.norppa.ui.components.SectionHeader
import app.norppa.ui.components.SettingsButton
import app.norppa.ui.components.TabHeader
import app.norppa.ui.components.springyClickable
import app.norppa.ui.theme.Dimens

@Composable
fun LibraryScreen(viewModel: LibraryViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val local by viewModel.devicePlaylists.collectAsStateWithLifecycle(emptyList())
    val downloads by viewModel.downloadCovers.collectAsStateWithLifecycle()
    val mixes by viewModel.mixes.collectAsStateWithLifecycle()
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    var showAccounts by remember { mutableStateOf(false) }
    val actions = LocalAppActions.current
    val bottom = LocalBottomInset.current

    if (showAccounts) {
        AccountSheet(
            sessions = sessions,
            onSwitch = { profile ->
                showAccounts = false
                viewModel.switchTo(profile)
            },
            onAdd = {
                showAccounts = false
                actions.addAccount()
            },
            onSignOut = { profile, erase ->
                showAccounts = false
                viewModel.signOut(profile, erase, onNobody = actions.openLogin)
            },
            onDismiss = { showAccounts = false },
        )
    }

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
                                } else if (sessions.accounts.isNotEmpty()) {
                                    showAccounts = true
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
                                if (state.signedIn) state.username ?: "Your profile" else if (sessions.accounts.isNotEmpty()) "Guest" else "Sign in",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (sessions.accounts.isEmpty()) {
                                Text(
                                    "Connect your SoundCloud account",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (sessions.accounts.isEmpty()) {
                            Icon(Icons.Filled.ChevronRight, contentDescription = null)
                        }
                    }
                    if (sessions.accounts.isNotEmpty()) {
                        IconButton(
                            onClick = { showAccounts = true },
                            modifier = Modifier.padding(end = 4.dp),
                        ) {
                            Icon(Icons.Filled.SwitchAccount, contentDescription = "Accounts")
                        }
                    }
                }
            }
        }

        if (state.historyCount > 0) {
            item { WeekCard(state.week, actions.openStats) }
        }

        item {
            LikedCard(
                count = if (state.signedIn) state.likedCount else null,
                covers = state.likedCovers,
                onClick = actions.openLiked,
            )
        }

        item {
            CollectionGrid {
                tile(
                    title = "Playlists",
                    count = if (state.signedIn) state.playlistCount?.plus(local.size) else local.size,
                    covers = (state.playlistCovers + local.mapNotNull { it.artwork_url }).take(4),
                    icon = Icons.AutoMirrored.Filled.QueueMusic,
                    onClick = actions.openPlaylists,
                )
                tile(
                    title = "History",
                    count = state.historyCount,
                    covers = state.historyCovers,
                    icon = Icons.Filled.History,
                    onClick = actions.openHistory,
                )
            }
        }

        item {
            StripCard("Downloads", downloads.size, downloads, Icons.Filled.Download, round = false, onClick = actions.openDownloads)
        }
        if (state.signedIn) {
            item {
                StripCard("Following", state.followingCount, state.followingCovers, Icons.Filled.People, round = true, onClick = actions.openFollowing)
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
                        MixPoster(shown.mix.title, shown.covers) { actions.openMix(shown.mix) }
                    }
                }
            }
        }
    }
    }
}

/** This week in a figure, and the way to the rest of the statistics. */
@Composable
private fun WeekCard(week: Activity?, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .padding(horizontal = Dimens.screenPadding)
            .fillMaxWidth()
            .springyClickable(onClick = onClick)
            .clip(CircleShape)
            .background(colors.secondaryContainer)
            .padding(horizontal = 24.dp, vertical = 14.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.BarChart, contentDescription = "Statistics", tint = colors.onSecondaryContainer)
        Text(
            listenedLabel(week?.listenedMs ?: 0L, week?.estimated == true),
            style = MaterialTheme.typography.titleLarge,
            color = colors.onSecondaryContainer,
            modifier = Modifier.weight(1f).padding(horizontal = 14.dp),
        )
        Text("This week", style = MaterialTheme.typography.labelLarge, color = colors.onSecondaryContainer.copy(alpha = 0.8f))
    }
}

/** The likes, which most visits are for: wide, coloured, and with the latest covers fanned out. */
@Composable
private fun LikedCard(count: Int?, covers: List<String?>, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .padding(horizontal = Dimens.screenPadding)
            .fillMaxWidth()
            .height(136.dp)
            .springyClickable(onClick = onClick)
            .clip(MaterialTheme.shapes.extraLarge)
            .background(colors.primaryContainer),
    ) {
        Row(Modifier.align(Alignment.CenterEnd).padding(end = 20.dp), horizontalArrangement = Arrangement.spacedBy((-44).dp)) {
            val shown = covers.filterNotNull().take(3)
            shown.forEachIndexed { index, cover ->
                Artwork(
                    cover,
                    84.dp,
                    Modifier.zIndex((shown.size - index).toFloat()).graphicsLayer {
                        rotationZ = (index - 1) * 8f
                        translationY = if (index == 1) 0f else 6.dp.toPx()
                    },
                    radius = 16.dp,
                )
            }
        }
        Column(Modifier.align(Alignment.CenterStart).padding(start = 20.dp, end = 180.dp)) {
            Icon(Icons.Filled.Favorite, contentDescription = null, tint = colors.primary, modifier = Modifier.size(28.dp))
            Text("Likes", style = MaterialTheme.typography.headlineSmall, color = colors.onPrimaryContainer, modifier = Modifier.padding(top = 6.dp))
            if (count != null) {
                Text(count.toString(), style = MaterialTheme.typography.bodyLarge, color = colors.onPrimaryContainer.copy(alpha = 0.8f))
            }
        }
    }
}

/** One line: what it is, how many, and the latest few of them. */
@Composable
private fun StripCard(title: String, count: Int?, covers: List<String?>, icon: ImageVector, round: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .padding(horizontal = Dimens.screenPadding)
            .fillMaxWidth()
            .height(72.dp)
            .springyClickable(onClick = onClick)
            .clip(MaterialTheme.shapes.extraLarge)
            .background(colors.surfaceContainerHigh)
            .padding(horizontal = 20.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = colors.primary)
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 16.dp))
        Text(
            count?.toString().orEmpty(),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurfaceVariant,
            modifier = Modifier.weight(1f).padding(start = 10.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy((-12).dp)) {
            covers.filterNotNull().take(4).forEach { cover ->
                Artwork(
                    cover,
                    40.dp,
                    Modifier.border(2.dp, colors.surfaceContainerHigh, RoundedCornerShape(if (round) 20.dp else 12.dp)),
                    radius = if (round) 20.dp else 12.dp,
                )
            }
        }
    }
}

/** A mix the app makes: its covers side by side in one tall card, with the name on them. */
@Composable
private fun MixPoster(title: String, covers: List<String?>, onClick: () -> Unit) {
    Box(
        Modifier
            .size(Dimens.shelfPoster, Dimens.shelfPosterHeight)
            .springyClickable(onClick = onClick)
            .clip(RoundedCornerShape(Dimens.shelfCorner))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column {
            val shown = covers.filterNotNull().distinct().take(2)
            shown.forEach { cover ->
                AsyncImage(
                    model = ArtworkUrls.at(cover, 500),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
            }
        }
        Text(
            title,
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
