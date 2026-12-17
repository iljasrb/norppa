package app.norppa.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.norppa.data.model.Track
import app.norppa.data.model.TrackLinks
import app.norppa.data.remote.SessionStore
import app.norppa.data.repo.LinkTarget
import app.norppa.playback.PlaybackConnection
import app.norppa.ui.components.Artwork
import app.norppa.ui.components.BottomSheet
import app.norppa.ui.components.BottomSheetState
import app.norppa.ui.components.COLLAPSED_ANCHOR
import app.norppa.ui.components.AddToPlaylistDialog
import app.norppa.ui.components.LocalTrackMenu
import app.norppa.ui.components.PlayerSheetSurface
import app.norppa.ui.components.TrackMenuSheet
import app.norppa.ui.components.rememberBottomSheetState
import app.norppa.ui.components.shareLink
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
import app.norppa.ui.screens.ProfileListScreen
import app.norppa.ui.screens.ProfileScreen
import app.norppa.ui.screens.ProfileSection
import app.norppa.ui.screens.ScrobblingScreen
import app.norppa.ui.screens.SearchScreen
import app.norppa.ui.screens.TrackMenuViewModel
import app.norppa.ui.screens.SettingsScreen
import app.norppa.ui.theme.Dimens
import kotlinx.coroutines.delay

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
    /** Open one collection of a profile: its uploads, playlists, reposts or likes. */
    val openProfileSection: (Long, ProfileSection) -> Unit,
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

/**
 * The bar sits on the navigation bar, edge to edge, with only its top corners rounded — the shape a
 * sheet takes when it is docked rather than floating. It is drawn by the sheet, not beside it, so the
 * radius and the colour are the same object before and after the panel opens.
 *
 * It carries no elevation: a docked strip is part of the screen it is docked onto, and the shadow it
 * used to cast fell on nothing but the tab bar underneath it.
 */
private val BarCorner = Dimens.nowPlayingCorner

