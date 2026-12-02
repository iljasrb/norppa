package app.norppa.ui.screens

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.data.folderDisplayName
import app.norppa.data.model.ArtworkUrls
import app.norppa.data.model.Comment
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.model.TrackLinks
import app.norppa.data.repo.ExportProgress
import app.norppa.data.scrobble.ScrobblePreview
import app.norppa.playback.AudioStats
import app.norppa.playback.DownloadStatus
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalNowPlayingDrag
import app.norppa.ui.LocalPlayback
import app.norppa.ui.components.Artwork
import app.norppa.ui.components.DetailRow
import app.norppa.ui.components.DetailSection
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.LoadingBox
import app.norppa.ui.components.ScrobbleThinking
import app.norppa.ui.components.SectionHeader
import app.norppa.ui.components.TrackRow
import app.norppa.ui.components.formatAge
import app.norppa.ui.components.formatCount
import app.norppa.ui.components.formatDuration
import app.norppa.ui.components.trackCountLabel
import app.norppa.ui.ramp
import app.norppa.ui.theme.Dimens
import coil.compose.AsyncImage
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    onBack: () -> Unit,
    /** True while the surface is the open player: back and gestures may only act then. */
    active: Boolean = true,
    /**
     * How far open the surface is, 0f..1f. The player is composed long before it is visible, so its
     * parts fade in on this value rather than on their own entrances: the cover first, then the
     * words, then the controls.
     */
    reveal: Float = 1f,
    viewModel: PlayerViewModel = hiltViewModel(),
    commentsViewModel: CommentsViewModel = hiltViewModel(),
) {
    val playback = LocalPlayback.current
    val actions = LocalAppActions.current
    val state by playback.state.collectAsStateWithLifecycle()
    val likedIds by viewModel.likedIds.collectAsStateWithLifecycle()
    val myPlaylists by viewModel.playlists.collectAsStateWithLifecycle()
    val downloadStatuses by viewModel.downloadStatuses.collectAsStateWithLifecycle()
    val pendingDownloads by viewModel.pendingDownloads.collectAsStateWithLifecycle()
    val track = state.current

    var showComments by remember { mutableStateOf(false) }
    var showDetails by remember { mutableStateOf(false) }
    var showAddToPlaylist by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    // A seek is asynchronous; until the player reports a position near the target, show the target
    // so the thumb does not visibly jump back to where it was.
    var pendingSeekMs by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(state.positionMs) {
        pendingSeekMs?.let { target ->
            if (kotlin.math.abs(state.positionMs - target) < 2_000L) pendingSeekMs = null
        }
    }
    val commentsState by commentsViewModel.state.collectAsStateWithLifecycle()
    val exports by viewModel.exports.collectAsStateWithLifecycle()
    val scrobblePreview by viewModel.scrobblePreview.collectAsStateWithLifecycle()
    val scrobbleSection by viewModel.scrobbleSection.collectAsStateWithLifecycle()
    val askForFolder by viewModel.askForFolder.collectAsStateWithLifecycle()

    if (showDetails && track != null) {
        val detailsState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(onDismissRequest = { showDetails = false }, sheetState = detailsState) {
            StreamDetailsSheet(
                audio = state.audio,
                track = track,
                scrobble = scrobblePreview,
                scrobbleExpected = scrobbleSection,
                onCorrect = viewModel::correctScrobble,
                onForget = viewModel::forgetScrobbleCorrection,
            )
        }
    }

    if (showAddToPlaylist && track != null) {
        LaunchedEffect(Unit) { viewModel.loadPlaylists() }
        AddToPlaylistDialog(
            playlists = myPlaylists,
            onDismiss = { showAddToPlaylist = false },
            onPick = { playlist ->
                showAddToPlaylist = false
                viewModel.addToPlaylist(playlist.id, playlist.title, track)
            },
            onCreate = { title ->
                showAddToPlaylist = false
                viewModel.createPlaylistWith(title, track)
            },
        )
    }

    // A download leaves the app's world, so where it lands is asked per download: the picker opens
    // on every export and the download starts the moment a folder comes back.
    val context = LocalContext.current
    val resolver = context.contentResolver
    val pickDownloadFolder =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri == null) {
                viewModel.consumeFolderRequest()
            } else {
                viewModel.exportTo(uri, folderDisplayName(resolver, uri))
            }
        }
    LaunchedEffect(askForFolder) {
        if (askForFolder != null) pickDownloadFolder.launch(null)
    }

    // A refused post or delete is rolled back in the list; the sentence explaining it travels with
    // the player's own message channel so it cannot end up painted over the sheet.
    LaunchedEffect(commentsState.message) {
        val message = commentsState.message ?: return@LaunchedEffect
        playback.showMessage(message)
        commentsViewModel.consumeMessage()
    }

    if (showComments && track != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(onDismissRequest = { showComments = false }, sheetState = sheetState) {
            CommentsSheetContent(
                state = commentsState,
                onDraft = commentsViewModel::setDraft,
                onPost = { commentsViewModel.post(state.positionMs) },
                onReply = commentsViewModel::startReply,
                onCancelReply = commentsViewModel::cancelReply,
                onDelete = commentsViewModel::delete,
                onLike = commentsViewModel::toggleLike,
                onSeek = { target ->
                    pendingSeekMs = target
                    playback.seekTo(target)
                },
                onLoadMore = commentsViewModel::loadMore,
                onOpenProfile = { userId ->
                    // The sheet belongs to the player and the player is an overlay: without closing
                    // both, the profile opens underneath them and looks like nothing happened.
                    showComments = false
                    actions.openArtist(userId)
                    onBack()
                },
            )
        }
    }

    if (track == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Nothing playing", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }

    val duration = if (state.durationMs > 0) state.durationMs else track.duration
    val pendingSeek = pendingSeekMs
    val shownPositionMs = when {
        dragging -> (dragValue * duration).toLong()
        pendingSeek != null -> pendingSeek
        else -> state.positionMs
    }
    val fraction = if (duration > 0) {
        (shownPositionMs.toFloat() / duration).coerceIn(0f, 1f)
    } else 0f

    val queueState = rememberLazyListState()
    val nowPlaying = LocalNowPlayingDrag.current
    // Which pane the pill in the top bar is on, and which way a cover travelled.
    var showQueue by rememberSaveable { mutableStateOf(false) }
    var direction by remember { mutableIntStateOf(1) }

    val playing = if (state.queue.isEmpty()) 0 else state.index.coerceIn(0, state.queue.lastIndex)
    val canSwipeForward = playing < state.queue.lastIndex
    val canSwipeBack = playing > 0

    // Every way out is the same way out: the surface is asked to go back to the bar, and the surface
    // owns what that looks like.
    BackHandler(enabled = active) { onBack() }

    // Pulling the surface down with the queue already at its top closes it. The drag is *reported* to
    // the surface rather than animated here, so the panel follows the finger and the release decides
    // on a distance or a velocity.
    val pullToClose = remember(nowPlaying, queueState) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y < 0f &&
                    (nowPlaying?.progress() ?: 1f) < 1f
                ) {
                    nowPlaying?.dragBy(available.y)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f &&
                    !queueState.canScrollBackward
                ) {
                    nowPlaying?.dragBy(available.y)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                nowPlaying?.release(available.y)
                return Velocity.Zero
            }
        }
    }

    // Top bar, a middle that takes every dp left over, then the three fixed rows that may never be
    // pushed off: the seek bar, the transport and the action pills.
    Column(
        Modifier
            .fillMaxSize()
            .nestedScroll(pullToClose)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        val barIn = ramp(reveal, 0.30f, 0.70f)
        Box(Modifier.graphicsLayer { alpha = barIn }) {
            PlayerTopBar(
                showQueue = showQueue,
                onShowQueue = { showQueue = it },
                preparing = state.preparing,
                onClose = { onBack() },
            )
        }

        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            AnimatedContent(
                targetState = showQueue,
                transitionSpec = { paneChange() },
                modifier = Modifier.fillMaxSize(),
                label = "pane",
            ) { queue ->
                if (queue) {
                    QueuePane(
                        queue = state.queue,
                        playing = playing,
                        isPlaying = state.isPlaying,
                        listState = queueState,
                        onPlayAt = { position ->
                            playback.playAt(position)
                            actions.openPlayer()
                        },
                    )
                } else {
                    NowPlayingPane(
                        track = track,
                        reveal = reveal,
                        direction = direction,
                        canSwipeForward = canSwipeForward,
                        canSwipeBack = canSwipeBack,
                        liked = track.id in likedIds,
                        onSwipe = { travelled ->
                            direction = if (travelled < 0) 1 else -1
                            if (travelled < 0) {
                                playback.next()
                            } else {
                                // The swipe is a track change, so it does not go through
                                // previous(): that one restarts a track three seconds in, and a
                                // cover that flew off the edge has to bring another one back.
                                playback.playAt(playing - 1)
                            }
                        },
                        onToggleLike = { viewModel.toggleLike(track) },
                        onOpenArtist = { artistId ->
                            actions.openArtist(artistId)
                            onBack()
                        },
                    )
                }
            }
        }

        // The controls arrive after the cover and the words, as one block: the eye is meant to read
        // the record first and the buttons second. They are fixed-height rows, so no screen is short
        // enough to push the transport out of reach.
        val controlsIn = ramp(reveal, 0.45f, 0.85f)
        val risePx = with(LocalDensity.current) { 14.dp.toPx() }
        Column(
            Modifier.graphicsLayer {
                alpha = controlsIn
                translationY = risePx * (1f - controlsIn)
            },
        ) {
        SeekBlock(
            fraction = fraction,
            positionLabel = formatDuration(shownPositionMs),
            durationLabel = formatDuration(duration),
            onValueChange = {
                dragging = true
                dragValue = it
            },
            onValueChangeFinished = {
                val target = (dragValue * duration).toLong()
                dragging = false
                pendingSeekMs = target
                playback.seekTo(target)
            },
        )

        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            CircleTransport(
                icon = Icons.Filled.SkipPrevious,
                contentDescription = "Previous",
                onClick = playback::previous,
            )
            PlayPill(
                isPlaying = state.isPlaying,
                buffering = state.buffering,
                onToggle = playback::togglePlayPause,
                modifier = Modifier.weight(1f),
            )
            CircleTransport(
                icon = Icons.Filled.SkipNext,
                contentDescription = "Next",
                onClick = playback::next,
            )
        }

        ActionRows(
            track = track,
            shuffle = state.shuffle,
            repeatAll = state.repeatAll,
            onShuffle = playback::toggleShuffle,
            onRepeat = playback::toggleRepeat,
            onAddToPlaylist = { showAddToPlaylist = true },
            onComments = {
                showComments = true
                commentsViewModel.load(track.id, track.comment_count ?: 0L)
            },
            commentCount = if (commentsState.trackId == track.id) {
                commentsState.total
            } else {
                track.comment_count ?: 0L
            },
            download = downloadStatuses[track.id],
            pendingDownload = track.id in pendingDownloads,
            export = exports[track.id],
            canExport = viewModel.hasOriginal(track),
            onDownload = { viewModel.download(track) },
            onRemoveDownload = { viewModel.removeDownload(track.id) },
            onExportOriginal = { viewModel.exportOriginal(track) },
            onDetails = { showDetails = true },
        )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Panes
