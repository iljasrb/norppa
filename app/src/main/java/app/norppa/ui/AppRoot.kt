package app.norppa.ui

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.navigation.NavGraphBuilder
import app.norppa.ui.components.CoverOrigins
import app.norppa.ui.components.LocalCoverOrigins
import app.norppa.ui.components.LocalCoverSpace
import app.norppa.ui.components.LocalPageScope
import app.norppa.ui.components.isWide
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import android.net.Uri
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.model.TrackLinks
import app.norppa.data.remote.SessionStore
import app.norppa.data.repo.LinkTarget
import app.norppa.data.stats.SmartMix
import app.norppa.playback.PlaybackConnection
import app.norppa.ui.components.AddToPlaylistSheet
import app.norppa.ui.components.BottomSheet
import app.norppa.ui.components.BottomSheetState
import app.norppa.ui.components.COLLAPSED_ANCHOR
import app.norppa.ui.components.FrostDefaults
import app.norppa.ui.components.LocalTrackMenu
import app.norppa.ui.components.PlayerSheetSurface
import app.norppa.ui.components.TrackMenuSheet
import app.norppa.ui.components.frostSource
import app.norppa.ui.components.rememberBottomSheetState
import app.norppa.ui.components.rememberFrost
import app.norppa.ui.components.rememberFrostSource
import app.norppa.ui.components.shareLink
import app.norppa.ui.screens.DownloadsScreen
import app.norppa.ui.screens.FeedScreen
import app.norppa.ui.screens.FollowingScreen
import app.norppa.ui.screens.HistoryScreen
import app.norppa.ui.screens.HomeScreen
import app.norppa.ui.screens.LibraryScreen
import app.norppa.ui.screens.LikedTracksScreen
import app.norppa.ui.screens.LoginScreen
import app.norppa.ui.screens.OwnTracksScreen
import app.norppa.ui.screens.PlayerScreen
import app.norppa.ui.screens.PlaylistScreen
import app.norppa.ui.screens.PlaylistsScreen
import app.norppa.ui.screens.ProfileListScreen
import app.norppa.ui.screens.ProfileScreen
import app.norppa.ui.screens.ProfileSection
import app.norppa.ui.screens.ScrobbleHistoryScreen
import app.norppa.ui.screens.ScrobblingScreen
import app.norppa.ui.screens.SearchScreen
import app.norppa.ui.screens.SearchRequest
import app.norppa.ui.screens.SettingsScreen
import app.norppa.ui.screens.SettingsViewModel
import app.norppa.ui.screens.StatsScreen
import app.norppa.ui.screens.TrackMenuViewModel
import app.norppa.ui.theme.CoverTheme
import app.norppa.ui.theme.Dimens
import app.norppa.ui.theme.Motion

val LocalPlayback = staticCompositionLocalOf<PlaybackConnection> { error("no PlaybackConnection") }
val LocalSession = staticCompositionLocalOf<SessionStore> { error("no SessionStore") }

/** Padding a scrolling screen must leave at the bottom so its last row is not under the player. */
val LocalBottomInset = staticCompositionLocalOf { 0.dp }

class AppActions(
    /** tracks, start index, and whether the list is ad-hoc (a shelf, results) rather than a collection. */
    val play: (List<Track>, Int, Boolean) -> Unit,
    /** Tracks of a playlist, album or mix, which is remembered as what they were played from. */
    val playFrom: (Playlist, List<Track>, Int) -> Unit,
    val openPlayer: () -> Unit,
    val openPlaylist: (String) -> Unit,
    val openArtist: (Long) -> Unit,
    /** Open one collection of a profile: its uploads, playlists, reposts or likes. */
    val openProfileSection: (Long, ProfileSection) -> Unit,
    val openLiked: () -> Unit,
    val openHistory: () -> Unit,
    val openPlaylists: () -> Unit,
    val openDownloads: () -> Unit,
    val openFollowing: () -> Unit,
    val openStats: () -> Unit,
    val openMix: (SmartMix) -> Unit,
    /** The listener's own tracks with a tag. */
    val openTag: (String) -> Unit,
    /** Look something up on SoundCloud, in the Search tab. */
    val search: (SearchRequest) -> Unit,
    val openSettings: () -> Unit,
    /** Start an endless station from one of SoundCloud's "Discover with Stations" playlists. */
    val openStation: (String) -> Unit,
    val openLogin: () -> Unit,
    val addAccount: () -> Unit,
)