private data class Tab(val route: String, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

private val tabs = listOf(
    Tab("home", "Home", Icons.Filled.Home),
    Tab("feed", "Feed", Icons.Filled.Whatshot),
    Tab("search", "Search", Icons.Filled.Search),
    Tab("library", "Library", Icons.Filled.LibraryMusic),
)

private fun AnimatedContentTransitionScope<NavBackStackEntry>.isTabSwitch(): Boolean =
    tabs.any { it.route == initialState.destination.route } && tabs.any { it.route == targetState.destination.route }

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

    val start = rememberSaveable { if (startSignedIn || startAsGuest) "home" else "login" }
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    // Tabs stay visible on detail screens too (album, playlist, artist, downloads, settings); only
    // the sign-in flow is chromeless.
    val onSignInPage = route == "login" || route == "reauth"
    val showTabs = route != null && !onSignInPage
    val showingPlayer = !onSignInPage && playbackState.current != null
    // The player is an overlay rather than a nav destination: Home (or whichever screen you came
    // from) stays composed underneath, so pulling the player down reveals it instead of black.
    //
    // Opening and closing are one Animatable inside a [BottomSheetState], and every pixel of the
    // surface is a function of it. The state itself is created further down, where the height of the
    // window is known; this holder lets the actions above open the player before that.
    var sheetState by remember { mutableStateOf<BottomSheetState?>(null) }
    var playerLinkId by remember { mutableStateOf<Long?>(null) }
    // The track whose long-press menu is open, and the one being filed into a playlist after it.
    var menuTrack by remember { mutableStateOf<Track?>(null) }
    var menuPlaylistTrack by remember { mutableStateOf<Track?>(null) }
    val menuViewModel: TrackMenuViewModel = hiltViewModel()
    val menuPlaylists by menuViewModel.playlists.collectAsStateWithLifecycle()
    val menuLikedIds by menuViewModel.likedIds.collectAsStateWithLifecycle()
    val menuRepostedIds by menuViewModel.repostedIds.collectAsStateWithLifecycle()
    val menuDownloadStatuses by menuViewModel.downloadStatuses.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var afterSignIn by rememberSaveable { mutableStateOf<String?>(null) }
    val session = LocalSession.current
    val signInRequired by session.signInRequired.collectAsStateWithLifecycle()

    val actions = remember(nav, playback, session) {
        fun openCollection(target: String) {
            if (session.loggedIn.value) {
                nav.navigate(target) { launchSingleTop = true }
            } else {
                afterSignIn = target
                nav.navigate("login") { launchSingleTop = true }
            }
        }

        AppActions(
            play = { tracks, index, station -> playback.play(tracks, index, station) },
            openPlayer = { sheetState?.expandSoft() },
            openPlaylist = { key -> nav.navigate("playlist/$key") },
            openArtist = { id -> nav.navigate("profile/$id") },
            openProfileSection = { id, section -> nav.navigate("profile/$id/${section.route}") },
            openLiked = { openCollection("liked") },
            openHistory = { nav.navigate("history") },
            openPlaylists = { openCollection("playlists") },
            openDownloads = { nav.navigate("downloads") },
            openSettings = { nav.navigate("settings") },
            openStation = { key -> playback.startStation(key) },
            openLogin = {
                afterSignIn = null
                nav.navigate("login") { launchSingleTop = true }
            },
        )
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(signInRequired, onSignInPage) {
        if (!signInRequired || onSignInPage) return@LaunchedEffect
        snackbarHostState.currentSnackbarData?.dismiss()
        val result = snackbarHostState.showSnackbar(
            message = "Sign in to SoundCloud again.",
            actionLabel = "Sign in",
            duration = SnackbarDuration.Long,
        )
        if (result == SnackbarResult.ActionPerformed) nav.navigate("reauth") { launchSingleTop = true }
    }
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
        if (route == null || onSignInPage) return@LaunchedEffect
        when (target) {
            is LinkTarget.Track -> {
                // The player is the app's track screen; it is an overlay, so the link opens it over
                // whatever is underneath, and back closes it the way it always does. The queue
                // follows the station-mode setting exactly like a row tap does.
                playerLinkId = target.track.id
                playback.play(listOf(target.track), 0, asStation = true)
            }
            is LinkTarget.Artist -> nav.openAsRoot("profile/${target.id}")
            is LinkTarget.Playlist -> nav.openAsRoot("playlist/${target.key}")
        }
        deepLinks.consumeTarget()
    }

    LaunchedEffect(sheetState, playbackState.current?.id, playerLinkId) {
        val linkId = playerLinkId ?: return@LaunchedEffect
        val player = sheetState
        if (player != null && playbackState.current?.id == linkId) {
            player.expandSoft()
            playerLinkId = null
        }
    }

    LaunchedEffect(deepLink.message) {
        val message = deepLink.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        deepLinks.consumeMessage()
    }

    // What every list must leave clear: the tabs, and the bar above them. The tabs' real height is
    // measured, not assumed — a NavigationBar also takes the system gesture inset, and if the bar
    // is placed from the assumed 80dp it ends up overlapping the top of the real one.
    val density = LocalDensity.current
    var tabsHeight by remember { mutableStateOf(Dimens.navBarHeight) }
    // The bar's own footprint. It sits directly on the measured tab bar — no gap, no overlap.
    val barSpace = if (showingPlayer) Dimens.nowPlayingBarHeight else 0.dp
    val tabsSpace = if (showTabs) tabsHeight else 0.dp
    val bottomInset: Dp = tabsSpace + barSpace

    CompositionLocalProvider(
        LocalAppActions provides actions,
        LocalBottomInset provides bottomInset,
        // Every list's rows hand their long press here; see [LocalTrackMenu].
        LocalTrackMenu provides { track -> menuTrack = track },
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // One state for the whole surface: collapsedBound is the bar's footprint (its own height
            // plus the tabs it sits on), expandedBound is the window. It is not dismissible, because
            // closing the player means going back to the bar, never throwing the track away.
            val state = if (showingPlayer) {
                rememberBottomSheetState(
                    dismissedBound = 0.dp,
                    collapsedBound = tabsSpace + barSpace,
                    expandedBound = maxHeight,
                    initialAnchor = COLLAPSED_ANCHOR,
                    isDismissible = false,
                )
            } else {
                null
            }
            SideEffect { sheetState = state }
            val playerExpanded = state?.isExpanded == true
            val behindPlayer = if (playerExpanded) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier
            NavHost(
                navController = nav,
                startDestination = start,
                modifier = Modifier.fillMaxSize().then(behindPlayer),
                // Predictive back feeds the live gesture progress into these same transitions, so a
                // page follows your finger and then settles. Small offsets on purpose: a full-width
                // push reads as sluggish next to the system's own app-open animation.
                enterTransition = {
                    if (isTabSwitch()) fadeIn(tween(180, delayMillis = 30))
                    else slideInHorizontally(tween(220)) { it / 8 } + fadeIn(tween(220))
                },
                exitTransition = {
                    if (isTabSwitch()) fadeOut(tween(100))
                    else slideOutHorizontally(tween(220)) { -it / 24 } + fadeOut(tween(160))
                },
                popEnterTransition = {
                    if (isTabSwitch()) fadeIn(tween(180, delayMillis = 30))
                    else slideInHorizontally(tween(220)) { -it / 24 } + fadeIn(tween(220))
                },
                popExitTransition = {
                    if (isTabSwitch()) fadeOut(tween(100))
                    else slideOutHorizontally(tween(220)) { it / 8 } + fadeOut(tween(160))
                },
            ) {
                composable("login") {
                    LoginScreen(
                        onSignedIn = {
                            val destination = afterSignIn
                            afterSignIn = null
                            nav.navigate("home") {
                                popUpTo(nav.graph.id) { inclusive = false }
                                launchSingleTop = true
                            }
                            if (destination != null) {
                                nav.navigate("library") { launchSingleTop = true }
                                if (!session.guest) nav.navigate(destination) { launchSingleTop = true }
                            }
                        },
                        onShown = onLoginScreenShown,
                    )
                }
                composable("reauth") {
                    LoginScreen(
                        onSignedIn = { nav.popBackStack() },
                        onShown = onLoginScreenShown,
                        onBack = { nav.popBackStack() },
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
                        onSignInAgain = if (signInRequired) {
                            { nav.navigate("reauth") { launchSingleTop = true } }
                        } else null,
                    )
                }
                composable("scrobbling") { ScrobblingScreen(onBack = { nav.popBackStack() }) }
                composable("playlist/{playlistKey}") { PlaylistScreen(onBack = { nav.popBackStack() }) }
                composable("profile/{profileId}") { ProfileScreen(onBack = { nav.popBackStack() }) }
                composable("profile/{profileId}/{section}") {
                    ProfileListScreen(onBack = { nav.popBackStack() })
                }
            }

            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .then(behindPlayer)
                    .onGloballyPositioned { tabsHeight = with(density) { it.size.height.toDp() } },
            ) {
                if (showTabs) {
                    BottomTabs(current = route) { target ->
                        if (tabs.none { it.route == route }) {
                            // Return to the requested tab's existing entry when it opened this detail.
                            if (!nav.popBackStack(target, inclusive = false)) {
                                if (!nav.popBackStack("home", inclusive = false)) nav.openAsRoot("home")
                                if (target != "home") {
                                    nav.navigate(target) {
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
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

            // The surface itself: the bar when collapsed, the player when open, one tree either way.
            if (state != null) {
                BottomSheet(
                    state = state,
                    modifier = Modifier.fillMaxSize(),
                    collapsedHeaderHeight = state.collapsedBound,
                    collapsedCardHeight = Dimens.nowPlayingBarHeight,
                    preserveContentWhenCollapsed = true,
                    morphCollapsedContainer = true,
                    isCollapsedContentClickable = false,
                    predictiveBack = true,
                    collapsedContent = {
                        // The old docked bar: full width, only the top corners rounded, its bottom
                        // edge exactly on the measured top edge of the tab bar.
                        Box(
                            Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .height(Dimens.nowPlayingBarHeight),
                        ) {
                            PlayerSheetSurface(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .fillMaxWidth()
                                    .height(Dimens.nowPlayingBarHeight),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                cornerRadius = BarCorner,
                                bottomCornerRadius = 0.dp,
                                expressive = true,
                                elevation = 0.dp,
                                onClick = { state.expandSoft() },
                            ) {
                                NowPlayingBarContent(
                                    state = playbackState,
                                    onToggle = playback::togglePlayPause,
                                    onNext = playback::next,
                                )
                            }
                        }
                    },
                    content = {
                        PlayerScreen(
                            onBack = { state.collapseSoft() },
                            scroll = state.preUpPostDownNestedScrollConnection,
                        )
                    },
                )
            }
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .then(
                        if (playerExpanded) Modifier.navigationBarsPadding()
                        else Modifier.padding(bottom = bottomInset),
                    )
                    .padding(bottom = 8.dp, start = 16.dp, end = 16.dp),
            )

            // What a long press on a track offers, over whichever screen it came from: the menu is
            // about a row that is still on screen underneath, so it opens above the whole app.
            menuTrack?.let { target ->
                TrackMenuSheet(
                    track = target,
                    onPlayNext = {
                        menuTrack = null
                        playback.playNext(target)
                    },
                    onAddToQueue = {
                        menuTrack = null
                        playback.addToQueue(target)
                    },
                    onPlayNow = {
                        menuTrack = null
                        // The same decision a row tap makes: with station mode on, this seeds a
                        // station; with it off, the queue is the one track.
                        playback.play(listOf(target), 0, asStation = true)
                    },
                    onStartStation = {
                        menuTrack = null
                        playback.startTrackStation(target)
                    },
                    // Write actions are hidden for guests, the same gate add-to-playlist uses;
                    // download and share are local or read-only, so they stay for everyone.
                    onLike = if (session.loggedIn.value) {
                        { menuTrack = null; menuViewModel.toggleLike(target) }
                    } else {
                        null
                    },
                    liked = target.id in menuLikedIds,
                    onRepost = if (session.loggedIn.value) {
                        { menuTrack = null; menuViewModel.toggleRepost(target) }
                    } else {
                        null
                    },
                    reposted = target.id in menuRepostedIds,
                    onDownload = {
                        menuTrack = null
                        if (menuDownloadStatuses[target.id]?.isComplete == true) {
                            menuViewModel.removeDownload(target.id)
                        } else {
                            menuViewModel.download(target)
                        }
                    },
                    downloaded = menuDownloadStatuses[target.id]?.isComplete == true,
                    onShare = TrackLinks.permalink(target)?.let { url ->
                        { menuTrack = null; shareLink(context, url, target.title) }
                    },
                    onAddToPlaylist = if (session.loggedIn.value) {
                        {
                            menuTrack = null
                            menuPlaylistTrack = target
                            menuViewModel.loadPlaylists()
                        }
                    } else {
                        null
                    },
                    onOpenArtist = target.user?.id?.takeIf { it != 0L }?.let { id ->
                        {
                            menuTrack = null
                            actions.openArtist(id)
                        }
                    },
                    onDismiss = { menuTrack = null },
                )
            }

            menuPlaylistTrack?.let { target ->
                AddToPlaylistDialog(
                    playlists = menuPlaylists,
                    onDismiss = { menuPlaylistTrack = null },
                    onPick = { playlist ->
                        menuPlaylistTrack = null
                        menuViewModel.addToPlaylist(playlist, target)
                    },
                    onCreate = { title ->
                        menuPlaylistTrack = null
                        menuViewModel.createPlaylistWith(title, target)
                    },
                )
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
                icon = { Icon(tab.icon, contentDescription = null) },
                label = { Text(tab.label, style = MaterialTheme.typography.labelSmall) },
            )
        }
    }
}

/**
 * The bar as it looks on its own: cover, words, play and next, and the one progress line. The card
 * it sits in is provided by the sheet — the same card that becomes the player.
 */
@Composable
private fun NowPlayingBarContent(
    state: app.norppa.playback.PlaybackUiState,
    onToggle: () -> Unit,
    onNext: () -> Unit,
) {
    val track = state.current ?: return
    val fraction = if (state.durationMs > 0) {
        (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }
    // The player reports its position twice a second; the fill is animated across one tick so the
    // bar creeps instead of stepping. Nothing animates on its own — no loop, no idle work.
    val played by animateFloatAsState(
        targetValue = fraction,
        animationSpec = tween(durationMillis = 520, easing = LinearEasing),
        label = "nowPlayingPlayed",
    )

    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxSize()
                .padding(start = 14.dp, end = 12.dp, top = 8.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedContent(
                targetState = track.id,
                modifier = Modifier.size(Dimens.nowPlayingCover),
                transitionSpec = { barCrossfade() },
                label = "nowPlayingCover",
            ) { id ->
                val shown = state.queue.firstOrNull { it.id == id } ?: track
                Artwork(
                    shown.artwork_url,
                    Dimens.nowPlayingCover,
                    radius = Dimens.nowPlayingCoverCorner,
                )
            }
            Spacer(Modifier.width(10.dp))
            AnimatedContent(
                targetState = track.id,
                modifier = Modifier.weight(1f),
                transitionSpec = { barCrossfade() },
                label = "nowPlayingTitle",
            ) { id ->
                val shown = state.queue.firstOrNull { it.id == id } ?: track
                Column {
                    Text(
                        shown.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        shown.artist,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            NowPlayingControls(
                playWhenReady = state.playWhenReady,
                buffering = state.buffering,
                onToggle = onToggle,
                onNext = onNext,
            )
        }
        // The one progress line, on the card's bottom edge, where a bar's progress belongs.
        PlayedLine(
            played,
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .semantics {
                    if (state.durationMs > 0) progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                },
        )
    }
}

@Composable
private fun NowPlayingControls(
    playWhenReady: Boolean,
    buffering: Boolean,
    onToggle: () -> Unit,
    onNext: () -> Unit,
) {
    val play = remember { MutableInteractionSource() }
    val next = remember { MutableInteractionSource() }
    val playPressed by play.collectIsPressedAsState()
    val nextPressed by next.collectIsPressedAsState()
    var clicked by remember { mutableStateOf<MutableInteractionSource?>(null) }
    var clickSequence by remember { mutableIntStateOf(0) }
    LaunchedEffect(clickSequence) {
        if (clicked != null) {
            if (coroutineContext[MotionDurationScale]?.scaleFactor != 0f) delay(180)
            clicked = null
        }
    }
    val active = when {
        playPressed -> play
        nextPressed -> next
        else -> clicked
    }
    val minWidth = Dimens.nowPlayingButton
    val maxWidth = minWidth + 16.dp
    val playWidth = animateDpAsState(
        targetValue = when (active) {
            play -> maxWidth
            next -> minWidth
            else -> minWidth + 8.dp
        },
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 500f),
        label = "Mini-player control width",
    )
    fun activate(source: MutableInteractionSource, action: () -> Unit) {
        clicked = source
        clickSequence++
        action()
    }

    val playLabel = if (playWhenReady) "Pause" else "Play"
    val loading = buffering && playWhenReady
    val playSize = playWidth.value.coerceIn(minWidth, maxWidth)
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(
            onClick = { activate(play, onToggle) },
            interactionSource = play,
            modifier = Modifier.size(playSize, minWidth).semantics {
                contentDescription = playLabel
                if (loading) stateDescription = "Buffering"
            },
            shape = RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp, topEnd = 8.dp, bottomEnd = 8.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                AnimatedContent(
                    targetState = playWhenReady.takeUnless { loading },
                    modifier = Modifier.clearAndSetSemantics {},
                    contentAlignment = Alignment.Center,
                    transitionSpec = { barGlyphMorph() },
                    label = "Mini-player playback icon",
                ) { playing ->
                    if (playing == null) {
                        CircularProgressIndicator(
                            Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    } else {
                        Icon(
                            if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            }
        }
        Surface(
            onClick = { activate(next, onNext) },
            interactionSource = next,
            modifier = Modifier.size(minWidth + maxWidth - playSize, minWidth).semantics { contentDescription = "Next" },
            shape = RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp, topEnd = 24.dp, bottomEnd = 24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.SkipNext, contentDescription = null, modifier = Modifier.size(24.dp))
            }
        }
    }
}

/** The one progress indicator, sitting on the card's bottom edge: 3dp tall, both ends rounded. */
@Composable
private fun PlayedLine(fraction: Float, modifier: Modifier = Modifier) {
    val played = MaterialTheme.colorScheme.primary
    val unplayed = MaterialTheme.colorScheme.surfaceContainerHighest
    Canvas(
        modifier
            .height(3.dp)
            .padding(horizontal = 2.dp),
    ) {
        val radius = CornerRadius(size.height / 2f, size.height / 2f)
        drawRoundRect(color = unplayed, cornerRadius = radius, size = size)
        drawRoundRect(
            color = played,
            cornerRadius = radius,
            size = Size(size.width * fraction.coerceIn(0f, 1f), size.height),
        )
    }
}

/** A track change fades rather than pops, on the bar's cover and its words alike. */
private fun barCrossfade(): ContentTransform = ContentTransform(
    targetContentEnter = fadeIn(tween(220)),
    initialContentExit = fadeOut(tween(140)),
    sizeTransform = SizeTransform(clip = false),
)

/** The play/pause glyph changes size as well as shape, on a spring, so the tap feels physical. */
private fun barGlyphMorph(): ContentTransform = ContentTransform(
    targetContentEnter = scaleIn(
        animationSpec = spring(dampingRatio = 0.5f, stiffness = 700f),
        initialScale = 0.6f,
    ) + fadeIn(tween(90)),
    initialContentExit = scaleOut(
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 700f),
        targetScale = 0.6f,
    ) + fadeOut(tween(90)),
    sizeTransform = SizeTransform(
        clip = false,
        sizeAnimationSpec = { _, _ -> spring(dampingRatio = 0.7f, stiffness = 520f) },
    ),
)
