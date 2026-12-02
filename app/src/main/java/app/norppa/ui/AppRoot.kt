package app.norppa.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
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
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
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
import kotlin.math.abs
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
 * The single value that describes the now-playing surface: 0f is the bar sitting above the tabs, 1f
 * is the player filling the screen. Every position, size, radius and alpha below is a function of it,
 * so the bar and the player are not two surfaces that have to be kept in step — they are one surface
 * at two ends of the same number, composed once and never rebuilt.
 */
class NowPlayingDrag(
    val progress: () -> Float,
    /** Positive is downward. The surface follows the finger; nothing is animated while it moves. */
    val dragBy: (deltaPx: Float) -> Unit,
    /** The finger left: decide on distance or velocity and settle. */
    val release: (velocityPxPerSecond: Float) -> Unit,
    val open: () -> Unit,
    val close: () -> Unit,
)

val LocalNowPlayingDrag = staticCompositionLocalOf<NowPlayingDrag?> { null }

/**
 * The one spec for opening and for closing, so they cannot drift apart. Damped rather than critical:
 * the panel is allowed to overshoot by a couple of dp and settle, which is what makes it feel like it
 * was thrown rather than scheduled.
 */
internal val NowPlayingSpring = spring<Float>(dampingRatio = 0.78f, stiffness = 380f)

/** Share of the travel that counts as a drag rather than a tap: half a screen up, or back down. */
private const val NowPlayingTravelFraction = 0.5f

/** Past this the release commits even without distance; below it, the distance decides. */
private const val NowPlayingFlingVelocity = 900f

/** A release past this share of the way open stays open. */
internal const val NowPlayingCommitProgress = 0.45f

