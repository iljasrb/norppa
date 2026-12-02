package app.norppa.ui

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.norppa.data.model.Track
import app.norppa.data.remote.SessionStore
import app.norppa.data.repo.LinkTarget
import app.norppa.playback.PlaybackConnection
import app.norppa.ui.components.Artwork
import app.norppa.ui.screens.ArtistScreen
import app.norppa.ui.screens.DownloadsScreen
import app.norppa.ui.screens.FeedScreen
import app.norppa.ui.screens.HistoryScreen
import app.norppa.ui.screens.HomeScreen
import app.norppa.ui.screens.LibraryScreen
import app.norppa.ui.screens.LikedTracksScreen
import app.norppa.ui.screens.LoginScreen
import app.norppa.ui.screens.PlayerScreen
import app.norppa.ui.screens.PlaylistScreen
import app.norppa.ui.screens.PlaylistsScreen
import app.norppa.ui.screens.SearchScreen
import app.norppa.ui.screens.ScrobblingScreen
import app.norppa.ui.screens.SettingsScreen
import app.norppa.ui.theme.Dimens

val LocalPlayback = staticCompositionLocalOf<PlaybackConnection> { error("no PlaybackConnection") }
val LocalSession = staticCompositionLocalOf<SessionStore> { error("no SessionStore") }

/** Padding a scrolling screen must leave at the bottom so its last row is not under the player. */
val LocalBottomInset = staticCompositionLocalOf { 0.dp }

class AppActions(
    /** tracks, start index, and whether the list is ad-hoc (a shelf, results) rather than a collection. */
    val play: (List<Track>, Int, Boolean) -> Unit,
    val openPlayer: () -> Unit,
    val openPlaylist: (String) -> Unit,
    val openArtist: (Long) -> Unit,
    val openLiked: () -> Unit,
    val openHistory: () -> Unit,
    val openPlaylists: () -> Unit,
    val openDownloads: () -> Unit,
    val openSettings: () -> Unit,
    /** Start an endless station from one of SoundCloud's "Discover with Stations" playlists. */
    val openStation: (String) -> Unit,
    val openLogin: () -> Unit,
)

val LocalAppActions = staticCompositionLocalOf<AppActions> { error("no AppActions") }