val LocalAppActions = staticCompositionLocalOf<AppActions> { error("no AppActions") }

/** Docked on the navigation bar, and drawn by the sheet, so that its shape and colour stay the same as it opens. */
private val BarCorner = Dimens.nowPlayingCorner

/** Which way a switch between two tabs goes along the tab bar, or null when it is not one. */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.tabDirection(): Int? {
    val from = tabs.indexOfFirst { it.route == initialState.destination.route }
    val to = tabs.indexOfFirst { it.route == targetState.destination.route }
    return if (from < 0 || to < 0) null else if (to >= from) 1 else -1
}

@OptIn(ExperimentalSharedTransitionApi::class)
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
    val playbackState by playback.nowPlaying.collectAsStateWithLifecycle()
    val notice by remember(playback) {
        playback.state.map { it.message to it.undo }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(null to null)

    val start = rememberSaveable { if (startSignedIn || startAsGuest) "home" else "login" }
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    // Tabs stay visible on detail screens too (album, playlist, artist, downloads, settings); only
    // the sign-in flow is chromeless.
    val onSignInPage = route == "login" || route == "reauth" || route == "addAccount"
    val showTabs = route != null && !onSignInPage
    val hasTrack by remember { derivedStateOf { playbackState.current != null } }
    val showingPlayer = !onSignInPage && hasTrack
    // The player is an overlay rather than a destination, so pulling it down reveals the screen underneath. The state
    // is created further down, where the window's height is known.
    var sheetState by remember { mutableStateOf<BottomSheetState?>(null) }
    var playerLinkId by remember { mutableStateOf<Long?>(null) }
    // The track whose long-press menu is open, and the one being filed into a playlist after it.
    var menuTrack by remember { mutableStateOf<Track?>(null) }
    var menuPlaylistTrack by remember { mutableStateOf<Track?>(null) }
    val menuViewModel: TrackMenuViewModel = hiltViewModel()
    val menuLikedIds by menuViewModel.likedIds.collectAsStateWithLifecycle()
    val menuRepostedIds by menuViewModel.repostedIds.collectAsStateWithLifecycle()
    val menuBlockedIds by menuViewModel.blockedIds.collectAsStateWithLifecycle()
    val menuDownloadStatuses by menuViewModel.downloadStatuses.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var searchFor by remember { mutableStateOf<SearchRequest?>(null) }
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
            playFrom = { playlist, tracks, index -> playback.play(tracks, index, from = playlist) },
            openPlayer = { sheetState?.expandSoft() },
            openPlaylist = { key -> nav.navigate("playlist/$key") },
            openArtist = { id -> nav.navigate("profile/$id") },
            openProfileSection = { id, section -> nav.navigate("profile/$id/${section.route}") },
            openLiked = { openCollection("liked") },
            openHistory = { nav.navigate("history") },
            openPlaylists = { nav.navigate("playlists") { launchSingleTop = true } },
            openDownloads = { nav.navigate("downloads") },
            openFollowing = { openCollection("following") },
            openStats = { nav.navigate("stats") },
            openMix = { mix -> nav.navigate("mix/${mix.route}") },
            openTag = { tag -> nav.navigate("tag/${Uri.encode(tag)}") },
            search = { query ->
                searchFor = query
                nav.navigate("search") {
                    popUpTo("home") { saveState = true }
                    launchSingleTop = true
                }
            },
            openSettings = { nav.navigate("settings") },
            openStation = { key -> playback.startStation(key) },
            openLogin = {
                afterSignIn = null
                nav.navigate("login") { launchSingleTop = true }
            },
            addAccount = { nav.navigate("addAccount") { launchSingleTop = true } },
        )
    }

    // What is open or kept behind a tab shows the profile it was opened by.
    val profile by session.profile.collectAsStateWithLifecycle()
    var shownProfile by rememberSaveable { mutableStateOf(profile) }
    LaunchedEffect(profile) {
        if (profile == shownProfile) return@LaunchedEffect
        shownProfile = profile
        tabs.forEach { nav.clearBackStack(it.route) }
        if (nav.currentDestination?.route == "login") return@LaunchedEffect
        nav.openAsRoot("home")
        nav.navigate("library") { launchSingleTop = true }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(signInRequired, onSignInPage) {
        if (!signInRequired || onSignInPage || !session.claimSignInNotice()) return@LaunchedEffect
        snackbarHostState.currentSnackbarData?.dismiss()
        val result = snackbarHostState.showSnackbar(
            message = "Sign in to SoundCloud again.",
            actionLabel = "Sign in",
            duration = SnackbarDuration.Long,
        )
        if (result == SnackbarResult.ActionPerformed) nav.navigate("reauth") { launchSingleTop = true }
    }
    LaunchedEffect(notice) {
        val message = notice.first ?: return@LaunchedEffect
        val undo = notice.second?.takeIf { it.message == message }
        val result = snackbarHostState.showSnackbar(
            message = message,
            actionLabel = undo?.let { "Undo" },
            duration = if (undo == null) SnackbarDuration.Short else SnackbarDuration.Long,
        )
        playback.consumeMessage()
        if (result == SnackbarResult.ActionPerformed) undo?.restore?.invoke()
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

    LaunchedEffect(sheetState, if (playerLinkId != null) playbackState.current?.id else null, playerLinkId) {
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
    // measured, not assumed — they also stand clear of the system gesture inset, and a bar placed
    // from an assumed height would overlap them.
    val density = LocalDensity.current
    var tabsHeight by remember { mutableStateOf(Dimens.navBarHeight) }
    // The bar's own footprint. The gap to the tabs is part of the tabs' measured height.
    val barSpace = if (showingPlayer) Dimens.nowPlayingBarHeight else 0.dp
    val wide = isWide()
    // At the side the tabs leave the bottom to the bar, which only has to clear the system's own.
    val systemBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val tabsSpace = if (!showTabs) 0.dp else if (wide) systemBottom + Dimens.floatingGap else tabsHeight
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
            val page = rememberFrostSource()
            val playerExpanded = state?.isExpanded == true
            val behindPlayer = if (playerExpanded) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier
            val origins = remember { CoverOrigins() }
            CompositionLocalProvider(LocalCoverOrigins provides origins) {
            SharedTransitionLayout(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val back = 1f - 0.06f * (state?.progress ?: 0f).coerceIn(0f, 1f)
                        scaleX = back
                        scaleY = back
                    }
                    .then(behindPlayer)
                    .frostSource(page, MaterialTheme.colorScheme.background),
            ) {
            CompositionLocalProvider(LocalCoverSpace provides this) {
            NavHost(
                navController = nav,
                startDestination = start,
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (wide) Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)) else Modifier)
                    .padding(start = if (wide && showTabs) Dimens.railWidth else 0.dp)
                    .blockLibraryRepeatTaps(nav),
                // Predictive back feeds the live gesture progress into these same transitions, so a
                // page follows your finger and then settles.
                enterTransition = { Motion.pageEnter(tabDirection() ?: 1) },
                exitTransition = { Motion.pageExit(tabDirection() ?: 1) },
                popEnterTransition = { Motion.pageEnter(tabDirection() ?: -1) },
                popExitTransition = { Motion.pageExit(tabDirection() ?: -1) },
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
                                if (session.loggedIn.value) nav.navigate(destination) { launchSingleTop = true }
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
                        renewing = true,
                    )
                }
                composable("addAccount") {
                    LoginScreen(
                        // The new profile puts Library in place of everything, this page included.
                        onSignedIn = { if (nav.currentDestination?.route == "addAccount") nav.popBackStack() },
                        onShown = onLoginScreenShown,
                        onBack = { nav.popBackStack() },
                    )
                }
                page("home") { HomeScreen() }
                page("feed") { FeedScreen() }
                page("search") { SearchScreen(request = searchFor, onRequestTaken = { searchFor = null }) }
                page("library") { LibraryScreen() }
                collectionPage("liked", nav) { LikedTracksScreen(onBack = { nav.popBackStack() }) }
                page("following") { FollowingScreen(onBack = { nav.popBackStack() }) }
                page("stats") { StatsScreen(onBack = { nav.popBackStack() }) }
                page("mix/{mix}") { OwnTracksScreen(onBack = { nav.popBackStack() }) }
                page("tag/{tag}") { OwnTracksScreen(onBack = { nav.popBackStack() }) }
                collectionPage("history", nav) { HistoryScreen(onBack = { nav.popBackStack() }) }
                collectionPage("playlists", nav) { PlaylistsScreen(onBack = { nav.popBackStack() }) }
                page("downloads") { DownloadsScreen(onBack = { nav.popBackStack() }) }
                page("settings/dj") {
                    app.norppa.ui.screens.AutoDjScreen(onBack = { nav.popBackStack() })
                }
                page("settings") {
                    SettingsScreen(
                        onBack = { nav.popBackStack() },
                        onPlayback = { nav.navigate("settings/playback") },
                        onPlayer = { nav.navigate("settings/player") },
                        onLibrary = { nav.navigate("settings/library") },
                        onScrobbling = { nav.navigate("scrobbling") },
                        onSignInAgain = if (signInRequired) {
                            { nav.navigate("reauth") { launchSingleTop = true } }
                        } else null,
                    )
                }
                settingsSection("playback", nav) { settings ->
                    app.norppa.ui.screens.PlaybackSettingsScreen(
                        onBack = { nav.popBackStack() },
                        onAutoDj = { nav.navigate("settings/dj") },
                        viewModel = settings,
                    )
                }
                settingsSection("player", nav) { settings ->
                    app.norppa.ui.screens.PlayerSettingsScreen(
                        onBack = { nav.popBackStack() },
                        viewModel = settings,
                    )
                }
                settingsSection("library", nav) { settings ->
                    app.norppa.ui.screens.LibrarySettingsScreen(
                        onBack = { nav.popBackStack() },
                        viewModel = settings,
                    )
                }
                page("scrobbling") {
                    ScrobblingScreen(
                        onBack = { nav.popBackStack() },
                        onHistory = { nav.navigate("scrobbling/history") },
                    )
                }
                page("scrobbling/history") { ScrobbleHistoryScreen(onBack = { nav.popBackStack() }) }
                page("playlist/{playlistKey}") { PlaylistScreen(onBack = { nav.popBackStack() }) }
                page("profile/{profileId}") { ProfileScreen(onBack = { nav.popBackStack() }) }
                page("profile/{profileId}/{section}") {
                    ProfileListScreen(onBack = { nav.popBackStack() })
                }
            }
            }
            }
            }

            // The strip under the tabs is too thin to read anything in, so the page ends softly there.
            if (showTabs && !wide) {
                val ground = MaterialTheme.colorScheme.background
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(tabsHeight / 2)
                        .background(Brush.verticalGradient(listOf(ground.copy(alpha = 0f), ground))),
                )
            }

            val openTab: (String) -> Unit = { target ->
            if (target == "home") {
                // A saved stack starting above Home may restore Library over it.
                if (nav.currentDestination?.route != "home" && !nav.popBackStack("home", false, saveState = true)) {
                    nav.openAsRoot("home")
                }
            } else if (tabs.none { it.route == route }) {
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
            if (showTabs && wide) {
                SideTabs(
                    current = route,
                    onSelect = openTab,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .then(behindPlayer)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Top))
                        .padding(bottom = bottomInset),
                )
            } else if (showTabs) {
                BottomTabs(
                    current = route,
                    page = page,
                    onSelect = openTab,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        // Out of the way downwards, before the player reaches them.
                        .graphicsLayer { translationY = size.height * 2f * (state?.progress ?: 0f).coerceIn(0f, 1f) }
                        .then(behindPlayer)
                        .onGloballyPositioned { tabsHeight = with(density) { it.size.height.toDp() } },
                )
            }

            // The surface itself: the bar when collapsed, the player when open, one tree either way.
            if (state != null) {
                val coverColour by menuViewModel.coverColour.collectAsStateWithLifecycle()
                val artwork by remember { derivedStateOf { playbackState.current?.artwork_url } }
                CoverTheme(artwork, coverColour) {
                BottomSheet(
                    state = state,
                    modifier = Modifier.fillMaxSize(),
                    collapsedHeaderHeight = state.collapsedBound,
                    collapsedCardHeight = Dimens.nowPlayingBarHeight,
                    collapsedCardMargin = Dimens.floatingMargin,
                    collapsedFrost = rememberFrost(page),
                    preserveContentWhenCollapsed = true,
                    morphCollapsedContainer = true,
                    isCollapsedContentClickable = false,
                    predictiveBack = true,
                    // The page steps back into the dark while the player comes over it.
                    background = {
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.5f)))
                    },
                    collapsedContent = {
                        // A card floating over the page, the same distance from the edges as the tabs.
                        Box(
                            Modifier
                                .align(Alignment.TopCenter)
                                .padding(horizontal = Dimens.floatingMargin)
                                .fillMaxWidth()
                                .height(Dimens.nowPlayingBarHeight),
                        ) {
                            PlayerSheetSurface(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .fillMaxWidth()
                                    .height(Dimens.nowPlayingBarHeight),
                                color = FrostDefaults.tint,
                                border = FrostDefaults.edge,
                                cornerRadius = BarCorner,
                                expressive = true,
                                elevation = 0.dp,
                                onClick = { state.expandSoft() },
                            ) {
                                NowPlayingBarContent(
                                    playback = playback,
                                    onToggle = playback::togglePlayPause,
                                    onNext = playback::next,
                                    onPrevious = playback::skipToPrevious,
                                    canGoForward = playback::canSkipToNext,
                                    canGoBack = playback::canSkipToPrevious,
                                )
                            }
                        }
                    },
                    content = {
                        PlayerScreen(
                            onBack = { state.collapseSoft() },
                            scroll = state.preUpPostDownNestedScrollConnection,
                            open = !state.isCollapsed,
                        )
                    },
                )
                }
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
                    // Only account actions require sign-in.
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
                    onAddToPlaylist = {
                        menuTrack = null
                        menuPlaylistTrack = target
                    },
                    onOpenArtist = target.user?.id?.takeIf { it != 0L }?.let { id ->
                        {
                            menuTrack = null
                            actions.openArtist(id)
                        }
                    },
                    onBlock = target.user?.id?.takeIf { it != 0L }?.let {
                        {
                            menuTrack = null
                            menuViewModel.toggleBlocked(target)
                        }
                    },
                    blocked = target.user?.id in menuBlockedIds,
                    onDismiss = { menuTrack = null },
                )
            }

            menuPlaylistTrack?.let { target ->
                AddToPlaylistSheet(target, onDismiss = { menuPlaylistTrack = null })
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

// A second tap on a Library card can land on a collection row. Use input timestamps
// so a long transition never delays the next tap after returning to Library.
private fun Modifier.blockLibraryRepeatTaps(nav: NavHostController) = pointerInput(nav) {
    var libraryDown: Long? = null
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val route = nav.currentDestination?.route
        val previous = libraryDown
        libraryDown = if (route == "library") down.uptimeMillis else null
        if (previous != null && down.uptimeMillis - previous <= viewConfiguration.doubleTapTimeoutMillis &&
            (route == "liked" || route == "playlists" || route == "history")
        ) {
            down.consume()
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }
}

// NavHost keeps the outgoing page above Library during a pop. Once Back commits,
// remove its rows so they cannot intercept taps on the cards underneath.
private fun NavGraphBuilder.collectionPage(
    route: String,
    nav: NavHostController,
    content: @Composable () -> Unit,
) = page(route) {
    val current by nav.currentBackStackEntryAsState()
    if (current?.destination?.route != "library") content()
}

/** A destination whose covers can fly to and from the pages next to it. */
internal fun NavGraphBuilder.page(route: String, content: @Composable () -> Unit) = composable(route) {
    CompositionLocalProvider(LocalPageScope provides this) { content() }
}

/** Keep pending settings writes alive when returning from a section. */
private fun NavGraphBuilder.settingsSection(
    section: String,
    nav: NavHostController,
    content: @Composable (SettingsViewModel) -> Unit,
) = composable("settings/$section") { entry ->
    val parent = remember(entry) { nav.getBackStackEntry("settings") }
    CompositionLocalProvider(LocalPageScope provides this) { content(hiltViewModel(parent)) }
}