/** Where one part of the panel starts and stops appearing, as a share of the opening. */
internal fun ramp(progress: Float, from: Float, to: Float): Float =
    ((progress - from) / (to - from)).coerceIn(0f, 1f)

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
    // Opening and closing are this one value, and so is every pixel of the surface below. A drag
    // writes into [dragging] so the panel follows the finger exactly; a release hands the value back
    // to the spring.
    val progress = remember { Animatable(0f) }
    var dragging by remember { mutableFloatStateOf(-1f) }
    val scope = rememberCoroutineScope()
    val expanded by remember { derivedStateOf { progress.targetValue > 0.5f } }
    val surfaceProgress = if (dragging >= 0f) dragging else progress.value
    val travelPx = with(LocalDensity.current) {
        (LocalConfiguration.current.screenHeightDp.dp * NowPlayingTravelFraction).toPx()
    }

    fun openPlayer() {
        dragging = -1f
        scope.launch { progress.animateTo(1f, NowPlayingSpring) }
    }

    fun closePlayer() {
        dragging = -1f
        scope.launch { progress.animateTo(0f, NowPlayingSpring) }
    }

    val nowPlayingDrag = remember(progress, travelPx) {
        NowPlayingDrag(
            progress = { if (dragging >= 0f) dragging else progress.value },
            dragBy = { deltaPx ->
                val from = if (dragging >= 0f) dragging else progress.value
                dragging = (from - deltaPx / travelPx).coerceIn(0f, 1f)
            },
            release = { velocity ->
                val settled = dragging >= 0f
                val at = if (dragging >= 0f) dragging else progress.value
                dragging = -1f
                val open = when {
                    velocity <= -NowPlayingFlingVelocity -> true
                    velocity >= NowPlayingFlingVelocity -> false
                    else -> at >= NowPlayingCommitProgress
                }
                scope.launch {
                    if (settled) progress.snapTo(at)
                    progress.animateTo(if (open) 1f else 0f, NowPlayingSpring)
                }
            },
            open = ::openPlayer,
            close = ::closePlayer,
        )
    }

    val actions = remember(nav) {
        AppActions(
            play = { tracks, index, station -> playback.play(tracks, index, station) },
            openPlayer = { openPlayer() },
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
                openPlayer()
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
        if (showingPlayer && !expanded) Dimens.nowPlayingBarHeight else 0.dp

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

            if (showingPlayer) {
                CompositionLocalProvider(LocalNowPlayingDrag provides nowPlayingDrag) {
                    NowPlayingSurface(
                        progress = surfaceProgress,
                        expanded = expanded,
                        state = playbackState,
                        showTabs = showTabs,
                        onToggle = playback::togglePlayPause,
                        onNext = playback::next,
                        onClose = ::closePlayer,
                        onOpen = ::openPlayer,
                        onDragBy = { nowPlayingDrag.dragBy(it) },
                        onRelease = { nowPlayingDrag.release(it) },
                    )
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
 * The now-playing surface: one tree, one value.
 *
 * At 0f it is the bar; at 1f it is the player. The player is composed from the first track rather
 * than from the first tap, so opening it — the first time and every time after — has nothing left to
 * build: its view models, its flows and its artwork are already warm. Nothing is re-created as the
 * surface moves, which is why nothing can blink on the way back down.
 */
@Composable
private fun NowPlayingSurface(
    progress: Float,
    expanded: Boolean,
    state: app.norppa.playback.PlaybackUiState,
    showTabs: Boolean,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    onOpen: () -> Unit,
    onDragBy: (Float) -> Unit,
    onRelease: (Float) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val screenW = maxWidth
        val screenH = maxHeight
        val barH = Dimens.nowPlayingBarHeight - 8.dp
        val barTop = screenH - (if (showTabs) Dimens.navBarHeight else 0.dp) - 4.dp - barH
        val cardX = lerp(10.dp, 0.dp, progress)
        val cardY = lerp(barTop, 0.dp, progress)
        val cardW = lerp(screenW - 20.dp, screenW, progress)
        val cardH = lerp(barH, screenH, progress)
        // The spring overshoots on purpose — that is the bounce — and the card's position is
        // allowed to follow it. A corner radius and an elevation are not: past the end of the
        // travel they interpolate to negative, and a negative corner makes RoundedCornerShape
        // throw the moment the layer is measured.
        val settled = progress.coerceIn(0f, 1f)
        val shape = RoundedCornerShape(lerp(Dimens.nowPlayingCorner, 0.dp, settled))
        val elevation = lerp(12.dp, 0.dp, settled)
        val barAlpha = 1f - ramp(progress, 0.02f, 0.26f)

        // The page behind dims as the panel takes the screen. It owns no gestures, so a tap outside
        // the card still belongs to the list underneath.
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.32f * progress)),
        )

        Box(
            Modifier
                .offset { IntOffset(cardX.roundToPx(), cardY.roundToPx()) }
                .size(cardW, cardH)
                .shadow(elevation, shape)
                .clip(shape)
                .background(MaterialTheme.colorScheme.background)
                .then(if (expanded) Modifier else Modifier.pullToOpen(onOpen, onDragBy, onRelease)),
        ) {
            // The bar, alive from the start and faded out early. Its artwork is the one the player
            // will show, so the image is already in memory before the panel grows.
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(barH)
                    .graphicsLayer { alpha = barAlpha },
            ) {
                NowPlayingBarContent(state = state, onToggle = onToggle, onNext = onNext)
            }
            // The player, laid out at full size and pinned to the card's bottom-left: as the card
            // grows upward the player is revealed rather than re-measured. Its own parts fade in on
            // their own schedule, so the eye reads the cover first, then the words, then the buttons.
            Box(
                Modifier
                    .requiredSize(screenW, screenH)
                    .align(Alignment.BottomStart),
            ) {
                PlayerScreen(onBack = onClose, active = expanded, reveal = progress)
            }
        }
    }
}

/**
 * Claiming the surface while it is the bar: a tap opens, a pull up follows the finger. The events are
 * taken on the *initial* pass, so the player sitting inside the card — which is already composed and
 * only 70dp tall down here — never sees them. Once the panel is open this modifier is not installed
 * at all and everything inside works normally.
 */
private fun Modifier.pullToOpen(
    onOpen: () -> Unit,
    onDragBy: (Float) -> Unit,
    onRelease: (Float) -> Unit,
): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        down.consume()
        var travel = 0f
        var lastY = down.position.y
        var lastAt = down.uptimeMillis
        var velocity = 0f
        var dragging = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            val dy = change.position.y - lastY
            lastY = change.position.y
            if (abs(dy) >= 1f) {
                val dt = (change.uptimeMillis - lastAt).coerceAtLeast(1L)
                velocity = dy / dt * 1000f
                lastAt = change.uptimeMillis
            }
            travel += dy
            if (!dragging && abs(travel) > viewConfiguration.touchSlop) dragging = true
            if (!change.pressed) {
                if (dragging) onRelease(velocity) else onOpen()
                break
            }
            if (dragging) {
                change.consume()
                onDragBy(dy)
            }
        }
    }
}

/**
 * The bar as it looks on its own: cover, words, play and next, and the one progress line. The card
 * it sits in is provided by [NowPlayingSurface] — the same card that becomes the player.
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

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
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
            Spacer(Modifier.width(12.dp))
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