private data class Tab(val route: String, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

private val tabs = listOf(
    Tab("home", "Home", Icons.Filled.Home),
    Tab("feed", "Feed", Icons.Filled.Whatshot),
    Tab("search", "Search", Icons.Filled.Search),
    Tab("library", "Library", Icons.Filled.LibraryMusic),
)

@Composable
fun AppRoot(
    startSignedIn: Boolean,
    startAsGuest: Boolean,
    /** The soundcloud.com address the activity was opened with, if it was opened with one. */
    link: String?,
    onLoginScreenShown: () -> Unit,
    /** Called once [link] has been handed over, so the same link tapped again is a new request. */
    onLinkTaken: () -> Unit = {},
    deepLinks: DeepLinkViewModel = hiltViewModel(),
) {
    val nav = rememberNavController()
    val playback = LocalPlayback.current
    val playbackState by playback.state.collectAsStateWithLifecycle()

    val start = if (startSignedIn || startAsGuest) "home" else "login"
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    // Tabs stay visible on detail screens too (album, playlist, artist, downloads, settings); only
    // the sign-in flow is chromeless.
    val showTabs = route != null && route != "login"
    val showingPlayer = playbackState.current != null
    // The player is an overlay rather than a nav destination: Home (or whichever screen you came
    // from) stays composed underneath, so pulling the player down reveals it instead of black.
    var playerOpen by rememberSaveable { mutableStateOf(false) }

    val actions = remember(nav) {
        AppActions(
            play = { tracks, index, station -> playback.play(tracks, index, station) },
            openPlayer = { playerOpen = true },
            openPlaylist = { key -> nav.navigate("playlist/$key") },
            openArtist = { id -> nav.navigate("artist/$id") },
            openLiked = { nav.navigate("liked") },
            openHistory = { nav.navigate("history") },
            openPlaylists = { nav.navigate("playlists") },
            openDownloads = { nav.navigate("downloads") },
            openSettings = { nav.navigate("settings") },
            openStation = { key -> playback.startStation(key) },
            openLogin = { nav.navigate("login") },
        )
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(playbackState.message) {
        val message = playbackState.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        playback.consumeMessage()
    }

    val deepLink by deepLinks.state.collectAsStateWithLifecycle()

    // Parsing, resolving and saying why something cannot be opened all happen in the view model,
    // which keeps the activity down to handing over an address.
    LaunchedEffect(link) {
        val address = link ?: return@LaunchedEffect
        deepLinks.open(address)
        onLinkTaken()
    }

    LaunchedEffect(deepLink.target, route) {
        val target = deepLink.target ?: return@LaunchedEffect
        // A link that arrives before sign-in waits: signing in replaces the whole stack, so opening
        // it now would only be undone a moment later. This effect runs again on the new route.
        if (route == null || route == "login") return@LaunchedEffect
        when (target) {
            is LinkTarget.Track -> {
                // The player is the app's track screen; it is an overlay, so the link opens it over
                // whatever is underneath, and back closes it the way it always does.
                playback.play(listOf(target.track), 0)
                playerOpen = true
            }
            is LinkTarget.Artist -> nav.openAsRoot("artist/${target.id}")
            is LinkTarget.Playlist -> nav.openAsRoot("playlist/${target.key}")
        }
        deepLinks.consumeTarget()
    }

    LaunchedEffect(deepLink.message) {
        val message = deepLink.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        deepLinks.consumeMessage()
    }

    val bottomInset: Dp = (if (showTabs) Dimens.navBarHeight else 0.dp) +
        if (showingPlayer && !playerOpen) Dimens.miniPlayerHeight else 0.dp

    CompositionLocalProvider(LocalAppActions provides actions, LocalBottomInset provides bottomInset) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            NavHost(
                navController = nav,
                startDestination = start,
                modifier = Modifier.fillMaxSize(),
                // Predictive back feeds the live gesture progress into these same transitions, so a
                // page follows your finger and then settles. Small offsets on purpose: a full-width
                // push reads as sluggish next to the system's own app-open animation.
                enterTransition = {
                    slideInHorizontally(tween(220)) { it / 8 } + fadeIn(tween(220))
                },
                exitTransition = {
                    slideOutHorizontally(tween(220)) { -it / 24 } + fadeOut(tween(160))
                },
                popEnterTransition = {
                    slideInHorizontally(tween(220)) { -it / 24 } + fadeIn(tween(220))
                },
                popExitTransition = {
                    slideOutHorizontally(tween(220)) { it / 8 } + fadeOut(tween(160))
                },
            ) {
                composable("login") {
                    LoginScreen(
                        onSignedIn = {
                            // Whatever route got us here (first launch or the guest panel in
                            // Library), land on Home with nothing stale underneath.
                            nav.navigate("home") {
                                popUpTo(nav.graph.id) { inclusive = false }
                                launchSingleTop = true
                            }
                        },
                        onShown = onLoginScreenShown,
                    )
                }
                composable("home") { HomeScreen() }
                composable("feed") { FeedScreen() }
                composable("search") { SearchScreen() }
                composable("library") { LibraryScreen() }
                composable("liked") { LikedTracksScreen(onBack = { nav.popBackStack() }) }
                composable("history") { HistoryScreen(onBack = { nav.popBackStack() }) }
                composable("playlists") { PlaylistsScreen(onBack = { nav.popBackStack() }) }
                composable("downloads") { DownloadsScreen(onBack = { nav.popBackStack() }) }
                composable("settings") {
                    SettingsScreen(
                        onBack = { nav.popBackStack() },
                        onScrobbling = { nav.navigate("scrobbling") },
                    )
                }
                composable("scrobbling") { ScrobblingScreen(onBack = { nav.popBackStack() }) }
                composable("playlist/{playlistKey}") { PlaylistScreen(onBack = { nav.popBackStack() }) }
                composable("artist/{artistId}") { ArtistScreen(onBack = { nav.popBackStack() }) }
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottomInset + 8.dp, start = 16.dp, end = 16.dp),
            )

            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
            ) {
                if (showingPlayer && !playerOpen) {
                    MiniPlayer(
                        state = playbackState,
                        onExpand = { playerOpen = true },
                        onToggle = playback::togglePlayPause,
                        onNext = playback::next,
                    )
                }
                if (showTabs) {
                    BottomTabs(current = route) { target ->
                        if (tabs.none { it.route == route }) {
                            // A detail page (album, playlist, artist, settings) is not a tab: drop
                            // back to Home first, then land on the requested tab. Save/restore state
                            // here would restore the very page we are trying to leave.
                            nav.popBackStack("home", inclusive = false)
                            if (target != "home") {
                                nav.navigate(target) { launchSingleTop = true }
                            }
                        } else {
                            nav.navigate(target) {
                                popUpTo("home") { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    }
                }
            }

            if (playerOpen) {
                PlayerScreen(onBack = { playerOpen = false })
            }
        }
        }
    }
}

/**
 * A link opens straight onto what it names. Everything already on the stack goes, including Home,
 * so back leaves the app instead of handing you a screen you never visited.
 */
private fun NavHostController.openAsRoot(route: String) {
    navigate(route) {
        popUpTo(graph.id) { inclusive = true }
        launchSingleTop = true
    }
}

@Composable
private fun BottomTabs(current: String?, onSelect: (String) -> Unit) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        tabs.forEach { tab ->
            NavigationBarItem(
                selected = current == tab.route,
                onClick = { if (current != tab.route) onSelect(tab.route) },
                icon = { Icon(tab.icon, contentDescription = tab.label) },
                label = { Text(tab.label, style = MaterialTheme.typography.labelSmall) },
            )
        }
    }
}

@Composable
private fun MiniPlayer(
    state: app.norppa.playback.PlaybackUiState,
    onExpand: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
) {
    val track = state.current ?: return
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onExpand),
    ) {
        Column {
            val progress = if (state.durationMs > 0) {
                (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
            } else 0f
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = Color.Transparent,
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(Dimens.miniPlayerHeight)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Artwork(track.artwork_url, 44.dp, radius = 8.dp, icon = Icons.Filled.Album)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        track.title,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        track.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onToggle, modifier = Modifier.size(44.dp)) {
                    Icon(
                        if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (state.isPlaying) "Pause" else "Play",
                        modifier = Modifier.size(28.dp),
                    )
                }
                IconButton(onClick = onNext, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "Next")
                }
            }
        }
    }
}
