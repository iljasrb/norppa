package app.norppa.ui.screens

import app.norppa.ui.components.Posters
import app.norppa.ui.components.StationShelf
import androidx.compose.foundation.layout.Box
import app.norppa.ui.components.DailyPickCard
import androidx.compose.runtime.LaunchedEffect
import java.time.LocalDate
import kotlinx.coroutines.delay
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.R
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.LocalPlayback
import app.norppa.ui.components.ArtistShelf
import app.norppa.ui.components.LargeCovers
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.PlaylistShelf
import app.norppa.ui.components.RefreshBox
import app.norppa.ui.components.SectionHeader
import app.norppa.ui.components.SettingsButton
import app.norppa.ui.components.ShelvesSkeleton
import app.norppa.ui.components.TabHeader
import app.norppa.ui.components.TrackTiles
import app.norppa.ui.components.WideCards
import app.norppa.ui.theme.Dimens
import app.norppa.ui.theme.itemMotion

@Composable
fun HomeScreen(viewModel: HomeViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) {
        while (true) {
            viewModel.today.value = LocalDate.now()
            delay(60_000)
        }
    }
    val actions = LocalAppActions.current
    val playback = LocalPlayback.current
    val playbackState by playback.nowPlaying.collectAsStateWithLifecycle()
    val bottom = LocalBottomInset.current
    RefreshBox(
        refreshing = state.loading && state.shelves.isNotEmpty(),
        onRefresh = viewModel::refresh,
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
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
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = bottom + 24.dp),
        ) {
            item(key = "title") {
                TabHeader(
                    title = "norppa",
                    logo = {
                        Image(
                            painter = painterResource(R.drawable.ic_norppa_logo),
                            contentDescription = null,
                            modifier = Modifier.padding(end = 12.dp).height(28.dp),
                        )
                    },
                ) { SettingsButton(actions.openSettings) }
            }
            state.dailyPick?.let { track ->
                item(key = "daily-pick") {
                    val isCurrent = playbackState.current?.id == track.id
                    Box(itemMotion().padding(bottom = Dimens.shelfGap)) {
                        DailyPickCard(
                            track = track,
                            isPlaying = isCurrent && playbackState.isPlaying,
                            onPlay = { if (isCurrent) playback.togglePlayPause() else actions.play(listOf(track), 0, true) },
                        )
                    }
                }
            }
            state.shelves.forEachIndexed { index, shelf ->
                item(key = "header-${shelf.key}") {
                    SectionHeader(
                        shelf.title,
                        modifier = itemMotion().padding(top = if (index == 0) 0.dp else Dimens.shelfGap, bottom = 4.dp),
                    )
                }
                item(key = "shelf-${shelf.key}") {
                    when {
                        shelf.tracks.isNotEmpty() -> TrackTiles(
                            tracks = shelf.tracks,
                            onPlay = { index -> actions.play(shelf.tracks, index, true) },
                        )
                        // Their covers have the name on them.
                        (shelf.key.startsWith(URN_MIXES) || shelf.key.startsWith(URN_BUZZING)) && shelf.playlists.size > 2 ->
                            LargeCovers(shelf.playlists, actions.openPlaylist)
                        shelf.key.startsWith(URN_MADE_FOR_YOU) && shelf.playlists.size <= 3 && shelf.playlists.isNotEmpty() ->
                            WideCards(shelf.playlists, actions.openPlaylist)
                        // "Discover with Stations" cards are stations in the official app: tapping
                        // one starts an endless mix, it does not open a fixed track list.
                        shelf.key.startsWith(URN_ARTIST_STATIONS) && shelf.playlists.isNotEmpty() ->
                            StationShelf(shelf.playlists, actions.openStation)
                        (shelf.key.startsWith(URN_MORE) || shelf.key.startsWith(URN_CURATED)) && shelf.playlists.isNotEmpty() ->
                            Posters(shelf.playlists, actions.openPlaylist)
                        shelf.playlists.isNotEmpty() -> PlaylistShelf(shelf.playlists, actions.openPlaylist)
                        else -> ArtistShelf(
                            artists = shelf.artists,
                            onOpen = actions.openArtist,
                        )
                    }
                }
            }

            if (state.loading && state.shelves.isEmpty()) {
                item(key = "skeleton") { ShelvesSkeleton(itemMotion()) }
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

private const val URN_ARTIST_STATIONS = "soundcloud:selections:artist-stations"
private const val URN_BUZZING = "soundcloud:selections:buzzing"
private const val URN_CURATED = "soundcloud:selections:curated"
private const val URN_MORE = "soundcloud:selections:personalized-tracks"
private const val URN_MIXES = "soundcloud:selections:your-moods"
private const val URN_MADE_FOR_YOU = "soundcloud:selections:made-for-you"
