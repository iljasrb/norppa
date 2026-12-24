package app.norppa.ui

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onPlaced
import androidx.navigation.NavGraphBuilder
import app.norppa.ui.components.CoverOrigins
import app.norppa.ui.components.LocalCoverOrigins
import app.norppa.ui.components.LocalCoverSpace
import app.norppa.ui.components.LocalPageScope
import app.norppa.ui.components.isWide
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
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
import app.norppa.ui.components.AddToPlaylistDialog
import app.norppa.ui.components.Artwork
import app.norppa.ui.components.BottomSheet
import app.norppa.ui.components.BottomSheetState
import app.norppa.ui.components.COLLAPSED_ANCHOR
import app.norppa.ui.components.FrostDefaults
import app.norppa.ui.components.FrostSource
import app.norppa.ui.components.Haptic
import app.norppa.ui.components.LocalTrackMenu
import app.norppa.ui.components.PlayerSheetSurface
import app.norppa.ui.components.TrackMenuSheet
import app.norppa.ui.components.TrackStrip
import app.norppa.ui.components.collectIsHeldAsState
import app.norppa.ui.components.frostSource
import app.norppa.ui.components.frosted
import app.norppa.ui.components.neighbours
import app.norppa.ui.components.pressScale
import app.norppa.ui.components.rememberBottomSheetState
import app.norppa.ui.components.rememberFrost
import app.norppa.ui.components.rememberFrostSource
import app.norppa.ui.components.rememberHaptics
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
import app.norppa.ui.screens.SettingsScreen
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
    val search: (String) -> Unit,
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
    val menuBlockedIds by menuViewModel.blockedIds.collectAsStateWithLifecycle()
    val menuDownloadStatuses by menuViewModel.downloadStatuses.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var searchFor by remember { mutableStateOf<String?>(null) }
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
            openPlaylists = { openCollection("playlists") },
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
                    .padding(start = if (wide && showTabs) Dimens.railWidth else 0.dp),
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
                page("home") { HomeScreen() }
                page("feed") { FeedScreen() }
                page("search") { SearchScreen(request = searchFor, onRequestTaken = { searchFor = null }) }
                page("library") { LibraryScreen() }
                page("liked") { LikedTracksScreen(onBack = { nav.popBackStack() }) }
                page("following") { FollowingScreen(onBack = { nav.popBackStack() }) }
                page("stats") { StatsScreen(onBack = { nav.popBackStack() }) }
                page("mix/{mix}") { OwnTracksScreen(onBack = { nav.popBackStack() }) }
                page("tag/{tag}") { OwnTracksScreen(onBack = { nav.popBackStack() }) }
                page("history") { HistoryScreen(onBack = { nav.popBackStack() }) }
                page("playlists") { PlaylistsScreen(onBack = { nav.popBackStack() }) }
                page("downloads") { DownloadsScreen(onBack = { nav.popBackStack() }) }
                page("settings") {
                    SettingsScreen(
                        onBack = { nav.popBackStack() },
                        onScrobbling = { nav.navigate("scrobbling") },
                        onSignInAgain = if (signInRequired) {
                            { nav.navigate("reauth") { launchSingleTop = true } }
                        } else null,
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
                CoverTheme(playbackState.current?.artwork_url, coverColour) {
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

/**
 * The pill of the open tab. There is one, and it glides from tab to tab; on a page that belongs to
 * none of them it fades, and comes back where it is next needed.
 */
@Stable
private class TabPill {
    val bounds = mutableStateMapOf<Int, Rect>()
    val at = Animatable(0f)
    val shown = Animatable(0f)

    fun Modifier.drawsPill(colour: Color): Modifier = drawBehind {
        val from = bounds[floor(at.value).toInt().coerceIn(tabs.indices)] ?: return@drawBehind
        val to = bounds[ceil(at.value).toInt().coerceIn(tabs.indices)] ?: return@drawBehind
        val rect = lerp(from, to, at.value - floor(at.value))
        drawRoundRect(
            colour.copy(alpha = shown.value.coerceIn(0f, 1f)),
            rect.topLeft,
            rect.size,
            CornerRadius(rect.minDimension / 2),
        )
    }

    fun Modifier.standsAt(index: Int): Modifier = onPlaced { bounds[index] = it.boundsInParent() }
}

@Composable
private fun rememberTabPill(current: String?): TabPill {
    val pill = remember { TabPill() }
    val index = tabs.indexOfFirst { it.route == current }
    LaunchedEffect(index) {
        if (index < 0) {
            pill.shown.animateTo(0f, Motion.fastEffects())
        } else {
            if (pill.shown.value == 0f) pill.at.snapTo(index.toFloat())
            launch { pill.shown.animateTo(1f, Motion.effects()) }
            pill.at.animateTo(index.toFloat(), Motion.spatial())
        }
    }
    return pill
}

/** The tabs as a floating toolbar of frosted glass: icons, and the open tab as a pill with its name in it. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BottomTabs(current: String?, page: FrostSource, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    val pill = rememberTabPill(current)
    HorizontalFloatingToolbar(
        expanded = true,
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = Dimens.floatingMargin, vertical = Dimens.floatingGap)
            .fillMaxWidth()
            .height(Dimens.navBarHeight)
            .frosted(page, CircleShape),
        colors = FloatingToolbarDefaults.standardFloatingToolbarColors(
            toolbarContainerColor = Color.Transparent,
        ),
        contentPadding = PaddingValues(horizontal = 8.dp),
    ) {
        with(pill) {
            Row(
                Modifier.weight(1f).height(48.dp).drawsPill(MaterialTheme.colorScheme.primaryContainer),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEachIndexed { index, tab ->
                    val selected = current == tab.route
                    val share by animateFloatAsState(if (selected) 1.7f else 1f, Motion.spatial(), label = "Tab width")
                    TabItem(tab, selected, named = true, Modifier.weight(share).fillMaxHeight().standsAt(index)) { onSelect(tab.route) }
                }
            }
        }
    }
}

/** The same tabs down the side, where a wide window has room to spare and none at the bottom. */
@Composable
private fun SideTabs(current: String?, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    val pill = rememberTabPill(current)
    with(pill) {
        Column(
            modifier
                .width(Dimens.railWidth)
                .fillMaxHeight()
                .wrapContentHeight()
                .drawsPill(MaterialTheme.colorScheme.primaryContainer),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            tabs.forEachIndexed { index, tab ->
                if (index > 0) Spacer(Modifier.height(6.dp))
                TabItem(tab, current == tab.route, named = false, Modifier.size(56.dp, 48.dp).standsAt(index)) { onSelect(tab.route) }
            }
        }
    }
}

@Composable
private fun TabItem(tab: Tab, selected: Boolean, named: Boolean, modifier: Modifier, onSelect: () -> Unit) {
    val haptics = rememberHaptics()
    val interaction = remember { MutableInteractionSource() }
    val colors = MaterialTheme.colorScheme
    val tint by animateColorAsState(
        if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
        Motion.effects(),
        label = "Tab colour",
    )
    // The whole cell takes the tap, right up to its neighbours.
    Row(
        modifier
            .selectable(
                selected = selected,
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
            ) {
                if (!selected) {
                    haptics(Haptic.STEP)
                    onSelect()
                }
            }
            .semantics { contentDescription = tab.label }
            .pressScale(interaction),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(tab.icon, contentDescription = null, tint = tint, modifier = Modifier.size(26.dp))
        AnimatedVisibility(
            visible = selected && named,
            enter = fadeIn(Motion.effects()) + expandHorizontally(Motion.spatial()),
            exit = fadeOut(Motion.fastEffects()) + shrinkHorizontally(Motion.spatial()),
        ) {
            Text(
                tab.label,
                modifier = Modifier.padding(start = 8.dp).clearAndSetSemantics {},
                style = MaterialTheme.typography.labelLarge,
                color = tint,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/** A destination whose covers can fly to and from the pages next to it. */
private fun NavGraphBuilder.page(route: String, content: @Composable () -> Unit) = composable(route) {
    CompositionLocalProvider(LocalPageScope provides this) { content() }
}

/**
 * The bar as it looks on its own: cover, words, play and next. The card
 * it sits in is provided by the sheet — the same card that becomes the player.
 */
@Composable
private fun NowPlayingBarContent(
    playback: PlaybackConnection,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    canGoForward: () -> Boolean,
    canGoBack: () -> Boolean,
) {
    val state by playback.state.collectAsStateWithLifecycle()
    val tracks = state.neighbours() ?: return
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

    // The card itself is the progress bar: it fills up from the left behind everything on it.
    val fill = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
    Box(
        Modifier
            .fillMaxSize()
            .drawBehind { drawRect(fill, size = Size(size.width * played, size.height)) }
            .semantics {
                if (state.durationMs > 0) progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
            },
    ) {
        Row(
            Modifier
                .fillMaxSize()
                .padding(start = 14.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Clipped here, so a cover on its way out does not pass under the buttons.
            Box(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
                TrackStrip(
                    tracks = tracks,
                    canGoBack = canGoBack,
                    canGoForward = canGoForward,
                    onPrevious = onPrevious,
                    onNext = onNext,
                    modifier = Modifier.fillMaxSize(),
                ) { shown ->
                    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                        Artwork(shown.artwork_url, Dimens.nowPlayingCover, radius = Dimens.nowPlayingCoverCorner)
                        Column(Modifier.padding(start = 10.dp)) {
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
                }
            }
            Spacer(Modifier.width(8.dp))
            NowPlayingControls(
                playWhenReady = state.playWhenReady,
                buffering = state.buffering || state.preparing,
                onToggle = onToggle,
                onNext = onNext,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NowPlayingControls(
    playWhenReady: Boolean,
    buffering: Boolean,
    onToggle: () -> Unit,
    onNext: () -> Unit,
) {
    val play = remember { MutableInteractionSource() }
    val next = remember { MutableInteractionSource() }
    val playHeld by play.collectIsHeldAsState()
    val nextHeld by next.collectIsHeldAsState()
    val minWidth = Dimens.nowPlayingButton
    val maxWidth = minWidth + 16.dp
    val playWidth = animateDpAsState(
        targetValue = when {
            playHeld -> maxWidth
            nextHeld -> minWidth
            else -> minWidth + 8.dp
        },
        animationSpec = Motion.fastSpatial(),
        label = "Mini-player control width",
    )

    val haptics = rememberHaptics()
    val playLabel = if (playWhenReady) "Pause" else "Play"
    val loading = buffering && playWhenReady
    val playSize = playWidth.value.coerceIn(minWidth, maxWidth)
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(
            onClick = {
                haptics(if (playWhenReady) Haptic.PAUSE else Haptic.PLAY)
                onToggle()
            },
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
                    transitionSpec = { Motion.glyph() },
                    label = "Mini-player playback icon",
                ) { playing ->
                    if (playing == null) {
                        LoadingIndicator(Modifier.size(28.dp), color = MaterialTheme.colorScheme.onPrimaryContainer)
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
            onClick = {
                haptics(Haptic.NEXT)
                onNext()
            },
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
