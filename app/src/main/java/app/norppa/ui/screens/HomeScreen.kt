package app.norppa.ui.screens

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.R
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.ExpressiveSpinner
import app.norppa.ui.components.SectionHeader
import app.norppa.ui.components.ArtistShelf
import app.norppa.ui.components.PlaylistShelf
import app.norppa.ui.components.TrackShelf
import app.norppa.ui.theme.Dimens
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** Height of the logo row, so the hide-on-scroll offset can slide it away exactly. */
private val HomeHeaderHeight = 42.dp

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(viewModel: HomeViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val bottom = LocalBottomInset.current

    val listState = rememberLazyListState()
    // The header sticks to the top and slides away on scroll down, back on scroll up.
    var headerShown by remember { mutableStateOf(true) }
    LaunchedEffect(listState) {
        var lastIndex = listState.firstVisibleItemIndex
        var lastOffset = listState.firstVisibleItemScrollOffset
        while (isActive) {
            delay(60)
            val index = listState.firstVisibleItemIndex
            val offset = listState.firstVisibleItemScrollOffset
            val delta = if (index != lastIndex) {
                if (index > lastIndex) 16 else -16
            } else {
                offset - lastOffset
            }
            if (delta > 4) headerShown = false
            else if (delta < -4) headerShown = true
            lastIndex = index
            lastOffset = offset
        }
    }
    val headerOffset by animateDpAsState(
        targetValue = if (headerShown) 0.dp else -HomeHeaderHeight,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "homeHeaderOffset",
    )

    PullToRefreshBox(
        isRefreshing = state.loading,
        onRefresh = viewModel::refresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(bottom = bottom + 24.dp, top = 8.dp),
        ) {
            stickyHeader(key = "home-header") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .offset(y = headerOffset)
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = Dimens.screenPadding, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_norppa_logo),
                        contentDescription = "norppa",
                        modifier = Modifier
                            .height(34.dp)
                            .wrapContentWidth(Alignment.Start),
                    )
                    Text(
                        "norppa",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 10.dp),
                    )
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { actions.openSettings() }) {
                        Icon(Icons.Filled.Settings, contentDescription = "Settings", modifier = Modifier.size(22.dp))
                    }
                    IconButton(onClick = viewModel::refresh) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh", modifier = Modifier.size(22.dp))
                    }
                }
            }

            state.shelves.forEach { shelf ->
                item(key = "header-${shelf.key}") {
                    Spacer(Modifier.height(16.dp))
                    SectionHeader(shelf.title, subtitle = shelf.subtitle)
                }
                item(key = "shelf-${shelf.key}") {
                    when {
                        shelf.tracks.isNotEmpty() -> TrackShelf(
                            tracks = shelf.tracks,
                            onPlay = { index -> actions.play(shelf.tracks, index, true) },
                        )
                        shelf.playlists.isNotEmpty() -> PlaylistShelf(
                            playlists = shelf.playlists,
                            // "Discover with Stations" cards are stations in the official app: tapping
                            // one starts an endless mix, it does not open a fixed track list.
                            onOpen = if (shelf.key.startsWith(URN_ARTIST_STATIONS)) {
                                { key -> actions.openStation(key) }
                            } else {
                                actions.openPlaylist
                            },
                        )
                        else -> ArtistShelf(
                            artists = shelf.artists,
                            onOpen = actions.openArtist,
                        )
                    }
                }
            }

            if (state.loading && state.shelves.isEmpty()) {
                // Nothing to show yet: one clear indicator instead of the empty-state text that used to
                // flash here before the first request answered.
                item {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .fillParentMaxHeight(0.72f),
                        contentAlignment = Alignment.Center,
                    ) {
                        ExpressiveSpinner()
                    }
                }
            }
            if (!state.loading && state.shelves.isEmpty()) {
                item { EmptyState(state.message ?: "Nothing here yet") }
            }
        }
    }
}

private const val URN_ARTIST_STATIONS = "soundcloud:selections:artist-stations"
