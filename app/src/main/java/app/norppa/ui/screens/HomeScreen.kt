package app.norppa.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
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
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(viewModel: HomeViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val bottom = LocalBottomInset.current
    // enterAlways: the bar slides away on scroll down and returns on the first scroll up — the
    // standard M3 behaviour, which also hides it completely (unlike a hand-rolled offset).
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        // The tab bar and play bar are ours, already counted in LocalBottomInset — only the
        // status bar inset comes from the system here, so the bottom is not padded twice.
        contentWindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Top),
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(R.drawable.ic_norppa_logo),
                            contentDescription = null,
                            modifier = Modifier
                                .height(30.dp)
                                .wrapContentWidth(Alignment.Start),
                        )
                        Text(
                            "norppa",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 10.dp),
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { actions.openSettings() }) {
                        Icon(Icons.Filled.Settings, contentDescription = "Settings", modifier = Modifier.size(22.dp))
                    }

                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = state.loading && state.shelves.isNotEmpty(),
            onRefresh = viewModel::refresh,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .semantics {
                    if (state.shelves.isNotEmpty() && !state.loading) {
                        customActions = listOf(CustomAccessibilityAction("Refresh Home") {
                            viewModel.refresh()
                            true
                        })
                    }
                },
        ) {
            LazyColumn(
                // Without this the top bar's scrollBehavior never sees the scroll and stays put.
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = PaddingValues(bottom = bottom + 24.dp, top = 8.dp),
            ) {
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
                    item {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            EmptyState(state.message ?: "Nothing here yet")
                            TextButton(onClick = viewModel::refresh) { Text("Retry") }
                        }
                    }
                }
            }
        }
    }
}

private const val URN_ARTIST_STATIONS = "soundcloud:selections:artist-stations"
