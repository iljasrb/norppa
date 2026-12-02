@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package app.norppa.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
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
import app.norppa.ui.screens.ScrobblingScreen
import app.norppa.ui.screens.SearchScreen
import app.norppa.ui.screens.SettingsScreen
import app.norppa.ui.theme.Dimens
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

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

/**
 * The scopes the now-playing bar and the player need in order to be the same object during the
 * handover. Both surfaces are composed inside the one [SharedTransitionLayout] in [AppRoot], and each
 * one is wrapped in its own `AnimatedVisibility`, which is what the shared element machinery needs in
 * order to know which side is coming and which is going.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
class NowPlayingTransition(
    val shared: SharedTransitionScope,
    val visibility: AnimatedVisibilityScope,
)

@OptIn(ExperimentalSharedTransitionApi::class)
val LocalNowPlaying = staticCompositionLocalOf<NowPlayingTransition?> { null }

/**
 * One tween for the panel, used for both directions by construction: the open and the close cannot
 * drift apart because there is only one spec. 320ms is the whole handover, under the point where a
 * panel starts to feel like it is thinking about it.
 */
internal val PanelBounds = BoundsTransform { _, _ -> tween(durationMillis = 320, easing = FastOutSlowInEasing) }

/** The cover is the one thing allowed a little bounce; the panel itself never overshoots. */
internal val CoverBounds = BoundsTransform { _, _ -> spring(dampingRatio = 0.74f, stiffness = 340f) }