// ---------------------------------------------------------------------------------------------

/** How much of the middle pane the title block keeps for itself, cover sizing works from this. */
private val TitleBlockReserve = 120.dp

/** The cover never grows past this, and never shrinks below the point where it is a cover. */
private val CoverSizeMax = 420.dp
private val CoverSizeMin = 96.dp

/**
 * The cover and the title, in whatever height is left over. The cover is sized from the space that
 * is actually there — a short phone shrinks the cover rather than scrolling the transport away, and a
 * tall one gets the big square the layout is built around.
 */
@Composable
private fun NowPlayingPane(
    track: Track,
    reveal: Float,
    direction: Int,
    canSwipeForward: Boolean,
    canSwipeBack: Boolean,
    liked: Boolean,
    onSwipe: (Int) -> Unit,
    onToggleLike: () -> Unit,
    onOpenArtist: (Long) -> Unit,
) {
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
    ) {
        val side = minOf(maxWidth, maxHeight - TitleBlockReserve).coerceIn(CoverSizeMin, CoverSizeMax)
        // The artwork fades where it stands — it never travels between the bar and the panel — and
        // grows a hair as it arrives.
        val coverIn = ramp(reveal, 0.10f, 0.50f)
        val coverScale = 0.92f + 0.08f * ramp(reveal, 0.10f, 0.62f)
        val titleIn = ramp(reveal, 0.32f, 0.72f)
        val titleRisePx = with(LocalDensity.current) { 10.dp.toPx() }
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SwipeableCover(
                canSwipeForward = canSwipeForward,
                canSwipeBack = canSwipeBack,
                modifier = Modifier
                    .size(side)
                    .graphicsLayer {
                        alpha = coverIn
                        scaleX = coverScale
                        scaleY = coverScale
                    },
                onSwipe = onSwipe,
            ) {
                AnimatedContent(
                    targetState = track,
                    transitionSpec = { trackChange(direction, distanceDivisor = 3) },
                    label = "cover",
                ) { shown ->
                    PlayerCover(shown.artwork_url)
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        alpha = titleIn
                        translationY = titleRisePx * (1f - titleIn)
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AnimatedContent(
                    targetState = track,
                    modifier = Modifier.weight(1f),
                    transitionSpec = { trackChange(direction, distanceDivisor = 6) },
                    label = "title",
                ) { shown ->
                    Column {
                        Text(
                            shown.title,
                            style = MaterialTheme.typography.headlineSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val artistId = shown.user?.id
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .then(
                                    if (artistId != null) {
                                        Modifier.clickable { onOpenArtist(artistId) }
                                    } else {
                                        Modifier
                                    }
                                )
                                .padding(vertical = 2.dp, horizontal = 1.dp),
                        ) {
                            Text(
                                shown.artist,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (artistId != null) {
                                Icon(
                                    Icons.Filled.ChevronRight,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.width(12.dp))
                LikePill(liked = liked, onToggle = onToggleLike)
            }
        }
    }
}

/**
 * The queue: the playing track first, then everything that will follow it. The rows below the current
 * one are not resolved yet — they get their URL when they are nearly on — so tapping one is a request,
 * not a seek, which is why this is the queue and not the player's playlist.
 */
@Composable
private fun QueuePane(
    queue: List<Track>,
    playing: Int,
    isPlaying: Boolean,
    listState: LazyListState,
    onPlayAt: (Int) -> Unit,
) {
    if (queue.size <= 1) {
        EmptyState("Nothing queued")
        return
    }
    val upcoming = queue.size - playing - 1
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
    ) {
        item(key = "queue-header") {
            SectionHeader(
                "Queue",
                subtitle = when (upcoming) {
                    0 -> "Nothing after this"
                    1 -> "1 track next"
                    else -> "$upcoming tracks next"
                },
            )
        }
        itemsIndexed(queue.drop(playing), key = { _, track -> track.id }) { offset, track ->
            val position = playing + offset
            TrackRow(
                track = track,
                isCurrent = position == playing,
                isPlaying = isPlaying,
                onClick = { onPlayAt(position) },
            )
        }
    }
}

/** The two panes trade places; the one leaving lifts away, the one arriving rises into the gap. */
private fun paneChange(): ContentTransform = ContentTransform(
    targetContentEnter = fadeIn(tween(220)) +
        slideInVertically(
            animationSpec = spring(dampingRatio = 0.9f, stiffness = 480f),
            initialOffsetY = { height -> height / 12 },
        ),
    initialContentExit = fadeOut(tween(140)) +
        slideOutVertically(
            animationSpec = spring(dampingRatio = 0.9f, stiffness = 480f),
            targetOffsetY = { height -> -height / 24 },
        ),
    sizeTransform = SizeTransform(clip = false),
)

// ---------------------------------------------------------------------------------------------
// The fixed rows
// ---------------------------------------------------------------------------------------------

/**
 * The seek bar the app already had: the platform slider, thin track, round thumb, the two clocks
 * underneath. It is deliberately not expressive — a seek bar is a thing you aim at, and the plain one
 * is the one that is easiest to hit.
 */
@Composable
private fun SeekBlock(
    fraction: Float,
    positionLabel: String,
    durationLabel: String,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
) {
    // The seek bar spans the full width, so its ends sit inside the system's edge-swipe (back) zone:
    // without this, starting a drag near either edge runs the predictive-back animation and pulls the
    // panel down instead of scrubbing.
    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .systemGestureExclusion(),
    ) {
        Slider(
            value = fraction,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                positionLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                durationLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Every action the app actually has, and nothing it does not: no equaliser and no sleep timer, because
 * norppa has neither. Split over two rows so nothing shrinks below a 20dp glyph on a 360dp phone, and
 * with stream details given its own pill instead of being buried in an overflow menu.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ActionRows(
    track: Track,
    shuffle: Boolean,
    repeatAll: Boolean,
    onShuffle: () -> Unit,
    onRepeat: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onComments: () -> Unit,
    commentCount: Long,
    download: DownloadStatus?,
    pendingDownload: Boolean,
    export: ExportProgress?,
    canExport: Boolean,
    onDownload: () -> Unit,
    onRemoveDownload: () -> Unit,
    onExportOriginal: () -> Unit,
    onDetails: () -> Unit,
) {
    val context = LocalContext.current
    val active = download != null && download.isActive
    val cached = download?.isComplete == true
    // Only a track that still knows its page can be shared: one recovered from a download with no
    // stored JSON has no permalink.
    val shareLink = TrackLinks.permalink(track)
    var downloadMenu by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Row one: the two play modes, joined into one shape, and the diagnostic on its own.
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            JoinedToggle(
                first = Toggle(shuffle, "Shuffle", Icons.Filled.Shuffle, onShuffle),
                second = Toggle(repeatAll, "Repeat", Icons.Filled.Repeat, onRepeat),
            )
            Spacer(Modifier.weight(1f))
            ActionPill(onClick = onDetails) {
                Icon(
                    Icons.Filled.Info,
                    contentDescription = "Stream details",
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        // Row two: the per-track actions. The comment count sits beside its glyph, not on its corner.
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ActionPill(onClick = onComments) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.AutoMirrored.Filled.Comment,
                        contentDescription = "Comments",
                        modifier = Modifier.size(20.dp),
                    )
                    if (commentCount > 0) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            formatCount(commentCount),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                        )
                    }
                }
            }
            Box {
                // Tapping the button only opens a menu when there is actually a choice to make;
                // otherwise it keeps meaning "save this one for offline".
                val hasChoice = canExport || cached || active || pendingDownload || export != null
                ActionPill(
                    onClick = {
                        when {
                            pendingDownload || active -> onRemoveDownload()
                            export != null -> Unit
                            hasChoice -> downloadMenu = true
                            else -> onDownload()
                        }
                    },
                    selected = cached || active,
                ) {
                    when {
                        pendingDownload -> CircularProgressIndicator(
                            Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        export != null -> ProgressWithPercent(export.fraction)
                        active -> ProgressWithPercent(download?.progress ?: 0f)
                        cached -> Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = "Downloaded",
                            modifier = Modifier.size(20.dp),
                        )
                        else -> Icon(
                            Icons.Filled.Download,
                            contentDescription = "Download",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                DropdownMenu(expanded = downloadMenu, onDismissRequest = { downloadMenu = false }) {
                    // The cache copy and the exported original are different things: one plays
                    // inside the app with no network, the other is a file you own.
                    if (!cached && !active && !pendingDownload) {
                        DropdownMenuItem(
                            text = { Text("Download") },
                            onClick = {
                                downloadMenu = false
                                onDownload()
                            },
                        )
                    }
                    if (cached) {
                        DropdownMenuItem(
                            text = { Text("Delete download") },
                            onClick = {
                                downloadMenu = false
                                onRemoveDownload()
                            },
                        )
                    }
                    if (canExport) {
                        DropdownMenuItem(
                            text = { Text("Export Original (Free DL)") },
                            onClick = {
                                downloadMenu = false
                                onExportOriginal()
                            },
                        )
                    }
                }
            }
            // A dead-looking pill in a fixed slot says the track has no page without moving the row
            // around, which is why it is disabled rather than hidden.
            ActionPill(
                onClick = { shareTrack(context, shareLink) },
                enabled = shareLink != null,
            ) {
                Icon(
                    Icons.Filled.Share,
                    contentDescription = "Share track",
                    modifier = Modifier.size(20.dp),
                )
            }
            ActionPill(onClick = onAddToPlaylist) {
                Icon(
                    Icons.AutoMirrored.Filled.PlaylistAdd,
                    contentDescription = "Add to playlist",
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/** One segment of a joined pair. */
private class Toggle(
    val selected: Boolean,
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
)

/**
 * Two toggles in one shape, with no seam between them and a single selection marker that slides
 * between the two halves. Hand-built because material3 1.3.1 has no expressive button group; when the
 * Compose upgrade lands this is the one composable that gets replaced by the real thing.
 */
@Composable
private fun JoinedToggle(first: Toggle, second: Toggle) {
    val segmentWidth = 44.dp
    val marker by animateDpAsState(
        targetValue = if (second.selected) segmentWidth else 0.dp,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 520f),
        label = "joinedMarker",
    )
    val markerAlpha by animateFloatAsState(
        targetValue = if (first.selected || second.selected) 1f else 0f,
        animationSpec = tween(160),
        label = "joinedMarkerAlpha",
    )
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(4.dp),
    ) {
        Box(
            Modifier
                .offset { IntOffset(marker.roundToPx(), 0) }
                .size(segmentWidth, 40.dp)
                .graphicsLayer { alpha = markerAlpha }
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.secondaryContainer),
        )
        Row {
            JoinedSegment(first, segmentWidth)
            JoinedSegment(second, segmentWidth)
        }
    }
}

@Composable
private fun JoinedSegment(toggle: Toggle, width: Dp) {
    val tint by animateColorAsState(
        targetValue = if (toggle.selected) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(180),
        label = "joinedSegmentTint",
    )
    Box(
        Modifier
            .size(width, 40.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = toggle.onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            toggle.icon,
            contentDescription = toggle.label,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Cover swipe
// ---------------------------------------------------------------------------------------------

/** How far the cover has to travel, as a share of its own width, before letting go changes track. */
private const val CoverCommitFraction = 0.28f

/** How fast a short flick has to be to change track without crossing [CoverCommitFraction]. */
private const val CoverFlingVelocity = 1_200f

/** How long the finger has to stand still before the drag is given up on. */
internal const val CoverHoldMillis = 400L

/**
 * Which way a release sends the queue: -1 is the next track (the cover travelled left), +1 is the
 * previous one, 0 means it springs back. Pure so the rule can be read and tested without a finger.
 */
internal fun coverSwipeOutcome(
    offsetPx: Float,
    widthPx: Float,
    velocityPxPerSecond: Float,
    commitFraction: Float = CoverCommitFraction,
    flingVelocity: Float = CoverFlingVelocity,
): Int {
    if (widthPx <= 0f || offsetPx == 0f) return 0
    val fraction = offsetPx / widthPx
    if (fraction <= -commitFraction) return -1
    if (fraction >= commitFraction) return 1
    // A flick only counts when it points the way the cover has actually moved: a wobble at the end
    // of a drag that otherwise stayed put must not skip a track.
    if (velocityPxPerSecond <= -flingVelocity && fraction < 0f) return -1
    if (velocityPxPerSecond >= flingVelocity && fraction > 0f) return 1
    return 0
}

/** A finger that has not moved for [holdMillis] cancels the swipe, however far it had travelled. */
internal fun coverHoldCancels(idleMillis: Long, holdMillis: Long = CoverHoldMillis): Boolean =
    idleMillis >= holdMillis

/** Springs back with one small overshoot, which is what makes it read as elastic, not snapped. */
private val CoverRestSpring = spring<Float>(dampingRatio = 0.55f, stiffness = 420f)

/** The cover leaves the stage in one short push; no bounce, the next one is already arriving. */
private val CoverCommitTween = tween<Float>(durationMillis = 170, easing = FastOutLinearInEasing)

/**
 * The cover follows the finger horizontally; on release it either completes or springs back.
 *
 * Vertical drags are never claimed: the detector waits for *horizontal* touch slop and gives up the
 * moment the finger moves mostly downwards, which leaves the queue's scroll and the swipe-to-dismiss
 * untouched. A finger that stops moving for [CoverHoldMillis] cancels the swipe outright — the cover
 * springs home, stops tracking, and no release can carry it past the commit threshold.
 */
@Composable
private fun SwipeableCover(
    canSwipeForward: Boolean,
    canSwipeBack: Boolean,
    onSwipe: (Int) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    var offsetPx by remember { mutableFloatStateOf(0f) }
    var widthPx by remember { mutableFloatStateOf(0f) }
    var heldStill by remember { mutableStateOf(false) }
    var settleJob by remember { mutableStateOf<Job?>(null) }
    var committing by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var cancelled by remember { mutableStateOf(false) }
    var lastMoveAt by remember { mutableLongStateOf(0L) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current

    fun settle(target: Float, spec: AnimationSpec<Float>, travel: Int = 0) {
        settleJob?.cancel()
        val start = offsetPx
        settleJob = scope.launch {
            animate(start, target, animationSpec = spec) { value, _ -> offsetPx = value }
            if (travel != 0) {
                // The cover is off the edge by now: put it back at rest in the same frame the new
                // one starts sliding in, so the swap itself cannot be seen.
                offsetPx = 0f
                committing = false
                onSwipe(travel)
            }
        }
    }

    // The hold is watched from outside the gesture: while the finger stands still no pointer event
    // arrives at all, so nothing inside the drag loop could ever notice the pause. A ticker on the
    // composition's own scope does, and it can start the spring home while the finger is still down.
    LaunchedEffect(Unit) {
        while (true) {
            delay(CoverHoldMillis / 4)
            if (!dragging || cancelled) continue
            if (coverHoldCancels(SystemClock.uptimeMillis() - lastMoveAt)) {
                cancelled = true
                heldStill = true
                settle(0f, CoverRestSpring)
            }
        }
    }

    Box(
        modifier
            .onSizeChanged { widthPx = it.width.toFloat() }
            .graphicsLayer {
                val progress = if (widthPx > 0f) (offsetPx / widthPx).coerceIn(-1f, 1f) else 0f
                val distance = abs(progress)
                translationX = offsetPx
                rotationZ = progress * 5f
                val scale = (1f - distance * 0.06f) * if (heldStill) 0.985f else 1f
                scaleX = scale
                scaleY = scale
                alpha = 1f - distance * 0.2f
            }
            .pointerInput(canSwipeForward, canSwipeBack) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (committing) return@awaitEachGesture
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    var lastX = down.position.x
                    var travel = 0f
                    val slop = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
                        change.consume()
                        lastX = change.position.x
                        travel = over
                        tracker.addPosition(change.uptimeMillis, change.position)
                    } ?: return@awaitEachGesture
                    settleJob?.cancel()
                    offsetPx = (offsetPx + travel).coerceIn(-widthPx, widthPx)
                    cancelled = false
                    lastMoveAt = slop.uptimeMillis
                    dragging = true
                    try {
                        horizontalDrag(slop.id) { change ->
                            val dx = change.position.x - lastX
                            lastX = change.position.x
                            tracker.addPosition(change.uptimeMillis, change.position)
                            if (abs(dx) >= 1f) lastMoveAt = change.uptimeMillis
                            if (!cancelled) {
                                offsetPx = (offsetPx + dx).coerceIn(-widthPx, widthPx)
                            }
                        }
                    } finally {
                        dragging = false
                    }
                    heldStill = false
                    if (cancelled) return@awaitEachGesture
                    val travelled = coverSwipeOutcome(offsetPx, widthPx, tracker.calculateVelocity().x)
                    val allowed = when {
                        travelled < 0 -> canSwipeForward
                        travelled > 0 -> canSwipeBack
                        else -> false
                    }
                    if (travelled == 0 || !allowed) {
                        settle(0f, CoverRestSpring)
                    } else {
                        committing = true
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        settle(travelled * widthPx * 1.06f, CoverCommitTween, travelled)
                    }
                }
            }
    ) { content() }

    // The cover is the element shared with the now-playing bar: it is the one thing that is the same
    // object in both places, so it is the one thing that travels.
}

/** The cover itself: a big rounded square with deeper corners than any list thumbnail. */
@Composable
private fun PlayerCover(url: String?) {
    val shape = RoundedCornerShape(32.dp)
    val pixels = with(LocalDensity.current) { 512.dp.roundToPx() }
    val model = ArtworkUrls.at(url, pixels)
    Box(
        Modifier
            .fillMaxSize()
            .shadow(18.dp, shape, clip = false)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        if (model == null) {
            Icon(
                Icons.Filled.Album,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxSize(0.32f),
            )
        } else {
            AsyncImage(
                model = model,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** Which way the incoming cover and title travel in from, and how far. */
private fun trackChange(direction: Int, distanceDivisor: Int): ContentTransform =
    ContentTransform(
        targetContentEnter = slideInHorizontally(
            animationSpec = spring(dampingRatio = 0.78f, stiffness = 340f),
            initialOffsetX = { width -> width * direction / distanceDivisor },
        ) + fadeIn(tween(150)) +
            scaleIn(
                animationSpec = spring(dampingRatio = 0.8f, stiffness = 380f),
                initialScale = 0.88f,
            ),
        initialContentExit = slideOutHorizontally(
            animationSpec = spring(dampingRatio = 0.9f, stiffness = 420f),
            targetOffsetX = { width -> -width * direction / distanceDivisor },
        ) + fadeOut(tween(110)) +
            scaleOut(
                animationSpec = spring(dampingRatio = 0.9f, stiffness = 420f),
                targetScale = 0.92f,
            ),
        // The cover keeps its box while the two of them cross, so no size animation is wanted.
        sizeTransform = SizeTransform(clip = false),
    )

// ---------------------------------------------------------------------------------------------
// Top bar
// ---------------------------------------------------------------------------------------------

/**
 * The segmented pill in the middle is the reference player's audio/video switch. Norppa has no video
 * stream to switch to, so the same shape switches between the two things the player really has: the
 * track in your hand, and the queue behind it.
 */
@Composable
private fun PlayerTopBar(
    showQueue: Boolean,
    onShowQueue: (Boolean) -> Unit,
    preparing: Boolean,
    onClose: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .height(56.dp),
    ) {
        SoftCircle(
            onClick = onClose,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .size(44.dp),
        ) {
            Icon(
                Icons.Filled.KeyboardArrowDown,
                contentDescription = "Close player",
                modifier = Modifier.size(26.dp),
            )
        }
        PaneSegments(
            showQueue = showQueue,
            onSelect = onShowQueue,
            modifier = Modifier.align(Alignment.Center),
        )
        // Fixed-size slot: a loading indicator that changed the row's height would push the whole
        // player down every time a seek buffers (and move the seek bar out from under the finger),
        // so buffering is shown on the play button instead and only the first-byte wait lands here.
        Box(Modifier.align(Alignment.CenterEnd).size(44.dp), contentAlignment = Alignment.Center) {
            if (preparing) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            }
        }
    }
}

@Composable
private fun SoftCircle(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Box(
            Modifier.padding(horizontal = 13.dp),
            contentAlignment = Alignment.Center,
        ) { content() }
    }
}

@Composable
private fun PaneSegments(
    showQueue: Boolean,
    onSelect: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PaneSegment(
            icon = Icons.Filled.Headphones,
            label = "Now playing",
            selected = !showQueue,
            onClick = { onSelect(false) },
        )
        PaneSegment(
            icon = Icons.AutoMirrored.Filled.QueueMusic,
            label = "Queue",
            selected = showQueue,
            onClick = { onSelect(true) },
        )
    }
}

@Composable
private fun PaneSegment(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val container by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        animationSpec = tween(180),
        label = "segmentContainer",
    )
    val tint by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(180),
        label = "segmentTint",
    )
    // The selection is a spring, so the glyph pops into the chosen pane instead of dissolving in.
    val scale by animateFloatAsState(
        targetValue = if (selected) 1f else 0.9f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = 700f),
        label = "segmentScale",
    )
    Box(
        Modifier
            .clip(CircleShape)
            .background(container)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier
                .size(20.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Seek, transport, actions
// ---------------------------------------------------------------------------------------------

/**
 * A slim bar with no tick marks and a dot instead of a knob. It is still a real Slider underneath,
 * so a tap, a drag, right-to-left layouts and TalkBack all behave the way they did.
 */
@Composable
private fun CircleTransport(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.size(60.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(30.dp))
        }
    }
}

/**
 * One wide pill, with the word in it: the reference player's transport is a sentence ("Play"), not
 * a triangle. The glyph and the word morph through a spring — the pill widens and narrows as the
 * word changes, so pressing it reads as the button changing shape rather than an icon swap.
 */
@Composable
private fun PlayPill(
    isPlaying: Boolean,
    buffering: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onToggle,
        modifier = modifier.height(64.dp),
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (buffering) {
                CircularProgressIndicator(
                    Modifier.size(26.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            } else {
                AnimatedContent(
                    targetState = isPlaying,
                    transitionSpec = {
                        ContentTransform(
                            targetContentEnter = scaleIn(
                                animationSpec = spring(dampingRatio = 0.5f, stiffness = 700f),
                                initialScale = 0.55f,
                            ) + fadeIn(tween(90)),
                            initialContentExit = scaleOut(
                                animationSpec = spring(dampingRatio = 0.55f, stiffness = 700f),
                                targetScale = 0.55f,
                            ) + fadeOut(tween(90)),
                            // The pill itself widens and narrows on a spring: "Play" and "Pause" are
                            // different widths, and a snap between them reads as a different button.
                            sizeTransform = SizeTransform(
                                clip = false,
                                sizeAnimationSpec = { _, _ ->
                                    spring(dampingRatio = 0.7f, stiffness = 520f)
                                },
                            ),
                        )
                    },
                    label = "playPause",
                ) { playing ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(28.dp),
                        )
                        Text(
                            if (playing) "Pause" else "Play",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
            }
        }
    }
}

/** The favourite pill beside the title: a rounded button, and a bounce when it takes. */
@Composable
private fun LikePill(liked: Boolean, onToggle: () -> Unit) {
    val bounce = remember { Animatable(1f) }
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(liked) {
        if (!settled) {
            // Opening the player on an already-liked track must not bounce at you.
            settled = true
            return@LaunchedEffect
        }
        bounce.snapTo(1.3f)
        bounce.animateTo(1f, spring(dampingRatio = 0.32f, stiffness = 600f))
    }
    val container by animateColorAsState(
        targetValue = if (liked) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        animationSpec = tween(180),
        label = "likeContainer",
    )
    val tint by animateColorAsState(
        targetValue = if (liked) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(180),
        label = "likeTint",
    )
    Surface(
        onClick = onToggle,
        modifier = Modifier.size(width = 64.dp, height = 44.dp),
        shape = RoundedCornerShape(50),
        color = container,
        contentColor = tint,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(
                if (liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                contentDescription = if (liked) "Unlike" else "Like",
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer {
                        scaleX = bounce.value
                        scaleY = bounce.value
                    },
            )
        }
    }
}

/** One of the small pills under the transport. Whatever is inside it is the pill's content. */
@Composable
private fun ActionPill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val container by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        animationSpec = tween(180),
        label = "actionContainer",
    )
    val tint by animateColorAsState(
        targetValue = when {
            !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
            selected -> MaterialTheme.colorScheme.onSecondaryContainer
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(180),
        label = "actionTint",
    )
    Surface(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minWidth = 46.dp, minHeight = 40.dp),
        shape = RoundedCornerShape(50),
        color = container,
        contentColor = tint,
        enabled = enabled,
    ) {
        Box(
            Modifier.padding(horizontal = 13.dp),
            contentAlignment = Alignment.Center,
        ) { content() }
    }
}

/** A download ring with the percentage inside it, in the space a 20dp glyph would take. */
@Composable
private fun ProgressWithPercent(fraction: Float) {
    Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(
            progress = { fraction },
            modifier = Modifier.size(24.dp),
            strokeWidth = 2.5.dp,
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        )
        Text(
            "${(fraction * 100).toInt()}",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
            color = MaterialTheme.colorScheme.primary,
        )
    }
}
@Composable
private fun StreamDetailsSheet(
    audio: AudioStats?,
    track: Track,
    scrobble: ScrobblePreview?,
    scrobbleExpected: Boolean,
    onCorrect: (Track, String, String) -> Unit,
    onForget: (Long) -> Unit,
) {
    // The one place a title is never cut off, and where everything api-v2 handed us is written out.
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Dimens.screenPadding)
            .padding(bottom = 32.dp),
    ) {
        Text(
            "Stream details",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = 8.dp),
        )
        Text(
            track.title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = 8.dp),
        )
        val subtitle = listOfNotNull(
            track.artist.takeIf { it.isNotBlank() },
            track.publisher_metadata?.album_title?.takeIf { it.isNotBlank() },
        ).joinToString("  ·  ")
        if (subtitle.isNotEmpty()) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }

        DetailSection("Stream")
        DetailRow("Codec", audio?.codec ?: "—")
        DetailRow("Sample rate", audio?.sampleRateHz?.let { "$it Hz" } ?: "—")
        DetailRow(
            "Channels",
            audio?.channels?.let {
                when (it) {
                    1 -> "Mono (1)"
                    2 -> "Stereo (2)"
                    else -> "$it"
                }
            } ?: "—",
        )
        DetailRow("Bitrate", audio?.bitrateKbps?.let { "$it kbps" } ?: "—")
        DetailRow("Delivery", audio?.protocol ?: "—")
        if (track.isDrm) DetailRow("Encryption", "CENC · Widevine L3")
        if (audio == null) {
            Text(
                "Waiting for the decoder to report the stream.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        DetailSection("Track")
        DetailRow("Album", track.publisher_metadata?.album_title ?: "—")
        DetailRow("Label", track.label_name ?: "—")
        DetailRow("Genre", track.genre?.takeIf { it.isNotBlank() } ?: "—")
        DetailRow("Released", dateOf(track.release_date) ?: "—")
        DetailRow("Uploaded", dateOf(track.created_at) ?: "—")
        DetailRow("Duration", durationOf(track))
        track.playback_count?.let { DetailRow("Plays", grouped(it)) }
        track.likes_count?.let { DetailRow("Likes", grouped(it)) }
        track.comment_count?.let { DetailRow("Comments", grouped(it)) }
        DetailRow("Policy", track.policy ?: "—")
        DetailRow(
            "Playable",
            when {
                track.isGoPlusLocked -> "Go+ only"
                track.isDrm -> "Yes · Widevine"
                !track.streamable -> "No"
                else -> "Yes"
            },
        )
        DetailRow("ISRC", track.isrc ?: track.publisher_metadata?.isrc ?: "—")
        DetailRow("Permalink", track.permalink_url ?: "—")
        DetailRow("Track id", track.id.toString())

        // Only when a service would actually receive it: a scrobble section with nothing connected
        // describes a thing that is not happening. The reading, its source and the reasoning behind
        // it are one component, so the section says one thing instead of a table row per field.
        if (scrobble != null) {
            ScrobbleThinking(
                preview = scrobble,
                onCorrect = { correctedArtist, correctedTitle ->
                    onCorrect(track, correctedArtist, correctedTitle)
                },
                onForget = { onForget(track.id) },
            )
        } else if (scrobbleExpected) {
            // The reading is a parse and a database read, so it lands a beat after the sheet opens.
            // The section is reserved at once so nothing below it shifts when it arrives.
            DetailSection("Scrobbling")
            Spacer(Modifier.height(6.dp))
            Text(
                "Working out what this would be scrobbled as…",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Two states in one dialog: the list of your playlists, and the name field for a new one. Both act
 * on the track that was open when the sheet was dismissed.
 */
@Composable
private fun AddToPlaylistDialog(
    playlists: List<Playlist>?,
    onDismiss: () -> Unit,
    onPick: (Playlist) -> Unit,
    onCreate: (String) -> Unit,
) {
    var creating by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }

    if (creating) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("New playlist") },
            text = {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Name") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = { onCreate(title) }, enabled = title.isNotBlank()) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to playlist") },
        text = {
            when {
                playlists == null -> LoadingBox()
                else -> Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    if (playlists.isEmpty()) {
                        Text(
                            "You have no playlists yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    playlists.forEach { playlist ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onPick(playlist) }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(playlist.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                                Text(
                                    buildString {
                                        append(trackCountLabel(playlist.track_count))
                                        if (playlist.isPrivate) append("  ·  private")
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { creating = true }) { Text("New playlist") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** `2024-05-31T09:12:47Z` → `2024-05-31`. */
private fun dateOf(timestamp: String?): String? =
    timestamp?.substringBefore('T')?.takeIf { it.length >= 10 } ?: timestamp

private fun durationOf(track: Track): String =
    formatDuration(track.full_duration ?: track.duration)

/** Exact digits: "21,267", not "21.3K" — this panel is meant to be read, not skimmed. */
private fun grouped(value: Long): String = "%,d".format(value)

/**
 * The payload is the bare permalink: SoundCloud's own page already carries the player, the cover
 * and the artist, so any text the app wrapped around the link would only compete with the preview
 * the receiving app builds from it. A chooser title is left to the system for the same reason —
 * the heading would repeat what the content description already says.
 */
private fun shareTrack(context: Context, link: String?) {
    val permalink = link ?: return
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, permalink)
    context.startActivity(Intent.createChooser(send, null))
}

/** An `OutlinedTextField`'s minimum height; the send button matches it so the row reads as one line. */
private val FIELD_HEIGHT = 56.dp

@Composable
private fun CommentsSheetContent(
    state: CommentsUiState,
    onDraft: (String) -> Unit,
    onPost: () -> Unit,
    onReply: (String?) -> Unit,
    onCancelReply: () -> Unit,
    onDelete: (Comment) -> Unit,
    onLike: (Comment) -> Unit,
    onSeek: (Long) -> Unit,
    onLoadMore: () -> Unit,
    onOpenProfile: (Long) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 24.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.screenPadding, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Comments",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            if (state.total > 0) {
                Text(
                    formatCount(state.total),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        when {
            state.loading -> LoadingBox()
            state.failed && state.comments.isEmpty() -> EmptyState("Comments did not load")
            state.comments.isEmpty() -> EmptyState("No comments yet")
            else -> LazyColumn(Modifier.height(420.dp)) {
                items(state.comments, key = { it.id }) { comment ->
                    CommentRow(
                        comment = comment,
                        mine = state.myUserId != null && comment.user?.id == state.myUserId,
                        canReply = state.canPost,
                        onSeek = onSeek,
                        onReply = { onReply(comment.user?.username) },
                        onDelete = { onDelete(comment) },
                        onLike = { onLike(comment) },
                        onProfile = {
                            comment.user?.id?.takeIf { it > 0L }?.let(onOpenProfile)
                        },
                    )
                }
                if (state.hasMore) {
                    item {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (state.loadingMore) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            } else {
                                // Arriving at the end is the request for the next page; no button.
                                LaunchedEffect(state.comments.size) { onLoadMore() }
                            }
                        }
                    }
                }
            }
        }
        CommentComposer(
            state = state,
            onDraft = onDraft,
            onPost = onPost,
            onCancelReply = onCancelReply,
        )
    }
}

@Composable
private fun CommentRow(
    comment: Comment,
    mine: Boolean,
    canReply: Boolean,
    onSeek: (Long) -> Unit,
    onReply: () -> Unit,
    onDelete: () -> Unit,
    onLike: () -> Unit,
    onProfile: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.screenPadding, vertical = 8.dp),
    ) {
        // The face is the way to their profile, the way it is everywhere else on the web.
        Artwork(
            comment.user?.avatar_url,
            32.dp,
            radius = 50.dp,
            modifier = Modifier.clickable(enabled = (comment.user?.id ?: 0L) > 0L) { onProfile() },
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    comment.user?.username ?: "someone",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                // When it was written, where the web player puts it: right after who wrote it.
                formatAge(comment.created_at)?.let { age ->
                    Spacer(Modifier.width(6.dp))
                    Text(
                        age,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                // A comment's timestamp is a seek target. The tint alone did not say that, so it
                // gets a chip's body: something with an edge reads as pressable.
                comment.timestamp?.takeIf { it > 0L }?.let { at ->
                    Spacer(Modifier.width(6.dp))
                    Text(
                        formatDuration(at),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                            .clickable { onSeek(at) }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Text(
                comment.body.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 2.dp),
            )
            // Actions live under the comment they belong to, labelled. An icon pinned to the header
            // row's right edge floats free of the text and reads as decoration.
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Only a signed-in account can react, and a comment that has not reached the server
                // yet has no id to react to.
                if (canReply && comment.id > 0L) {
                    CommentAction(
                        // The count is the label: with a heart in front of it, a zero says the same
                        // thing as the word would, and a count is what the eye is looking for.
                        label = formatCount(comment.likes.toLong()),
                        icon = if (comment.liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        onClick = onLike,
                        tint = if (comment.liked) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (canReply) {
                    CommentAction("Reply", Icons.AutoMirrored.Filled.Reply, onReply)
                }
                if (mine) {
                    CommentAction(
                        "Delete",
                        Icons.Filled.Delete,
                        onDelete,
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun CommentAction(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    tint: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 6.dp),
        modifier = Modifier.height(32.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = tint)
    }
}

@Composable
private fun CommentComposer(
    state: CommentsUiState,
    onDraft: (String) -> Unit,
    onPost: () -> Unit,
    onCancelReply: () -> Unit,
) {
    if (!state.canPost) {
        Text(
            "Sign in to comment",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Dimens.screenPadding, vertical = 12.dp),
        )
        return
    }
    Column(Modifier.padding(horizontal = Dimens.screenPadding, vertical = 8.dp)) {
        state.replyTo?.let { name ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Replying to @$name",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onCancelReply, modifier = Modifier.size(28.dp)) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = "Cancel reply",
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
        Row(verticalAlignment = Alignment.Bottom) {
            OutlinedTextField(
                value = state.draft,
                onValueChange = onDraft,
                modifier = Modifier.weight(1f),
                placeholder = { Text("Write a comment") },
                textStyle = MaterialTheme.typography.bodyMedium,
                maxLines = 3,
                shape = RoundedCornerShape(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            // Same height as the text field it sits next to, or it reads as a smaller second
            // element rather than the field's action.
            FilledIconButton(
                onClick = onPost,
                enabled = state.draft.isNotBlank() && !state.posting,
                modifier = Modifier.size(FIELD_HEIGHT),
            ) {
                if (state.posting) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Post comment",
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}
