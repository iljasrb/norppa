package app.norppa.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButtonShapes
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxDefaults
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonColors
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.data.folderDisplayName
import app.norppa.data.model.ArtworkUrls
import app.norppa.data.model.Comment
import app.norppa.data.model.Track
import app.norppa.data.model.TrackLinks
import app.norppa.data.repo.ExportProgress
import app.norppa.playback.DownloadStatus
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalPlayback
import app.norppa.ui.LocalSession
import app.norppa.ui.components.AddToPlaylistDialog
import app.norppa.ui.components.AppMenu
import app.norppa.ui.components.Artwork
import app.norppa.ui.components.BackdropAnchor
import app.norppa.ui.components.CastDeviceDialog
import app.norppa.ui.components.CoverBackdrop
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.Haptic
import app.norppa.ui.components.LoadingBox
import app.norppa.ui.components.Neighbours
import app.norppa.ui.components.SectionHeader
import app.norppa.ui.components.TrackRow
import app.norppa.ui.components.TrackStrip
import app.norppa.ui.components.collectIsHeldAsState
import app.norppa.ui.components.fadedEdges
import app.norppa.ui.components.formatAge
import app.norppa.ui.components.formatCount
import app.norppa.ui.components.formatDuration
import app.norppa.ui.components.neighbours
import app.norppa.ui.components.pressScale
import app.norppa.ui.components.rememberHaptics
import app.norppa.ui.components.rememberTrackStripState
import app.norppa.ui.components.shareLink
import app.norppa.ui.components.trackCountLabel
import app.norppa.ui.theme.Dimens
import app.norppa.ui.theme.Motion
import app.norppa.ui.theme.itemMotion
import coil.compose.AsyncImage
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    onBack: () -> Unit,
    /**
     * The sheet's nested-scroll connection. The queue hands its downward surplus to the sheet, which
     * is what lets a pull anywhere on the player close it once there is nothing left to scroll.
     */
    scroll: NestedScrollConnection? = null,
    viewModel: PlayerViewModel = hiltViewModel(),
    commentsViewModel: CommentsViewModel = hiltViewModel(),
) {
    val playback = LocalPlayback.current
    val actions = LocalAppActions.current
    val state by playback.state.collectAsStateWithLifecycle()
    val likedIds by viewModel.likedIds.collectAsStateWithLifecycle()
    val repostedIds by viewModel.repostedIds.collectAsStateWithLifecycle()
    val repostBusy by viewModel.repostBusy.collectAsStateWithLifecycle()
    val coverBackdrop by viewModel.coverBackdrop.collectAsStateWithLifecycle()
    val signedIn by LocalSession.current.loggedIn.collectAsStateWithLifecycle()
    val myPlaylists by viewModel.playlists.collectAsStateWithLifecycle()
    val downloadStatuses by viewModel.downloadStatuses.collectAsStateWithLifecycle()
    val pendingDownloads by viewModel.pendingDownloads.collectAsStateWithLifecycle()
    val castState by viewModel.castState.collectAsStateWithLifecycle()
    val castDevices by viewModel.castDevices.collectAsStateWithLifecycle()
    val castEnabled by viewModel.castEnabled.collectAsStateWithLifecycle()
    val track = state.current

    var showCastDialog by remember { mutableStateOf(false) }

    var showComments by remember(track?.id) { mutableStateOf(false) }
    var showDetails by remember(track != null) { mutableStateOf(false) }
    var playlistTrack by remember { mutableStateOf<Track?>(null) }
    var captionFor by remember { mutableStateOf<Track?>(null) }
    var captionDraft by remember { mutableStateOf("") }
    var dragValue by remember(track?.id, state.index) { mutableStateOf<Float?>(null) }
    var pendingSeekMs by remember(track?.id, state.index) { mutableStateOf<Long?>(null) }
    val duration = state.durationMs.takeIf { it > 0 } ?: (track?.duration ?: 0L)
    val canSeek = duration > 0 && !state.preparing
    val seekTo: (Long) -> Unit = { position ->
        if (canSeek) {
            val target = position.coerceIn(0L, duration)
            pendingSeekMs = target
            playback.seekTo(target)
        }
    }
    LaunchedEffect(state.positionMs, pendingSeekMs) {
        val target = pendingSeekMs ?: return@LaunchedEffect
        if (abs(state.positionMs - target) <= PositionTickMs) pendingSeekMs = null
    }
    LaunchedEffect(pendingSeekMs) {
        if (pendingSeekMs != null) {
            delay(2_000)
            pendingSeekMs = null
        }
    }
    val commentsState by commentsViewModel.state.collectAsStateWithLifecycle()
    val exports by viewModel.exports.collectAsStateWithLifecycle()
    val scrobblePreview by viewModel.scrobblePreview.collectAsStateWithLifecycle()
    val smartNames by viewModel.smartNames.collectAsStateWithLifecycle()
    val askForFolder by viewModel.askForFolder.collectAsStateWithLifecycle()
    val commentCount = if (track != null && commentsState.trackId == track.id) {
        commentsState.total
    } else {
        track?.comment_count
    }

    if (showDetails && track != null) {
        val detailsState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(onDismissRequest = { showDetails = false }, sheetState = detailsState) {
            TrackInfoSheet(
                track = track,
                audio = state.audio,
                audioLoading = state.preparing || state.buffering,
                commentCount = commentCount,
                scrobble = scrobblePreview?.takeIf { it.first == track.id }?.second,
                onCorrect = viewModel::correctScrobble,
                onForget = viewModel::forgetScrobbleCorrection,
            )
        }
    }

    captionFor?.let { target ->
        RepostCaptionDialog(
            track = target,
            draft = captionDraft,
            onDraft = { captionDraft = it },
            onDismiss = { captionFor = null },
            onConfirm = {
                captionFor = null
                viewModel.repostWithCaption(target, captionDraft)
            },
        )
    }

    playlistTrack?.let { target ->
        LaunchedEffect(target.id) { viewModel.loadPlaylists() }
        AddToPlaylistDialog(
            playlists = myPlaylists,
            onDismiss = { playlistTrack = null },
            onPick = { playlist ->
                playlistTrack = null
                viewModel.addToPlaylist(playlist.id, playlist.title, target)
            },
            onCreate = { title ->
                playlistTrack = null
                viewModel.createPlaylistWith(title, target)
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

    if (showComments && track != null && commentsState.trackId == track.id) {
        LaunchedEffect(commentsState.message) {
            if (commentsState.message != null) {
                delay(3_500)
                commentsViewModel.consumeMessage()
            }
        }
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
                onSeek = seekTo,
                onLoadMore = commentsViewModel::loadMore,
                onRetry = { commentsViewModel.load(track.id, track.comment_count ?: 0L) },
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

    val drag = dragValue
    val shownPositionMs = drag?.let { (it * duration).toLong() } ?: pendingSeekMs ?: state.positionMs
    val targetFraction = if (duration > 0) {
        (shownPositionMs.toFloat() / duration).coerceIn(0f, 1f)
    } else 0f

    // The player reports a position twice a second, so a fraction read straight off the state would
    // step the thumb twice a second too. It is animated across one report instead — the same
    // treatment the mini bar in the app already gets — and *snapped*, never slid, when the change is
    // not a tick: a seek, a new track, a resume from the start. Only ticks are worth animating.
    val smoothFraction = remember(track.id, state.index) { Animatable(targetFraction) }
    LaunchedEffect(targetFraction, drag != null, pendingSeekMs != null, state.isPlaying) {
        val jumpedMs = abs(targetFraction - smoothFraction.value) * duration
        if (drag != null || pendingSeekMs != null || !state.isPlaying || jumpedMs > SmoothingSnapMs) {
            smoothFraction.snapTo(targetFraction)
        } else {
            smoothFraction.animateTo(
                targetValue = targetFraction,
                animationSpec = tween(durationMillis = PositionTickMs, easing = LinearEasing),
            )
        }
    }
    val queueState = rememberLazyListState()
    // Which pane the pill in the top bar is on.
    var showQueue by rememberSaveable { mutableStateOf(false) }
    val haptics = rememberHaptics()
    val onShowQueue: (Boolean) -> Unit = {
        haptics(Haptic.STEP)
        dragValue = null
        showQueue = it
    }

    val playing = if (state.queue.isEmpty()) 0 else state.index.coerceIn(0, state.queue.lastIndex)

    val seekRow: @Composable () -> Unit = {
        SeekBlock(
            fraction = if (drag != null || pendingSeekMs != null) targetFraction else smoothFraction.value,
            positionLabel = formatDuration(shownPositionMs),
            durationLabel = if (duration > 0) formatDuration(duration) else "–:––",
            enabled = canSeek,
            playing = state.isPlaying,
            onValueChange = { dragValue = it },
            onValueChangeCancelled = { dragValue = null },
            onValueChangeFinished = {
                dragValue?.let { seekTo((it * duration).toLong()) }
                dragValue = null
            },
        )
    }
    val transportRow: @Composable () -> Unit = {
        TransportGroup(
            playWhenReady = state.playWhenReady,
            buffering = state.buffering || state.preparing,
            liked = track.id in likedIds,
            onPrevious = playback::previous,
            onToggle = playback::togglePlayPause,
            onLike = { viewModel.toggleLike(track) },
            onNext = playback::next,
            showLike = signedIn,
            modifier = Modifier.fillMaxWidth().padding(horizontal = PlayerMargin),
        )
    }
    val permalink = TrackLinks.permalink(track)
    val options = TrackOptions(
        onStartStation = { playback.startTrackStation(track) },
        onOpenArtist = track.user?.id?.let { id ->
            {
                actions.openArtist(id)
                onBack()
            }
        },
        reposted = track.id in repostedIds,
        repostBusy = repostBusy,
        onRepost = if (signedIn) ({ viewModel.toggleRepost(track) }) else null,
        onRepostWithCaption = if (signedIn) ({
            captionDraft = ""
            captionFor = track
        }) else null,
        onShare = permalink?.let { url -> { shareLink(context, url, track.title) } },
    )
    val backdropAnchor = remember { BackdropAnchor() }
    if (coverBackdrop) CoverBackdrop(track.artwork_url, backdropAnchor, dimmed = showQueue)

    Column(
        Modifier
            .fillMaxSize()
            .then(if (scroll != null) Modifier.nestedScroll(scroll) else Modifier)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        PlayerTopBar(
            showQueue = showQueue,
            onShowQueue = onShowQueue,
            onClose = onBack,
            castEnabled = castEnabled,
            castConnected = castState.isConnected,
            onCastClick = { showCastDialog = true },
        )

        val actionRow: @Composable () -> Unit = {
            TrackActions(
                modifier = Modifier.padding(horizontal = PlayerMargin),
                track = track,
                shuffle = state.shuffle,
                onShuffle = playback::toggleShuffle,
                repeatAll = state.repeatAll,
                onRepeat = playback::toggleRepeat,
                onAddToPlaylist = if (signedIn) ({ playlistTrack = track }) else null,
                onComments = {
                    showComments = true
                    commentsViewModel.load(track.id, track.comment_count ?: 0L)
                },
                commentCount = commentCount ?: 0L,
                download = downloadStatuses[track.id],
                pendingDownload = track.id in pendingDownloads,
                export = exports[track.id],
                canExport = viewModel.hasOriginal(track),
                onDownload = { viewModel.download(track) },
                onRemoveDownload = { viewModel.removeDownload(track.id) },
                onExportOriginal = { viewModel.exportOriginal(track) },
                onDetails = { showDetails = true },
                options = options,
            )
        }

        BoxWithConstraints(
            Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            val fontScale = LocalDensity.current.fontScale
            val scrollControls = maxHeight < 400.dp || (fontScale > 1.65f && maxHeight < 500.dp)
            val scrollTrack = scrollControls && !showQueue
            val sectionGap = if (scrollControls) PlayerSectionGap else {
                (maxHeight * 0.03f).coerceIn(PlayerSectionGap, 26.dp)
            }
            val paneHeight = maxHeight
            val queueDirection = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(bottom = sectionGap - PlayerSectionGap)
                    .then(if (scrollTrack) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                verticalArrangement = Arrangement.spacedBy(sectionGap),
            ) {
                AnimatedContent(
                    targetState = showQueue,
                    transitionSpec = { Motion.pane(if (targetState) queueDirection else -queueDirection) },
                    modifier = Modifier.fillMaxWidth().then(
                        if (scrollTrack) Modifier else Modifier.weight(1f),
                    ),
                    label = "Player pane",
                ) { queue ->
                    if (queue) {
                        QueuePane(
                            modifier = Modifier.heightIn(max = paneHeight),
                            queue = state.queue,
                            playing = playing,
                            isPlaying = state.isPlaying,
                            listState = queueState,
                            onPlayAt = playback::playAt,
                            onMove = { from, to -> playback.moveUpcoming(state.queue, from, to) },
                            onRemove = { at -> playback.removeUpcoming(state.queue, at) },
                        )
                    } else {
                        NowPlayingPane(
                            tracks = state.neighbours() ?: Neighbours(null, track, null),
                            smartNames = smartNames,
                            backdropAnchor = backdropAnchor.takeIf { coverBackdrop },
                            options = options,
                            onLike = if (signedIn) ({
                                // Twice on the cover means "I like this", never "I no longer do".
                                if (track.id !in likedIds) viewModel.toggleLike(track)
                            }) else null,
                            canGoBack = playback::canSkipToPrevious,
                            canGoForward = playback::canSkipToNext,
                            onPrevious = playback::skipToPrevious,
                            onNext = playback::next,
                        )
                    }
                }
                seekRow()
                transportRow()
                actionRow()
            }
        }
    }

    if (showCastDialog) {
        CastDeviceDialog(
            devices = castDevices,
            state = castState,
            onDismiss = { showCastDialog = false },
            onStartDiscovery = viewModel::startCastDiscovery,
            onStopDiscovery = viewModel::stopCastDiscovery,
            onDeviceClick = viewModel::castTo,
            onDisconnect = {
                viewModel.disconnectCast()
                showCastDialog = false
            },
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Panes
// ---------------------------------------------------------------------------------------------

/**
 * How often the player reports its position. The thumb is animated across exactly this long, so one
 * report flows into the next instead of the slider stepping twice a second.
 */
private const val PositionTickMs = 500

/**
 * A change in the fraction larger than this many milliseconds of the track is not the position
 * moving on, it is the listener (or a new track) putting the thumb somewhere else. Snapped, not slid.
 */
private const val SmoothingSnapMs = 3_000f

private val CoverSizeMax = 480.dp
private val CoverCorner = 24.dp
private val PlayerSectionGap = 12.dp
private val PlayerMargin = 16.dp
private val SeekGap = 16.dp

@Composable
private fun NowPlayingPane(
    tracks: Neighbours,
    smartNames: SmartNames?,
    /** Null when the cover has no backdrop to lie on. */
    backdropAnchor: BackdropAnchor?,
    options: TrackOptions,
    /** Null for a guest: the write needs an account. */
    onLike: (() -> Unit)?,
    canGoBack: () -> Boolean,
    canGoForward: () -> Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    val track = tracks.current
    val haptics = rememberHaptics()
    val like by rememberUpdatedState(onLike)
    val strip = rememberTrackStripState()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val boundedHeight = constraints.hasBoundedHeight
        // Only for a pane that scrolls; otherwise the cover takes all the room the rest leaves.
        val heightCap = if (boundedHeight) CoverSizeMax else LocalConfiguration.current.screenHeightDp.dp * 0.42f
        var hearts by remember(track.id) { mutableIntStateOf(0) }
        Column(
            Modifier.fillMaxWidth().then(if (boundedHeight) Modifier.fillMaxHeight() else Modifier),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BoxWithConstraints(
                Modifier.fillMaxWidth().then(
                    if (boundedHeight) Modifier.weight(1f) else Modifier,
                ),
                contentAlignment = Alignment.Center,
            ) {
                val room = if (backdropAnchor != null) maxWidth else maxWidth - PlayerMargin * 2
                val side = minOf(room, maxHeight, heightCap, CoverSizeMax)
                // The taps are taken by the parent of the strip: laid over it they would take the swipes too.
                Box(
                    // Without a backdrop the strip is as wide as the pane, so that a swiped cover
                    // leaves over the edge of the screen instead of being cut off at the margin.
                    (backdropAnchor?.run { Modifier.size(side).anchorsBackdrop() }
                        ?: Modifier.fillMaxWidth().height(side))
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onDoubleTap = {
                                    like?.let { like ->
                                        hearts++
                                        haptics(Haptic.LIKE)
                                        like()
                                    }
                                },
                            )
                        },
                ) {
                    TrackStrip(
                        tracks = tracks,
                        canGoBack = canGoBack,
                        canGoForward = canGoForward,
                        onPrevious = onPrevious,
                        onNext = onNext,
                        modifier = Modifier.fillMaxSize().clipToBounds(),
                        state = strip,
                    ) { shown ->
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            PlayerCover(shown.artwork_url, dissolves = backdropAnchor != null, Modifier.size(side))
                        }
                    }
                    HeartBurst(hearts, Modifier.align(Alignment.Center))
                }
            }
            Spacer(Modifier.height(PlayerSectionGap))
            // Switches while the cover is still held, at the point where letting go would change the track.
            AnimatedContent(
                targetState = strip.facing(tracks),
                contentKey = { Triple(it.id, it.title, it.artist) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = PlayerMargin),
                transitionSpec = { Motion.words() },
                label = "title",
            ) { shown ->
                TrackMetadata(
                    track = shown,
                    smartNames = smartNames?.takeIf { it.trackId == shown.id },
                    onOpenArtist = options.onOpenArtist.takeIf { shown.id == track.id },
                )
            }
        }
    }
}

/** The heart a double tap leaves on the cover for a moment. */
@Composable
private fun HeartBurst(count: Int, modifier: Modifier) {
    val scale = remember { Animatable(0f) }
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(count) {
        if (count == 0) return@LaunchedEffect
        scale.snapTo(0.3f)
        alpha.snapTo(1f)
        launch { scale.animateTo(1f, Motion.spatial()) }
        delay(500)
        alpha.animateTo(0f, Motion.effects())
    }
    Surface(
        modifier = modifier.size(104.dp).graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
            this.alpha = alpha.value
        },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Icon(
            Icons.Filled.Favorite,
            contentDescription = null,
            modifier = Modifier.padding(24.dp),
        )
    }
}

/** What can be done with a track besides playing it; null where it does not apply. */
private class TrackOptions(
    val onStartStation: () -> Unit,
    val onOpenArtist: (() -> Unit)?,
    val reposted: Boolean,
    val repostBusy: Boolean,
    val onRepost: (() -> Unit)?,
    val onRepostWithCaption: (() -> Unit)?,
    val onShare: (() -> Unit)?,
)

/** What the player can do that has no button of its own. */
@Composable
private fun TrackOptionsMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    options: TrackOptions,
    /** Null while Track info has its own button. */
    onDetails: (() -> Unit)?,
) {
    @Composable
    fun Option(text: String, icon: ImageVector, enabled: Boolean = true, action: () -> Unit) = DropdownMenuItem(
        text = { Text(text) },
        leadingIcon = { Icon(icon, contentDescription = null) },
        enabled = enabled,
        onClick = {
            onDismiss()
            action()
        },
    )
    AppMenu(expanded = expanded, onDismiss = onDismiss) {
        options.onShare?.let { Option("Share", Icons.Filled.Share, action = it) }
        options.onRepost?.let {
            Option(if (options.reposted) "Remove repost" else "Repost", Icons.Filled.Repeat, !options.repostBusy, it)
        }
        options.onRepostWithCaption?.let {
            Option("Repost with a caption…", Icons.Filled.EditNote, !options.repostBusy, it)
        }
        Option("Start station", Icons.Filled.Radio, action = options.onStartStation)
        onDetails?.let { Option("Track info", Icons.Filled.Info, action = it) }
    }
}

/**
 * Title and artist: as smart scrobbling reads them if it is on, with what the upload says below.
 *
 * The change is one movement: the uploaded names shrink down into the small line and the read ones
 * come up where they were. Both lie in the same room, so nothing around them moves.
 */
@Composable
private fun TrackMetadata(track: Track, smartNames: SmartNames?, onOpenArtist: (() -> Unit)?) {
    val uploaded = track.title to track.artist
    val read = smartNames?.let { it.title to it.artist }?.takeIf { it != uploaded }
    // Kept for the way back, when there is nothing to show any more but it still has to fade.
    var lastRead by remember { mutableStateOf(read) }
    if (read != null) lastRead = read
    val change = animateFloatAsState(
        if (read != null) 1f else 0f,
        tween(480, easing = FastOutSlowInEasing),
        label = "Smart names",
    )
    val beforeEnd by remember { derivedStateOf { change.value < 1f } }
    val afterStart by remember { derivedStateOf { change.value > 0f } }
    // Always room for a title of two lines and the small line, so the cover stays where it is.
    val room = with(LocalDensity.current) {
        val type = MaterialTheme.typography
        type.headlineSmall.lineHeight.toDp() * 2 + type.titleMedium.lineHeight.toDp() +
            type.labelMedium.lineHeight.toDp() + 6.dp
    }
    Box(Modifier.fillMaxWidth().heightIn(min = room), contentAlignment = Alignment.BottomCenter) {
        if (beforeEnd) {
            Names(
                uploaded,
                onOpenArtist,
                Modifier.graphicsLayer {
                    alpha = (1f - change.value / 0.5f).coerceIn(0f, 1f)
                    val scale = 1f - 0.4f * change.value
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(0.5f, 1f)
                },
            )
        }
        val names = lastRead
        if (afterStart && names != null) {
            Column {
                // A better reading can still arrive from the catalogue.
                AnimatedContent(
                    names,
                    modifier = Modifier.graphicsLayer {
                        val shown = ((change.value - 0.35f) / 0.65f).coerceIn(0f, 1f)
                        alpha = shown
                        translationY = (1f - shown) * -8.dp.toPx()
                    },
                    transitionSpec = {
                        ContentTransform(fadeIn(Motion.effects()), fadeOut(Motion.fastEffects()), sizeTransform = null)
                    },
                    contentAlignment = Alignment.BottomCenter,
                    label = "Reading",
                ) { Names(it, onOpenArtist) }
                Text(
                    "${track.title} · ${track.artist}",
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp)
                        .graphicsLayer {
                            alpha = ((change.value - 0.3f) / 0.5f).coerceIn(0f, 1f)
                            val scale = 1f + 0.4f * (1f - change.value)
                            scaleX = scale
                            scaleY = scale
                            transformOrigin = TransformOrigin(0.5f, 1f)
                        }
                        .semantics { contentDescription = "Uploaded as ${track.title}, ${track.artist}" },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** A title over its artist. */
@Composable
private fun Names(names: Pair<String, String>, onOpenArtist: (() -> Unit)?, modifier: Modifier = Modifier) {
    val (title, artist) = names
    val artistLink = if (onOpenArtist != null) {
        Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Open artist profile", onClick = onOpenArtist)
    } else {
        Modifier
    }
    Column(modifier.fillMaxWidth()) {
        Text(
            title,
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            artist,
            modifier = Modifier.fillMaxWidth().then(artistLink).padding(vertical = 2.dp),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun QueuePane(
    queue: List<Track>,
    playing: Int,
    isPlaying: Boolean,
    listState: LazyListState,
    onPlayAt: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onRemove: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val firstUpcoming = playing + 1
    val current = queue.getOrNull(playing)
    // The list also holds the two headers, so a list index is a queue index only after this many items.
    val headers = if (current != null) 2 else 1

    // Occurrences include the playback history so duplicate tracks keep their keys as the queue advances.
    val rowKeys = remember(queue) {
        val occurrences = mutableMapOf<Long, Int>()
        queue.map { track ->
            val occurrence = occurrences.getOrDefault(track.id, 0)
            occurrences[track.id] = occurrence + 1
            "${track.id}:$occurrence"
        }
    }

    // The gesture, the scroll at the edges of the list and the way the passed rows move aside all come
    // from the reorder library: a list of rows that rearrange themselves under a finger is a solved
    // problem, and doing it by hand is what produced a list that jumped around.
    val haptics = rememberHaptics()
    val reorder = rememberReorderableLazyListState(listState) { from, to ->
        val moving = from.index - headers
        val target = to.index - headers
        // A drag can reach the headers; the queue starts after them and nothing above the next track can
        // be displaced, so those are not moves.
        if (moving >= 0 && target >= 0) {
            haptics(Haptic.STEP)
            onMove(firstUpcoming + moving, firstUpcoming + target)
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize().fadedEdges(bottom = 0.06f),
        contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp),
    ) {
        if (current != null) {
            item(key = "queue-current") {
                // No card under the current track: the row carries the same built-in screen padding
                // as the up-next rows below, and reserves the same handle room on the right, so the
                // two lists read as one column with even margins.
                Column {
                    SectionHeader("Now playing")
                    AnimatedContent(
                        targetState = current,
                        contentKey = { Triple(it.id, it.title, it.artist) },
                        transitionSpec = { Motion.words() },
                        label = "Current queue track",
                    ) { shown ->
                        TrackRow(
                            track = shown,
                            isCurrent = true,
                            isPlaying = isPlaying && shown.id == current.id,
                            onClick = { if (shown.id == current.id) onPlayAt(playing) },
                            trailing = { Spacer(Modifier.width(HandleRoom)) },
                        )
                    }
                }
            }
        }
        item(key = "queue-header") {
            val upcoming = (queue.size - firstUpcoming).coerceAtLeast(0)
            AnimatedContent(
                targetState = upcoming,
                transitionSpec = { Motion.words() },
                label = "Upcoming track count",
            ) { count ->
                SectionHeader("Up next", subtitle = if (count > 0) trackCountLabel(count) else "No upcoming tracks")
            }
        }
        itemsIndexed(
            items = queue.drop(firstUpcoming),
            key = { offset, _ -> rowKeys[firstUpcoming + offset] },
        ) { offset, track ->
            val position = firstUpcoming + offset
            ReorderableItem(
                reorder,
                key = rowKeys[position],
                animateItemModifier = Modifier.animateItem(
                    fadeInSpec = Motion.effects(),
                    placementSpec = Motion.spatial(),
                    fadeOutSpec = Motion.fastEffects(),
                ),
            ) { isDragging ->
                QueueRow(
                    track = track,
                    dragged = isDragging,
                    onClick = { onPlayAt(position) },
                    onRemove = { onRemove(position) },
                    // The handle sits beside the row rather than inside it, so a press on it is a press
                    // on the handle and never on the row, whose own long press opens its menu.
                    handle = {
                        ReorderHandle(Modifier.draggableHandle(
                            interactionSource = remember { MutableInteractionSource() },
                            onDragStarted = { haptics(Haptic.LIFT) },
                            onDragStopped = { haptics(Haptic.DROP) },
                        ))
                    },
                )
            }
        }
    }
}

/**
 * One row of "Up next".
 *
 * The reorder state moves the row up and down; here it only looks picked up while it is in the air.
 * Sideways it is swiped out of the queue, either way.
 */
@Composable
private fun QueueRow(
    track: Track,
    dragged: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    handle: @Composable () -> Unit,
) {
    val lift = animateFloatAsState(if (dragged) 1.03f else 1f, Motion.fastSpatial(), label = "Queue row lift")
    val background by animateColorAsState(
        if (dragged) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent,
        Motion.fastEffects(),
        label = "Queue row background",
    )
    Box(
        Modifier
            .graphicsLayer {
                scaleX = lift.value
                scaleY = lift.value
            }
            .background(background, RoundedCornerShape(14.dp))
            .zIndex(if (dragged) 1f else 0f),
    ) {
        // Remembered, not saved: a row that is put back must not come back already swiped away.
        val threshold = SwipeToDismissBoxDefaults.positionalThreshold
        val swipe = remember { SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled, threshold) }
        val haptics = rememberHaptics()
        LaunchedEffect(swipe.targetValue) {
            if (swipe.targetValue != SwipeToDismissBoxValue.Settled) {
                haptics(Haptic.ARMED)
            }
        }
        SwipeToDismissBox(
            state = swipe,
            onDismiss = {
                haptics(Haptic.REMOVED)
                onRemove()
            },
            backgroundContent = {
                if (swipe.dismissDirection != SwipeToDismissBoxValue.Settled) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.errorContainer)
                            .padding(horizontal = 24.dp),
                        contentAlignment = if (swipe.dismissDirection == SwipeToDismissBoxValue.StartToEnd) {
                            Alignment.CenterStart
                        } else {
                            Alignment.CenterEnd
                        },
                    ) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            },
        ) {
            val moving = swipe.dismissDirection != SwipeToDismissBoxValue.Settled
            Box(Modifier.background(if (moving) MaterialTheme.colorScheme.surfaceContainer else Color.Transparent)) {
                TrackRow(
                    track = track,
                    modifier = Modifier.semantics {
                        customActions = listOf(
                            CustomAccessibilityAction("Remove from queue") {
                                onRemove()
                                true
                            },
                        )
                    },
                    onClick = onClick,
                    trailing = { Spacer(Modifier.width(HandleRoom)) },
                )
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = Dimens.screenPadding - HandleInset),
                ) { handle() }
            }
        }
    }
}

/** The room a queue row leaves for its handle, and how far the handle hangs past the row's padding. */
private val HandleRoom = 40.dp
private val HandleInset = 4.dp
private val HandleSize = 48.dp

/** The grab handle: the reorder modifier on it is what moves the row, and it says so to a screen reader. */
@Composable
private fun ReorderHandle(modifier: Modifier) {
    Box(
        modifier
            .size(HandleSize)
            .semantics { contentDescription = "Reorder track" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Filled.DragHandle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------------------------------------------------------------------------------------------
// The fixed rows
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SeekBlock(
    fraction: Float,
    positionLabel: String,
    durationLabel: String,
    enabled: Boolean,
    playing: Boolean,
    onValueChange: (Float) -> Unit,
    onValueChangeCancelled: () -> Unit,
    onValueChangeFinished: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val cancelSeek by rememberUpdatedState(onValueChangeCancelled)
    var seeking by remember { mutableStateOf(false) }
    LaunchedEffect(interaction) {
        interaction.interactions.collect { event ->
            if (event is DragInteraction.Cancel) {
                seeking = false
                cancelSeek()
            }
        }
    }
    // The seek bar spans the full width, so its ends sit inside the system's edge-swipe (back) zone:
    // without this, starting a drag near either edge runs the predictive-back animation and pulls the
    // panel down instead of scrubbing.
    Column(
        Modifier
            .padding(horizontal = PlayerMargin)
            .systemGestureExclusion(),
    ) {
        val haptics = rememberHaptics()
        // The value belongs to the player; the slider only reports where the finger wants it.
        val slider = remember { SliderState() }
        slider.value = fraction
        Slider(
            state = slider,
            enabled = enabled,
            interactionSource = interaction,
            onValueChange = { value ->
                if (!seeking) {
                    seeking = true
                    haptics(Haptic.LIFT)
                }
                onValueChange(value)
            },
            onValueChangeFinished = {
                seeking = false
                haptics(Haptic.PRESS)
                onValueChangeFinished()
            },
            thumb = {
                SliderDefaults.Thumb(interaction, enabled = enabled, thumbSize = DpSize(4.dp, 32.dp))
            },
            track = {
                // The played part waves while it plays and lies flat when it does not. It ends half a
                // gap short of the value, which leaves the thumb in the middle of the gap.
                BoxWithConstraints {
                    val halfGap = SeekGap / 2 / maxWidth
                    LinearWavyProgressIndicator(
                        progress = { (slider.value - halfGap).coerceAtLeast(0f) },
                        modifier = Modifier.fillMaxWidth(),
                        trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.24f),
                        gapSize = SeekGap,
                        amplitude = { if (playing && !seeking) 1f else 0f },
                    )
                }
            },
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                positionLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                durationLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TrackActions(
    modifier: Modifier,
    track: Track,
    shuffle: Boolean,
    onShuffle: () -> Unit,
    repeatAll: Boolean,
    onRepeat: () -> Unit,
    /** Null hides the action — the guest gate: this write needs an account. */
    onAddToPlaylist: (() -> Unit)?,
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
    options: TrackOptions,
) {
    val downloading = pendingDownload || download?.isActive == true
    val cached = download?.isComplete == true
    var downloadMenu by remember(track.id) { mutableStateOf(false) }
    var moreMenu by remember(track.id) { mutableStateOf(false) }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        // On a narrow screen Track info moves into the menu.
        val showInfo = maxWidth >= ActionHeight * if (onAddToPlaylist != null) 7 else 6
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        ) {
            ActionButton(
                label = "Shuffle",
                onClick = onShuffle,
                shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
                selected = shuffle,
                toggles = true,
                haptic = if (shuffle) Haptic.OFF else Haptic.SHUFFLE,
            ) {
                Icon(Icons.Filled.Shuffle, contentDescription = null, modifier = Modifier.size(20.dp))
            }

            ActionButton(
                label = "Repeat",
                onClick = onRepeat,
                selected = repeatAll,
                toggles = true,
                haptic = if (repeatAll) Haptic.OFF else Haptic.REPEAT,
            ) {
                Icon(Icons.Filled.Repeat, contentDescription = null, modifier = Modifier.size(20.dp))
            }

            ActionButton(
                label = if (commentCount > 0) "Comments, $commentCount" else "Comments",
                onClick = onComments,
            ) {
                Icon(Icons.AutoMirrored.Filled.Comment, contentDescription = null, modifier = Modifier.size(20.dp))
            }

            ActionButton(
                label = when {
                    export != null -> "Exporting original file"
                    downloading -> "Downloading, manage download"
                    cached -> "Saved offline, manage download"
                    canExport -> "Free download"
                    else -> "Download"
                },
                onClick = {
                    if (canExport || cached || downloading) downloadMenu = true else onDownload()
                },
                selected = cached || downloading,
                enabled = export == null,
                menu = {
                    AppMenu(expanded = downloadMenu, onDismiss = { downloadMenu = false }) {
                        when {
                            downloading -> DropdownMenuItem(
                                text = { Text("Cancel download") },
                                onClick = {
                                    downloadMenu = false
                                    onRemoveDownload()
                                },
                            )
                            cached -> DropdownMenuItem(
                                text = { Text("Remove offline download") },
                                onClick = {
                                    downloadMenu = false
                                    onRemoveDownload()
                                },
                            )
                            else -> DropdownMenuItem(
                                text = { Text("Save for offline playback") },
                                onClick = {
                                    downloadMenu = false
                                    onDownload()
                                },
                            )
                        }
                        if (canExport) {
                            DropdownMenuItem(
                                text = { Text("Export original file") },
                                onClick = {
                                    downloadMenu = false
                                    onExportOriginal()
                                },
                            )
                        }
                    }
                },
            ) {
                when {
                    export != null -> ProgressWithPercent(export.fraction)
                    pendingDownload -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    downloading -> ProgressWithPercent(download?.progress ?: 0f)
                    cached -> Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(20.dp))
                    canExport -> FreeDownloadIcon()
                    else -> Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(20.dp))
                }
            }

            onAddToPlaylist?.let { addToPlaylist ->
                ActionButton(label = "Add to playlist", onClick = addToPlaylist) {
                    Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null, modifier = Modifier.size(20.dp))
                }
            }

            if (showInfo) {
                ActionButton(label = "Track info", onClick = onDetails) {
                    Icon(Icons.Filled.Info, contentDescription = null, modifier = Modifier.size(20.dp))
                }
            }

            ActionButton(
                label = "More",
                onClick = { moreMenu = true },
                shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                menu = { TrackOptionsMenu(moreMenu, { moreMenu = false }, options, onDetails.takeUnless { showInfo }) },
            ) {
                if (options.repostBusy) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Filled.MoreVert, contentDescription = null, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

private val ActionHeight = 48.dp

/** For what is not selected: see-through, so it lifts off the backdrop whatever colour that is. */
private val QuietContainer: Color
    @Composable get() = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)

private val PaneColors: ToggleButtonColors
    @Composable get() = ToggleButtonDefaults.colors(
        containerColor = QuietContainer,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        checkedContainerColor = MaterialTheme.colorScheme.primary,
        checkedContentColor = MaterialTheme.colorScheme.onPrimary,
    )

/**
 * The cover. Over a backdrop it [dissolves] into the blurred copy of itself behind it; without one
 * there is nothing to dissolve into, and it is a plain rounded square.
 */
@Composable
private fun PlayerCover(url: String?, dissolves: Boolean, modifier: Modifier = Modifier) {
    val pixels = with(LocalDensity.current) { 512.dp.roundToPx() }
    val model = ArtworkUrls.at(url, pixels)
    Box(
        modifier
            .then(
                if (dissolves) Modifier.fadedEdges(top = 0.24f, bottom = 0.2f)
                else Modifier.clip(RoundedCornerShape(CoverCorner)),
            )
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

// ---------------------------------------------------------------------------------------------
// Top bar
// ---------------------------------------------------------------------------------------------

/**
 * Close on one side, casting on the other, and between them the switch between the track in your
 * hand and the queue behind it.
 */
@Composable
private fun PlayerTopBar(
    showQueue: Boolean,
    onShowQueue: (Boolean) -> Unit,
    onClose: () -> Unit,
    castEnabled: Boolean,
    castConnected: Boolean,
    onCastClick: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = PlayerMargin, vertical = 4.dp)
            .height(56.dp),
    ) {
        SoftCircle(
            onClick = onClose,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .size(48.dp),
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
        if (castEnabled) {
            SoftCircle(
                onClick = onCastClick,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(48.dp),
            ) {
                Icon(
                    if (castConnected) Icons.Filled.CastConnected else Icons.Filled.Cast,
                    contentDescription = if (castConnected) "Cast connected" else "Cast to a device",
                    modifier = Modifier.size(24.dp),
                    tint = if (castConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SoftCircle(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val haptics = rememberHaptics()
    FilledTonalIconButton(
        onClick = {
            haptics(Haptic.PRESS)
            onClick()
        },
        shapes = IconButtonDefaults.shapes(),
        modifier = modifier,
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = QuietContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        content = content,
    )
}

/**
 * The two things the player really has — the track in your hand, and the queue behind it — as a
 * joined pair: connected leading and trailing shapes, icon and word in each half.
 */
@Composable
private fun PaneSegments(
    showQueue: Boolean,
    onSelect: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val trackInteraction = remember { MutableInteractionSource() }
    val queueInteraction = remember { MutableInteractionSource() }
    ButtonGroup(
        overflowIndicator = { ButtonGroupDefaults.OverflowIndicator(it) },
        modifier = modifier.height(48.dp),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        customItem(
            buttonGroupContent = {
                ToggleButton(
                    checked = !showQueue,
                    onCheckedChange = { if (showQueue) onSelect(false) },
                    modifier = Modifier.height(48.dp),
                    shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
                    colors = PaneColors,
                    interactionSource = trackInteraction,
                    icon = {
                        PaneIcon(Icons.Filled.Headphones, selected = !showQueue, Modifier.pressScale(trackInteraction))
                    },
                ) {
                    Text(
                        "Track",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        modifier = Modifier.pressScale(trackInteraction),
                    )
                }
            },
            menuContent = { menuState ->
                DropdownMenuItem(
                    text = { Text("Track") },
                    leadingIcon = { Icon(Icons.Filled.Headphones, contentDescription = null) },
                    onClick = {
                        if (showQueue) onSelect(false)
                        menuState.dismiss()
                    },
                )
            },
        )
        customItem(
            buttonGroupContent = {
                ToggleButton(
                    checked = showQueue,
                    onCheckedChange = { if (!showQueue) onSelect(true) },
                    modifier = Modifier.height(48.dp),
                    shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                    colors = PaneColors,
                    interactionSource = queueInteraction,
                    icon = {
                        PaneIcon(
                            Icons.AutoMirrored.Filled.QueueMusic,
                            selected = showQueue,
                            Modifier.pressScale(queueInteraction),
                        )
                    },
                ) {
                    Text(
                        "Queue",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        modifier = Modifier.pressScale(queueInteraction),
                    )
                }
            },
            menuContent = { menuState ->
                DropdownMenuItem(
                    text = { Text("Queue") },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null) },
                    onClick = {
                        if (!showQueue) onSelect(true)
                        menuState.dismiss()
                    },
                )
            },
        )
    }
}

@Composable
private fun PaneIcon(icon: ImageVector, selected: Boolean, modifier: Modifier) {
    val scale = animateFloatAsState(
        if (selected) 1.12f else 0.94f,
        animationSpec = Motion.fastSpatial(),
        label = "Active pane icon",
    )
    Icon(
        icon,
        contentDescription = null,
        modifier = modifier.size(ButtonDefaults.IconSize).graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
        },
    )
}

private val TransportHeight = 68.dp
private val TransportGap = 10.dp

private enum class TransportButton { PREVIOUS, PLAY_PAUSE, LIKE, NEXT }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TransportGroup(
    playWhenReady: Boolean,
    buffering: Boolean,
    liked: Boolean,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onLike: () -> Unit,
    onNext: () -> Unit,
    /** Guests get no like to tap: the write needs an account, so the button is not drawn. */
    showLike: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val previous = remember { MutableInteractionSource() }
    val play = remember { MutableInteractionSource() }
    val like = remember { MutableInteractionSource() }
    val next = remember { MutableInteractionSource() }
    val previousHeld by previous.collectIsHeldAsState()
    val playHeld by play.collectIsHeldAsState()
    val likeHeld by like.collectIsHeldAsState()
    val nextHeld by next.collectIsHeldAsState()
    val haptics = rememberHaptics()
    val activeButton = when {
        previousHeld -> TransportButton.PREVIOUS
        playHeld -> TransportButton.PLAY_PAUSE
        likeHeld -> TransportButton.LIKE
        nextHeld -> TransportButton.NEXT
        else -> null
    }

    val previousWeight = animateFloatAsState(
        when (activeButton) {
            TransportButton.PREVIOUS -> 0.9f
            TransportButton.PLAY_PAUSE -> 0.4f
            TransportButton.NEXT -> 0.5f
            TransportButton.LIKE, null -> 0.6f
        },
        animationSpec = Motion.fastSpatial(),
        label = "Previous width",
    )
    val playWeight = animateFloatAsState(
        when (activeButton) {
            TransportButton.PLAY_PAUSE -> 2.2f
            TransportButton.PREVIOUS, TransportButton.NEXT -> 1.3f
            TransportButton.LIKE -> 1.65f
            null -> 1.9f
        },
        animationSpec = Motion.fastSpatial(),
        label = "Play width",
    )
    val nextWeight = animateFloatAsState(
        when (activeButton) {
            TransportButton.NEXT -> 0.9f
            TransportButton.PLAY_PAUSE -> 0.4f
            TransportButton.PREVIOUS -> 0.5f
            TransportButton.LIKE, null -> 0.6f
        },
        animationSpec = Motion.fastSpatial(),
        label = "Next width",
    )
    val likeWidth = animateDpAsState(
        if (activeButton == TransportButton.LIKE) 72.dp else 60.dp,
        animationSpec = Motion.fastSpatial(),
        label = "Like width",
    )
    val centerCorner by animateDpAsState(
        when {
            activeButton == TransportButton.PLAY_PAUSE -> 5.dp
            playWhenReady -> 9.dp
            else -> 14.dp
        },
        animationSpec = Motion.fastSpatial(),
        label = "Play corner",
    )
    val playLabel = if (playWhenReady) "Pause" else "Play"

    BoxWithConstraints(modifier.height(TransportHeight)) {
        val showLabel = maxWidth >= 296.dp && LocalDensity.current.fontScale <= 1.3f
        Layout(
            modifier = Modifier.fillMaxSize(),
            content = {
                FilledTonalIconButton(
                    onClick = {
                        haptics(Haptic.PREVIOUS)
                        onPrevious()
                    },
                    interactionSource = previous,
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(
                        topStart = 28.dp, bottomStart = 28.dp, topEnd = 8.dp, bottomEnd = 8.dp,
                    ),
                ) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous", modifier = Modifier.size(28.dp))
                }
                Button(
                    onClick = {
                        haptics(if (playWhenReady) Haptic.PAUSE else Haptic.PLAY)
                        onToggle()
                    },
                    interactionSource = play,
                    modifier = Modifier.fillMaxSize().semantics { contentDescription = playLabel },
                    shape = RoundedCornerShape(centerCorner),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                ) {
                    AnimatedContent(
                        targetState = playWhenReady.takeUnless { buffering },
                        modifier = Modifier.size(28.dp),
                        contentAlignment = Alignment.Center,
                        transitionSpec = { Motion.glyph() },
                        label = "Playback icon",
                    ) { playing ->
                        if (playing == null) {
                            LoadingIndicator(
                                Modifier.size(28.dp).semantics { contentDescription = "Buffering" },
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            Icon(
                                if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    }
                    if (showLabel) {
                        Spacer(Modifier.width(6.dp))
                        AnimatedContent(
                            targetState = playLabel,
                            modifier = Modifier.clearAndSetSemantics {},
                            transitionSpec = { Motion.words() },
                            label = "Playback label",
                        ) { label ->
                            Text(
                                label,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (showLike) {
                    LikeButton(
                        liked = liked,
                        onToggle = {
                            haptics(if (liked) Haptic.UNLIKE else Haptic.LIKE)
                            onLike()
                        },
                        interaction = like,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                FilledTonalIconButton(
                    onClick = {
                        haptics(Haptic.NEXT)
                        onNext()
                    },
                    interactionSource = next,
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(
                        topStart = 8.dp, bottomStart = 8.dp, topEnd = 28.dp, bottomEnd = 28.dp,
                    ),
                ) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "Next", modifier = Modifier.size(28.dp))
                }
            },
        ) { buttons, constraints ->
            val gap = minOf(TransportGap.roundToPx(), constraints.maxWidth / 3)
            // Three buttons for a guest, four with the like; the widths follow the count so the
            // play button absorbs the heart's space instead of leaving a hole.
            val slots = if (showLike) 4 else 3
            val available = constraints.maxWidth - (slots - 1) * gap
            val minimum = minOf(48.dp.roundToPx(), available / slots)
            val heartWidth = if (showLike) {
                likeWidth.value.roundToPx().coerceIn(minimum, available - minimum * 3)
            } else {
                0
            }
            val playbackSpace = available - heartWidth
            val totalWeight = previousWeight.value + playWeight.value + nextWeight.value
            val previousWidth = (playbackSpace * previousWeight.value / totalWeight).roundToInt()
                .coerceIn(minimum, playbackSpace - minimum * 2)
            val nextWidth = (playbackSpace * nextWeight.value / totalWeight).roundToInt()
                .coerceIn(minimum, playbackSpace - previousWidth - minimum)
            val widths = if (showLike) {
                listOf(previousWidth, playbackSpace - previousWidth - nextWidth, heartWidth, nextWidth)
            } else {
                listOf(previousWidth, playbackSpace - previousWidth - nextWidth, nextWidth)
            }
            val measured = buttons.mapIndexed { index, button ->
                button.measure(Constraints.fixed(widths[index], constraints.maxHeight))
            }
            layout(constraints.maxWidth, constraints.maxHeight) {
                var x = 0
                measured.forEach { button ->
                    button.placeRelative(x, 0)
                    x += button.width + gap
                }
            }
        }
    }
}

@Composable
private fun LikeButton(
    liked: Boolean,
    onToggle: () -> Unit,
    interaction: MutableInteractionSource,
    modifier: Modifier = Modifier,
) {
    val container by animateColorAsState(
        targetValue = if (liked) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            QuietContainer
        },
        animationSpec = Motion.fastEffects(),
        label = "likeContainer",
    )
    val tint by animateColorAsState(
        targetValue = if (liked) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = Motion.fastEffects(),
        label = "likeTint",
    )
    Surface(
        checked = liked,
        onCheckedChange = { onToggle() },
        interactionSource = interaction,
        modifier = modifier.semantics { contentDescription = if (liked) "Unlike" else "Like" },
        shape = RoundedCornerShape(14.dp),
        color = container,
        contentColor = tint,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            AnimatedContent(
                targetState = liked,
                modifier = Modifier.size(30.dp).pressScale(interaction, pressed = 0.85f),
                transitionSpec = { Motion.glyph() },
                label = "Like icon",
            ) { selected ->
                Icon(
                    if (selected) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    contentDescription = null,
                    modifier = Modifier.size(30.dp),
                )
            }
        }
    }
}

@Composable
private fun RepostCaptionDialog(
    track: Track,
    draft: String,
    onDraft: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Repost with a caption") },
        text = {
            Column {
                Text(
                    track.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = draft,
                    onValueChange = { onDraft(it.take(140)) },
                    placeholder = { Text("Say something about it") },
                    supportingText = { Text("${draft.length}/140") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text("Repost") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

/**
 * One part of the joined group under the transport. It widens under the finger at its neighbours'
 * expense and rounds off while [selected]. [toggles] is for one that is on or off, rather than one
 * that opens something; [menu] is what it opens, if that hangs from the button.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RowScope.ActionButton(
    label: String,
    onClick: () -> Unit,
    shapes: ToggleButtonShapes = ButtonGroupDefaults.connectedMiddleButtonShapes(),
    selected: Boolean = false,
    toggles: Boolean = false,
    haptic: Haptic = Haptic.PRESS,
    enabled: Boolean = true,
    menu: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val haptics = rememberHaptics()
    val interaction = remember { MutableInteractionSource() }
    val held by interaction.collectIsHeldAsState()
    val share by animateFloatAsState(if (held) 1.35f else 1f, Motion.fastSpatial(), label = "Action width")
    Box(Modifier.weight(share)) {
        FilledTonalIconToggleButton(
            checked = selected,
            onCheckedChange = {
                haptics(haptic)
                onClick()
            },
            shapes = IconToggleButtonShapes(shapes.shape, shapes.pressedShape, shapes.checkedShape),
            modifier = Modifier.fillMaxWidth().height(ActionHeight).semantics {
                contentDescription = label
                if (!toggles) role = Role.Button
            },
            enabled = enabled,
            colors = IconButtonDefaults.filledTonalIconToggleButtonColors(
                containerColor = QuietContainer,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ),
            interactionSource = interaction,
            content = content,
        )
        menu()
    }
}

/** The artist gives the original file away, which is more than saving the track for offline. */
@Composable
private fun FreeDownloadIcon() {
    val colour = MaterialTheme.colorScheme.primary
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Filled.Download, contentDescription = null, tint = colour, modifier = Modifier.size(20.dp))
        Text(
            "FREE",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 10.sp),
            fontWeight = FontWeight.Bold,
            color = colour,
        )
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
    onRetry: () -> Unit,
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
            state.failed && state.comments.isEmpty() -> {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    EmptyState("Couldn’t load comments")
                    TextButton(onClick = onRetry) { Text("Retry") }
                }
            }
            state.comments.isEmpty() -> EmptyState("No comments yet")
            else -> LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 420.dp)) {
                items(state.comments, key = { it.id }) { comment ->
                    CommentRow(
                        comment = comment,
                        modifier = itemMotion(),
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
        AnimatedVisibility(state.message != null) {
            state.message?.let { message ->
                Text(
                    message,
                    modifier = Modifier.padding(horizontal = Dimens.screenPadding, vertical = 6.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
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
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.screenPadding, vertical = 8.dp),
    ) {
        // The face is the way to their profile, the way it is everywhere else on the web.
        Artwork(
            comment.user?.avatar_url,
            32.dp,
            radius = 16.dp,
            modifier = Modifier.clickable(enabled = (comment.user?.id ?: 0L) > 0L) { onProfile() },
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    comment.user?.username ?: "Unknown user",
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