/**
 * Marks a node as the same node on both surfaces: the bar's card and the player's background, the
 * bar's cover and the player's cover, the bar's words and the player's title.
 *
 * [cornerPercent] rounds the shared element in the overlay by a *share* of its own size, so the
 * cover's corners stay visually continuous while its bounds are halfway between 48dp and full width
 * — a fixed dp radius could not do both ends.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun Modifier.nowPlayingShared(
    key: String,
    bounds: BoundsTransform = PanelBounds,
    cornerPercent: Int? = null,
): Modifier {
    val nowPlaying = LocalNowPlaying.current ?: return this
    val state = with(nowPlaying.shared) { rememberSharedContentState(key) }
    return with(nowPlaying.shared) {
        this@nowPlayingShared.sharedElement(
            sharedContentState = state,
            animatedVisibilityScope = nowPlaying.visibility,
            boundsTransform = bounds,
            // A share of the element's own size, not a fixed radius: the cover's corners stay
            // continuous while its bounds are halfway between 48dp and full width. The panel is a
            // rectangle; `ParentClip` is internal in animation 1.7, so it is said out loud.
            clipInOverlayDuringTransition = OverlayClip(
                if (cornerPercent != null) {
                    RoundedCornerShape(percent = cornerPercent)
                } else {
                    RectangleShape
                },
            ),
        )
    }
}

private data class Tab(val route: String, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

private val tabs = listOf(
    Tab("home", "Home", Icons.Filled.Home),
    Tab("feed", "Feed", Icons.Filled.Whatshot),
    Tab("search", "Search", Icons.Filled.Search),
    Tab("library", "Library", Icons.Filled.LibraryMusic),
)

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
        if (showingPlayer && !playerOpen) Dimens.nowPlayingBarHeight else 0.dp

    CompositionLocalProvider(LocalAppActions provides actions, LocalBottomInset provides bottomInset) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        // Everything that can travel between the bar and the player has to live under one shared
        // transition scope, which includes the nav host underneath them.
        SharedTransitionLayout {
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
                AnimatedVisibility(
                    visible = showingPlayer && !playerOpen,
                    // The bar is the surface the player grows out of, so its own fade is only ever
                    // seen at the edges of the growing panel: quick, so no ghost of it shows through.
                    enter = fadeIn(tween(180)),
                    exit = fadeOut(tween(120)),
                ) {
                    CompositionLocalProvider(
                        LocalNowPlaying provides NowPlayingTransition(
                            shared = this@SharedTransitionLayout,
                            visibility = this@AnimatedVisibility,
                        ),
                    ) {
                        NowPlayingBar(
                            state = playbackState,
                            onExpand = { playerOpen = true },
                            onToggle = playback::togglePlayPause,
                            onNext = playback::next,
                        )
                    }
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

            AnimatedVisibility(
                visible = playerOpen,
                // Nothing of its own: the player is born as the panel that grew out of the bar, so
                // it must not also slide or fade in. On the way out the content dissolves for as
                // long as the panel takes to shrink, and the cover/title/panel themselves are drawn
                // by the shared transition, which the exit does not fade.
                enter = EnterTransition.None,
                exit = fadeOut(tween(320)),
            ) {
                CompositionLocalProvider(
                    LocalNowPlaying provides NowPlayingTransition(
                        shared = this@SharedTransitionLayout,
                        visibility = this@AnimatedVisibility,
                    ),
                ) {
                    PlayerScreen(onBack = { playerOpen = false })
                }
            }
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

/**
 * The now-playing bar.
 *
 * It is a card floating a few dp off the left and right edges, over the list and under the tab bar:
 * quiet enough that the navigation bar stays the louder thing, but lifted enough that it reads as
 * something you can pick up. Tapping it (or pulling it up) is what pours it into the full player —
 * the card, the cover and the words are the elements that travel, see [nowPlayingShared].
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun NowPlayingBar(
    state: app.norppa.playback.PlaybackUiState,
    onExpand: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
) {
    val track = state.current ?: return
    val shape = RoundedCornerShape(Dimens.nowPlayingCorner)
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

    // Pull up to open: the card lifts with the finger by a few dp (never enough to look detached
    // from where it rests) and a pull past a third of the bar's height opens the player on release.
    val density = LocalDensity.current
    val liftMax = with(density) { 14.dp.toPx() }
    val openAt = with(density) { 40.dp.toPx() }
    var lift by remember { mutableFloatStateOf(0f) }
    var pulled by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    val restSpring = spring<Float>(dampingRatio = 0.62f, stiffness = 480f)

    fun settleLift() {
        val start = lift
        scope.launch {
            animate(start, 0f, animationSpec = restSpring) { value, _ -> lift = value }
        }
    }

    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .offset { IntOffset(0, -lift.roundToInt()) }
            .clickable(onClick = onExpand)
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        val open = pulled >= openAt
                        pulled = 0f
                        if (open) {
                            lift = 0f
                            onExpand()
                        } else {
                            settleLift()
                        }
                    },
                    onDragCancel = {
                        pulled = 0f
                        settleLift()
                    },
                ) { change, dragAmount ->
                    // Up only: a downward pull has nothing to reveal, and horizontal movement is
                    // never claimed, so the tabs and the list keep their own gestures.
                    if (dragAmount < 0f) {
                        change.consume()
                        pulled += -dragAmount
                        lift = (lift - dragAmount).coerceIn(0f, liftMax)
                    }
                }
            },
    ) {
        // The card is its own node: it is the element that becomes the player's surface, so it must
        // not also be the node holding the cover and the words.
        Box(
            Modifier
                .matchParentSize()
                .nowPlayingShared("now-playing-surface")
                .shadow(12.dp, shape)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        )
        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AnimatedContent(
                    targetState = track.id,
                    modifier = Modifier
                        .nowPlayingShared("now-playing-cover", CoverBounds, cornerPercent = 12)
                        .size(Dimens.nowPlayingCover),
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
                Spacer(Modifier.width(12.dp))
                AnimatedContent(
                    targetState = track.id,
                    modifier = Modifier
                        .weight(1f)
                        .nowPlayingShared("now-playing-title", CoverBounds),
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
                BarButton(onClick = onToggle) {
                    AnimatedContent(
                        targetState = state.isPlaying,
                        transitionSpec = { barGlyphMorph() },
                        label = "nowPlayingPlay",
                    ) { playing ->
                        Icon(
                            if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (playing) "Pause" else "Play",
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                BarButton(onClick = onNext) {
                    Icon(
                        Icons.Filled.SkipNext,
                        contentDescription = "Next",
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Spacer(Modifier.height(5.dp))
            PlayedLine(played)
        }
    }
}

/** A round, quiet button for the bar: 40dp, no fill of its own beyond one step up from the card. */
@Composable
private fun BarButton(onClick: () -> Unit, content: @Composable () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.size(Dimens.nowPlayingButton),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
    }
}

/** The one progress indicator, sitting on the card's bottom edge: 3dp tall, both ends rounded. */
@Composable
private fun PlayedLine(fraction: Float) {
    val played = MaterialTheme.colorScheme.primary
    val unplayed = MaterialTheme.colorScheme.surfaceContainerHighest
    Canvas(
        Modifier
            .fillMaxWidth()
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
