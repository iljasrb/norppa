package app.norppa.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Check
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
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
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonColors
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.data.folderDisplayName
import app.norppa.data.model.ArtworkUrls
import app.norppa.data.model.Comment
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.model.TrackLinks
import app.norppa.data.repo.ExportProgress
import app.norppa.playback.DownloadStatus
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalSession
import app.norppa.ui.LocalPlayback
import app.norppa.ui.components.Artwork
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.LoadingBox
import app.norppa.ui.components.SectionHeader
import app.norppa.ui.components.TrackRow
import app.norppa.ui.components.formatAge
import app.norppa.ui.components.formatCount
import app.norppa.ui.components.AddToPlaylistDialog
import app.norppa.ui.components.formatDuration
import app.norppa.ui.components.shareLink
import app.norppa.ui.components.trackCountLabel
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import app.norppa.ui.theme.Dimens
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.filled.Person
import androidx.compose.ui.platform.LocalConfiguration
import coil.compose.AsyncImage
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
    val repostNote by viewModel.repostNote.collectAsStateWithLifecycle()
    val signedIn by LocalSession.current.loggedIn.collectAsStateWithLifecycle()
    val myPlaylists by viewModel.playlists.collectAsStateWithLifecycle()
    val downloadStatuses by viewModel.downloadStatuses.collectAsStateWithLifecycle()
    val pendingDownloads by viewModel.pendingDownloads.collectAsStateWithLifecycle()
    val track = state.current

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

    // A repost's outcome is said here rather than through the app-wide snackbar: that host is
    // composed under this sheet, so the sentence would be painted on a surface nobody can see.
    // It clears itself after a few seconds, the way a snackbar would.
    // Only an outcome is transient. "Sign in to repost" is a standing condition, not a result: it
    // stays until there is a session to write as, which is also what makes it worth tapping.
    LaunchedEffect(repostNote, signedIn) {
        if (repostNote != null && signedIn) {
            kotlinx.coroutines.delay(3_500)
            viewModel.consumeRepostNote()
        }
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
    val onShowQueue: (Boolean) -> Unit = {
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
            buffering = state.buffering,
            liked = track.id in likedIds,
            onPrevious = playback::previous,
            onToggle = playback::togglePlayPause,
            onLike = { viewModel.toggleLike(track) },
            onNext = playback::next,
            showLike = signedIn,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
    }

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
            preparing = state.preparing,
            onClose = onBack,
        )

        val actionRow: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RepostNote(repostNote, signedIn) {
                    onBack()
                    actions.openLogin()
                }
                TrackActions(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    track = track,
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
                    reposted = track.id in repostedIds,
                    repostBusy = repostBusy,
                    onRepost = if (signedIn) ({ viewModel.toggleRepost(track) }) else null,
                    onRepostWithCaption = if (signedIn) ({
                        captionDraft = ""
                        captionFor = track
                    }) else null,
                )
                ShuffleRepeatGroup(
                    shuffle = state.shuffle,
                    repeatAll = state.repeatAll,
                    onShuffle = playback::toggleShuffle,
                    onRepeat = playback::toggleRepeat,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
                SleepTimerPill(
                    endsAtMs = state.sleepTimerEndsAtMs,
                    afterTrack = state.sleepAfterTrack,
                    onSetMinutes = playback::setSleepTimer,
                    onAfterTrack = playback::setSleepAfterTrack,
                    onCancel = playback::cancelSleepTimer,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
            }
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
                    transitionSpec = { paneChange(if (targetState) queueDirection else -queueDirection) },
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
                        )
                    } else {
                        NowPlayingPane(
                            track = track,
                            onOpenArtist = { artistId ->
                                actions.openArtist(artistId)
                                onBack()
                            },
                            onStartStation = { playback.startTrackStation(track) },
                            reposted = track.id in repostedIds,
                            onToggleRepost = { viewModel.toggleRepost(track) },
                            onRepostWithCaption = {
                                captionDraft = ""
                                captionFor = track
                            },
                            showRepost = signedIn,
                        )
                    }
                }
                seekRow()
                transportRow()
                actionRow()
            }
        }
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

private val CoverSizeMax = 420.dp
private val PlayerSectionGap = 12.dp

@Composable
private fun NowPlayingPane(
    track: Track,
    onOpenArtist: (Long) -> Unit,
    onStartStation: () -> Unit,
    reposted: Boolean,
    onToggleRepost: () -> Unit,
    onRepostWithCaption: () -> Unit,
    /** Guests get no repost items: the write needs an account. */
    showRepost: Boolean = true,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val boundedHeight = constraints.hasBoundedHeight
        val heightCap = LocalConfiguration.current.screenHeightDp.dp * 0.42f
        var coverMenu by remember(track.id) { mutableStateOf(false) }
        val context = LocalContext.current
        val permalink = TrackLinks.permalink(track)
        Column(
            Modifier.fillMaxWidth().then(if (boundedHeight) Modifier.fillMaxHeight() else Modifier),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Bottom,
        ) {
            BoxWithConstraints(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp).then(
                    if (boundedHeight) Modifier.weight(1f, fill = false) else Modifier,
                ),
                contentAlignment = Alignment.Center,
            ) {
                val side = minOf(maxWidth, maxHeight, heightCap, CoverSizeMax)
                Box(Modifier.size(side)) {
                    AnimatedContent(
                        targetState = track.artwork_url,
                        modifier = Modifier.matchParentSize(),
                        transitionSpec = { coverChange() },
                        label = "cover",
                    ) { shown ->
                        PlayerCover(shown)
                    }
                    Box(
                        Modifier
                            .matchParentSize()
                            .combinedClickable(onClick = {}, onLongClick = { coverMenu = true }),
                    )
                    DropdownMenu(expanded = coverMenu, onDismissRequest = { coverMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Start station") },
                            onClick = {
                                coverMenu = false
                                onStartStation()
                            },
                            leadingIcon = { Icon(Icons.Filled.Radio, contentDescription = null) },
                        )
                        if (track.user != null) {
                            DropdownMenuItem(
                                text = { Text("Go to artist") },
                                onClick = {
                                    coverMenu = false
                                    onOpenArtist(track.user.id)
                                },
                                leadingIcon = { Icon(Icons.Filled.Person, contentDescription = null) },
                            )
                        }
                        if (showRepost) {
                            DropdownMenuItem(
                                text = { Text(if (reposted) "Remove repost" else "Repost") },
                                onClick = {
                                    coverMenu = false
                                    onToggleRepost()
                                },
                                leadingIcon = { Icon(Icons.Filled.Repeat, contentDescription = null) },
                            )
                            // A caption is part of the repost, so it is only offered when there is a
                            // repost to hang it on — or when reposting with a caption creates it.
                            DropdownMenuItem(
                                text = { Text("Repost with a caption…") },
                                onClick = {
                                    coverMenu = false
                                    onRepostWithCaption()
                                },
                                leadingIcon = { Icon(Icons.Filled.EditNote, contentDescription = null) },
                            )
                        }
                        // No permalink, no share item: a dead entry that silently does nothing is
                        // worse than no entry, which is the contract every share button keeps.
                        if (permalink != null) {
                            DropdownMenuItem(
                                text = { Text("Share track") },
                                onClick = {
                                    coverMenu = false
                                    shareLink(context, permalink, track.title)
                                },
                                leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(PlayerSectionGap))
            AnimatedContent(
                targetState = track,
                contentKey = { Triple(it.id, it.title, it.artist) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                transitionSpec = { wordChange() },
                label = "title",
            ) { shown ->
                TrackMetadata(shown, onOpenArtist)
            }
        }
    }
}

@Composable
private fun TrackMetadata(track: Track, onOpenArtist: (Long) -> Unit) {
    val artistId = track.user?.id
    val artistLink = if (artistId != null) {
        Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Open artist profile") {
            onOpenArtist(artistId)
        }
    } else {
        Modifier
    }
    Column(Modifier.fillMaxWidth()) {
        Text(
            track.title,
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            track.artist,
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
    val reorder = rememberReorderableLazyListState(listState) { from, to ->
        val moving = from.index - headers
        val target = to.index - headers
        // A drag can reach the headers; the queue starts after them and nothing above the next track can
        // be displaced, so those are not moves.
        if (moving >= 0 && target >= 0) onMove(firstUpcoming + moving, firstUpcoming + target)
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
    ) {
        if (current != null) {
            item(key = "queue-current") {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Column(Modifier.padding(top = 6.dp)) {
                        SectionHeader("Now playing")
                        AnimatedContent(
                            targetState = current,
                            contentKey = { Triple(it.id, it.title, it.artist) },
                            transitionSpec = { wordChange() },
                            label = "Current queue track",
                        ) { shown ->
                            TrackRow(
                                track = shown,
                                isCurrent = true,
                                isPlaying = isPlaying && shown.id == current.id,
                                onClick = { if (shown.id == current.id) onPlayAt(playing) },
                            )
                        }
                    }
                }
            }
        }
        item(key = "queue-header") {
            val upcoming = (queue.size - firstUpcoming).coerceAtLeast(0)
            AnimatedContent(
                targetState = upcoming,
                transitionSpec = { wordChange() },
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
                    fadeInSpec = tween(160),
                    placementSpec = spring(dampingRatio = 0.85f, stiffness = 520f),
                    fadeOutSpec = tween(120),
                ),
            ) { isDragging ->
                QueueRow(
                    track = track,
                    dragged = isDragging,
                    onClick = { onPlayAt(position) },
                    // The handle sits beside the row rather than inside it, so a press on it is a press
                    // on the handle and never on the row, whose own long press opens its menu.
                    handle = {
                        ReorderHandle(Modifier.draggableHandle(interactionSource = remember { MutableInteractionSource() }))
                    },
                )
            }
        }
    }
}

/**
 * One row of "Up next".
 *
 * Nothing here moves the row: the reorder state does that, and the row only has to carry the handle and
 * look picked up while it is the one in the air.
 */
@Composable
private fun QueueRow(
    track: Track,
    dragged: Boolean,
    onClick: () -> Unit,
    handle: @Composable () -> Unit,
) {
    val lift = animateFloatAsState(if (dragged) 1.02f else 1f, TransportSpring, label = "Queue row lift")
    val background by animateColorAsState(
        if (dragged) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent,
        tween(140),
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
        TrackRow(
            track = track,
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

/** The two panes trade places; the one leaving lifts away, the one arriving rises into the gap. */
private fun paneChange(direction: Int): ContentTransform = ContentTransform(
    targetContentEnter = fadeIn(tween(180, delayMillis = 35)) +
        slideInHorizontally(tween(210)) { direction * it / 12 },
    initialContentExit = fadeOut(tween(110)) + slideOutHorizontally(tween(160)) { -direction * it / 24 },
    sizeTransform = null,
)

// ---------------------------------------------------------------------------------------------
// The fixed rows
// ---------------------------------------------------------------------------------------------

@Composable
private fun SeekBlock(
    fraction: Float,
    positionLabel: String,
    durationLabel: String,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
    onValueChangeCancelled: () -> Unit,
    onValueChangeFinished: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val cancelSeek by rememberUpdatedState(onValueChangeCancelled)
    LaunchedEffect(interaction) {
        interaction.interactions.collect { event ->
            if (event is DragInteraction.Cancel) cancelSeek()
        }
    }
    // The seek bar spans the full width, so its ends sit inside the system's edge-swipe (back) zone:
    // without this, starting a drag near either edge runs the predictive-back animation and pulls the
    // panel down instead of scrubbing.
    //
    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .systemGestureExclusion(),
    ) {
        Slider(
            value = fraction,
            enabled = enabled,
            interactionSource = interaction,
            colors = SliderDefaults.colors(
                inactiveTrackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f),
            ),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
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

@Composable
private fun TrackActions(
    modifier: Modifier,
    track: Track,
    /** Null hides the action — the guest gate: these writes need an account. */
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
    reposted: Boolean,
    repostBusy: Boolean,
    onRepost: (() -> Unit)?,
    onRepostWithCaption: (() -> Unit)?,
) {
    val context = LocalContext.current
    val permalink = TrackLinks.permalink(track)
    val downloading = pendingDownload || download?.isActive == true
    val cached = download?.isComplete == true
    var downloadMenu by remember(track.id) { mutableStateOf(false) }
    var repostMenu by remember(track.id) { mutableStateOf(false) }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 318.dp) 6 else 3
        FlowRow(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)),
            maxItemsInEachRow = columns,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            ActionPill(
                label = if (commentCount > 0) "Comments, $commentCount" else "Comments",
                onClick = onComments,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.AutoMirrored.Filled.Comment, contentDescription = null, modifier = Modifier.size(20.dp))
            }

            Box(Modifier.weight(1f)) {
                ActionPill(
                    label = when {
                        export != null -> "Exporting original file"
                        downloading -> "Downloading, manage download"
                        cached -> "Saved offline, manage download"
                        else -> "Download"
                    },
                    onClick = {
                        if (canExport || cached || downloading) downloadMenu = true else onDownload()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    selected = cached || downloading,
                    enabled = export == null,
                ) {
                    when {
                        export != null -> ProgressWithPercent(export.fraction)
                        pendingDownload -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        downloading -> ProgressWithPercent(download?.progress ?: 0f)
                        cached -> Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(20.dp))
                        else -> Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(20.dp))
                    }
                }
                DropdownMenu(expanded = downloadMenu, onDismissRequest = { downloadMenu = false }) {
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
            }

            if (permalink != null) {
                ActionPill(
                    label = "Share track",
                    onClick = { shareLink(context, permalink, track.title) },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(20.dp))
                }
            }

            onAddToPlaylist?.let { addToPlaylist ->
                ActionPill(label = "Add to playlist", onClick = addToPlaylist, modifier = Modifier.weight(1f)) {
                    Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null, modifier = Modifier.size(20.dp))
                }
            }

            val repost = onRepost
            val repostCaption = onRepostWithCaption
            if (repost != null && repostCaption != null) {
                Box(Modifier.weight(1f)) {
                    ActionPill(
                        label = when {
                            repostBusy -> "Updating repost"
                            reposted -> "Reposted, repost options"
                            else -> "Repost options"
                        },
                        onClick = { repostMenu = true },
                        modifier = Modifier.fillMaxWidth(),
                        selected = reposted,
                        enabled = !repostBusy,
                    ) {
                        if (repostBusy) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Filled.Repeat, contentDescription = null, modifier = Modifier.size(20.dp))
                        }
                    }
                    DropdownMenu(expanded = repostMenu, onDismissRequest = { repostMenu = false }) {
                        DropdownMenuItem(
                            text = { Text(if (reposted) "Remove repost" else "Repost") },
                            leadingIcon = { Icon(Icons.Filled.Repeat, contentDescription = null) },
                            onClick = {
                                repostMenu = false
                                repost()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Repost with a caption…") },
                            leadingIcon = { Icon(Icons.Filled.EditNote, contentDescription = null) },
                            onClick = {
                                repostMenu = false
                                repostCaption()
                            },
                        )
                    }
                }
            }

            ActionPill(label = "Track info", onClick = onDetails, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.Info, contentDescription = null, modifier = Modifier.size(20.dp))
            }
        }
    }
}

private val ShuffleRepeatColors: ToggleButtonColors
    @Composable get() = ToggleButtonDefaults.colors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
        checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    )

/**
 * Shuffle and repeat as one shape: the checked state is carried by the group itself, so the two
 * buttons read as a pair rather than as two switches that happen to sit next to each other.
 */
/**
 * A new track arrives the way a new record does: the old one is lifted away and the new one settles
 * into its place, with a little give at the end. Nothing travels sideways — there is no gesture that
 * changes track, so nothing should look like it was pushed.
 */
private fun coverChange(): ContentTransform = ContentTransform(
    targetContentEnter = fadeIn(tween(180)) +
        scaleIn(
            animationSpec = spring(dampingRatio = 0.62f, stiffness = 300f),
            initialScale = 0.94f,
        ),
    initialContentExit = fadeOut(tween(140)) +
        scaleOut(
            animationSpec = spring(dampingRatio = 0.9f, stiffness = 420f),
            targetScale = 0.98f,
        ),
    // Both covers share the box, so no size animation is wanted.
    sizeTransform = SizeTransform(clip = false),
)

/** The words change a beat after the artwork: the title rises into place, the old one lifts away. */
private fun wordChange(): ContentTransform = ContentTransform(
    targetContentEnter = fadeIn(tween(220)) +
        slideInVertically(
            animationSpec = spring(dampingRatio = 0.8f, stiffness = 420f),
            initialOffsetY = { height -> height / 6 },
        ),
    initialContentExit = fadeOut(tween(120)) +
        slideOutVertically(
            animationSpec = spring(dampingRatio = 0.9f, stiffness = 420f),
            targetOffsetY = { height -> -height / 8 },
        ),
    sizeTransform = SizeTransform(clip = false),
)

/** The cover itself: a big rounded square with deeper corners than any list thumbnail. */
@Composable
private fun PlayerCover(url: String?) {
    val shape = RoundedCornerShape(28.dp)
    val pixels = with(LocalDensity.current) { 512.dp.roundToPx() }
    val model = ArtworkUrls.at(url, pixels)
    Box(
        Modifier
            .fillMaxSize()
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

// ---------------------------------------------------------------------------------------------
// Top bar
// ---------------------------------------------------------------------------------------------

/**
 * The segmented group in the middle is the reference player's audio/video switch. Norppa has no
 * video stream to switch to, so the same shape switches between the two things the player really
 * has: the track in your hand, and the queue behind it.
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
    // The same spring press every other player button carries; without it the close button was
    // the one control in the top bar that answered a tap with nothing but the click itself.
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale = animateFloatAsState(
        if (pressed) 0.9f else 1f,
        animationSpec = TransportSpring,
        label = "SoftCircle press",
    )
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        modifier = modifier,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Box(
            Modifier
                .padding(horizontal = 13.dp)
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                },
            contentAlignment = Alignment.Center,
        ) { content() }
    }
}

/**
 * The two things the player really has — the track in your hand, and the queue behind it — as a
 * joined group built exactly like the shuffle/repeat pair below: connected leading and trailing
 * shapes, the same tonal colours, icon and word in each half.
 */
@Composable
private fun PaneSegments(
    showQueue: Boolean,
    onSelect: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val trackInteraction = remember { MutableInteractionSource() }
    val queueInteraction = remember { MutableInteractionSource() }
    val trackPress = togglePressScale(trackInteraction)
    val queuePress = togglePressScale(queueInteraction)
    ButtonGroup(
        overflowIndicator = { ButtonGroupDefaults.OverflowIndicator(it) },
        modifier = modifier.height(52.dp),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        customItem(
            buttonGroupContent = {
                ToggleButton(
                    checked = !showQueue,
                    onCheckedChange = { if (showQueue) onSelect(false) },
                    modifier = Modifier.height(52.dp),
                    shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
                    colors = ShuffleRepeatColors,
                    interactionSource = trackInteraction,
                    icon = {
                        PaneIcon(Icons.Filled.Headphones, selected = !showQueue, pressScale = trackPress)
                    },
                ) {
                    Text(
                        "Track",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        modifier = Modifier.graphicsLayer {
                            scaleX = trackPress
                            scaleY = trackPress
                        },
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
                    modifier = Modifier.height(52.dp),
                    shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                    colors = ShuffleRepeatColors,
                    interactionSource = queueInteraction,
                    icon = {
                        PaneIcon(
                            Icons.AutoMirrored.Filled.QueueMusic,
                            selected = showQueue,
                            pressScale = queuePress,
                        )
                    },
                ) {
                    Text(
                        "Queue",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        modifier = Modifier.graphicsLayer {
                            scaleX = queuePress
                            scaleY = queuePress
                        },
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
private fun PaneIcon(icon: ImageVector, selected: Boolean, pressScale: Float = 1f) {
    val scale = animateFloatAsState(
        if (selected) 1.12f else 0.94f,
        animationSpec = TransportSpring,
        label = "Active pane icon",
    )
    Icon(
        icon,
        contentDescription = null,
        modifier = Modifier.size(ButtonDefaults.IconSize).graphicsLayer {
            scaleX = scale.value * pressScale
            scaleY = scale.value * pressScale
        },
    )
}

/**
 * The press scale the player's toggle buttons share: a quick spring down while the finger rests
 * on the button. Applied to the icon and the word rather than the container, so a connected pair
 * still reads as one shape — the group's outline never moves under the finger.
 */
@Composable
private fun togglePressScale(interaction: MutableInteractionSource): Float {
    val pressed by interaction.collectIsPressedAsState()
    return animateFloatAsState(
        if (pressed) 0.92f else 1f,
        animationSpec = TransportSpring,
        label = "Toggle press",
    ).value
}

/** The durations a sleep timer offers, in minutes. */
private val SleepTimerMinutes = listOf(5, 10, 15, 30, 45, 60)

/**
 * The sleep timer as one pill under shuffle and repeat. The label counts down while a timed
 * timer runs — the position ticker recomposes the player twice a second, which is plenty for a
 * minute-granularity label — and the menu offers the durations plus "end of this track", the
 * choice for falling asleep to one more song rather than a clock.
 */
@Composable
private fun SleepTimerPill(
    endsAtMs: Long?,
    afterTrack: Boolean,
    onSetMinutes: (Int) -> Unit,
    onAfterTrack: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menu by remember { mutableStateOf(false) }
    val active = endsAtMs != null || afterTrack
    val minutesLeft = endsAtMs?.let {
        ((it - System.currentTimeMillis()) / 60_000L + 1).coerceAtLeast(1L)
    }
    val label = when {
        afterTrack -> "Sleep after this track"
        minutesLeft != null -> "Sleep timer, $minutesLeft min left"
        else -> "Sleep timer"
    }
    Box(modifier) {
        ActionPill(
            label = label,
            onClick = { menu = true },
            modifier = Modifier.fillMaxWidth(),
            selected = active,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    Icons.Filled.Bedtime,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (active) {
                DropdownMenuItem(
                    text = { Text("Turn off") },
                    onClick = {
                        menu = false
                        onCancel()
                    },
                    leadingIcon = { Icon(Icons.Filled.Close, contentDescription = null) },
                )
            }
            SleepTimerMinutes.forEach { minutes ->
                DropdownMenuItem(
                    text = { Text("$minutes minutes") },
                    onClick = {
                        menu = false
                        onSetMinutes(minutes)
                    },
                )
            }
            DropdownMenuItem(
                text = { Text("End of this track") },
                onClick = {
                    menu = false
                    onAfterTrack()
                },
                leadingIcon = {
                    if (afterTrack) Icon(Icons.Filled.Check, contentDescription = null)
                },
            )
        }
    }
}

@Composable
private fun ShuffleRepeatGroup(
    shuffle: Boolean,
    repeatAll: Boolean,
    onShuffle: () -> Unit,
    onRepeat: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shuffleInteraction = remember { MutableInteractionSource() }
    val repeatInteraction = remember { MutableInteractionSource() }
    val shufflePress = togglePressScale(shuffleInteraction)
    val repeatPress = togglePressScale(repeatInteraction)
    ButtonGroup(
        overflowIndicator = { ButtonGroupDefaults.OverflowIndicator(it) },
        modifier = modifier.height(52.dp),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        customItem(
            buttonGroupContent = {
                ToggleButton(
                    checked = shuffle,
                    onCheckedChange = { checked -> if (checked != shuffle) onShuffle() },
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                    shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
                    colors = ShuffleRepeatColors,
                    interactionSource = shuffleInteraction,
                    icon = {
                        Icon(
                            Icons.Filled.Shuffle,
                            contentDescription = null,
                            modifier = Modifier.size(ButtonDefaults.IconSize).graphicsLayer {
                                scaleX = shufflePress
                                scaleY = shufflePress
                            },
                        )
                    },
                ) {
                    Text(
                        "Shuffle",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        modifier = Modifier.graphicsLayer {
                            scaleX = shufflePress
                            scaleY = shufflePress
                        },
                    )
                }
            },
            menuContent = { menuState ->
                DropdownMenuItem(
                    text = { Text("Shuffle") },
                    leadingIcon = { Icon(Icons.Filled.Shuffle, contentDescription = null) },
                    onClick = {
                        onShuffle()
                        menuState.dismiss()
                    },
                )
            },
        )
        customItem(
            buttonGroupContent = {
                ToggleButton(
                    checked = repeatAll,
                    onCheckedChange = { checked -> if (checked != repeatAll) onRepeat() },
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                    shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                    colors = ShuffleRepeatColors,
                    interactionSource = repeatInteraction,
                    icon = {
                        Icon(
                            Icons.Filled.Repeat,
                            contentDescription = null,
                            modifier = Modifier.size(ButtonDefaults.IconSize).graphicsLayer {
                                scaleX = repeatPress
                                scaleY = repeatPress
                            },
                        )
                    },
                ) {
                    Text(
                        "Repeat",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        modifier = Modifier.graphicsLayer {
                            scaleX = repeatPress
                            scaleY = repeatPress
                        },
                    )
                }
            },
            menuContent = { menuState ->
                DropdownMenuItem(
                    text = { Text("Repeat") },
                    leadingIcon = { Icon(Icons.Filled.Repeat, contentDescription = null) },
                    onClick = {
                        onRepeat()
                        menuState.dismiss()
                    },
                )
            },
        )
    }
}

private val TransportHeight = 68.dp
private val TransportGap = 10.dp
private val TransportSpring = spring<Float>(dampingRatio = 0.6f, stiffness = 500f)

private enum class TransportButton { PREVIOUS, PLAY_PAUSE, LIKE, NEXT }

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
    val previousPressed by previous.collectIsPressedAsState()
    val playPressed by play.collectIsPressedAsState()
    val likePressed by like.collectIsPressedAsState()
    val nextPressed by next.collectIsPressedAsState()
    var clickedButton by remember { mutableStateOf<TransportButton?>(null) }
    var clickSequence by remember { mutableIntStateOf(0) }
    LaunchedEffect(clickSequence) {
        if (clickedButton == null) return@LaunchedEffect
        // A quick tap can release before the spring has made any visible change to the row.
        if (coroutineContext[MotionDurationScale]?.scaleFactor != 0f) delay(180)
        clickedButton = null
    }
    val activeButton = when {
        previousPressed -> TransportButton.PREVIOUS
        playPressed -> TransportButton.PLAY_PAUSE
        likePressed -> TransportButton.LIKE
        nextPressed -> TransportButton.NEXT
        else -> clickedButton
    }
    fun activate(button: TransportButton, action: () -> Unit) {
        clickedButton = button
        clickSequence++
        action()
    }

    val previousWeight = animateFloatAsState(
        when (activeButton) {
            TransportButton.PREVIOUS -> 0.9f
            TransportButton.PLAY_PAUSE -> 0.4f
            TransportButton.NEXT -> 0.5f
            TransportButton.LIKE, null -> 0.6f
        },
        animationSpec = TransportSpring,
        label = "Previous width",
    )
    val playWeight = animateFloatAsState(
        when (activeButton) {
            TransportButton.PLAY_PAUSE -> 2.2f
            TransportButton.PREVIOUS, TransportButton.NEXT -> 1.3f
            TransportButton.LIKE -> 1.65f
            null -> 1.9f
        },
        animationSpec = TransportSpring,
        label = "Play width",
    )
    val nextWeight = animateFloatAsState(
        when (activeButton) {
            TransportButton.NEXT -> 0.9f
            TransportButton.PLAY_PAUSE -> 0.4f
            TransportButton.PREVIOUS -> 0.5f
            TransportButton.LIKE, null -> 0.6f
        },
        animationSpec = TransportSpring,
        label = "Next width",
    )
    val likeWidth = animateDpAsState(
        if (activeButton == TransportButton.LIKE) 72.dp else 60.dp,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "Like width",
    )
    val centerCorner by animateDpAsState(
        when {
            activeButton == TransportButton.PLAY_PAUSE -> 5.dp
            playWhenReady -> 9.dp
            else -> 14.dp
        },
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "Play corner",
    )
    val playLabel = if (playWhenReady) "Pause" else "Play"

    BoxWithConstraints(modifier.height(TransportHeight)) {
        val showLabel = maxWidth >= 296.dp && LocalDensity.current.fontScale <= 1.3f
        Layout(
            modifier = Modifier.fillMaxSize(),
            content = {
                FilledTonalIconButton(
                    onClick = { activate(TransportButton.PREVIOUS, onPrevious) },
                    interactionSource = previous,
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(
                        topStart = 28.dp, bottomStart = 28.dp, topEnd = 8.dp, bottomEnd = 8.dp,
                    ),
                ) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous", modifier = Modifier.size(28.dp))
                }
                Button(
                    onClick = { activate(TransportButton.PLAY_PAUSE, onToggle) },
                    interactionSource = play,
                    modifier = Modifier.fillMaxSize().semantics { contentDescription = playLabel },
                    shape = RoundedCornerShape(centerCorner),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                ) {
                    AnimatedContent(
                        targetState = playWhenReady.takeUnless { buffering },
                        modifier = Modifier.size(28.dp),
                        contentAlignment = Alignment.Center,
                        transitionSpec = { glyphChange() },
                        label = "Playback icon",
                    ) { playing ->
                        if (playing == null) {
                            CircularProgressIndicator(
                                Modifier.size(22.dp).semantics { contentDescription = "Buffering" },
                                strokeWidth = 2.dp,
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
                            transitionSpec = { wordChange() },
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
                        onToggle = { activate(TransportButton.LIKE, onLike) },
                        interaction = like,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                FilledTonalIconButton(
                    onClick = { activate(TransportButton.NEXT, onNext) },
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

private fun glyphChange(): ContentTransform = ContentTransform(
    targetContentEnter = fadeIn(tween(110)) + scaleIn(spring(stiffness = 620f), initialScale = 0.78f),
    initialContentExit = fadeOut(tween(80)) + scaleOut(tween(100), targetScale = 0.82f),
    sizeTransform = null,
)

@Composable
private fun LikeButton(
    liked: Boolean,
    onToggle: () -> Unit,
    interaction: MutableInteractionSource,
    modifier: Modifier = Modifier,
) {
    val pressed by interaction.collectIsPressedAsState()
    val scale = animateFloatAsState(
        if (pressed) 0.88f else 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 620f),
        label = "Like press",
    )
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
                modifier = Modifier.size(30.dp).graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                },
                transitionSpec = { glyphChange() },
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

/** One of the small pills under the transport. Whatever is inside it is the pill's content. */
/**
 * Reposting with a line of text: the caption is a property of the repost, so the dialog both creates
 * the repost and sets the line above it in one go.
 *
 * Nothing here is required — the confirm button stays enabled with an empty field, which is what the
 * plain "Repost" menu item does without opening a dialog at all.
 */
/**
 * The outcome of the last repost attempt, in the player's own words.
 *
 * Zero height when there is nothing to say, so the controls do not shift for a message that is only
 * sometimes there. When the missing thing is a session, the note is the way to one: a refusal with no
 * path forward is barely better than silence.
 */
@Composable
private fun RepostNote(note: String?, signedIn: Boolean, onSignIn: () -> Unit) {
    AnimatedVisibility(visible = note != null) {
        val actionable = note != null && !signedIn
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.secondaryContainer,
            onClick = { if (actionable) onSignIn() },
            enabled = actionable,
            modifier = Modifier.padding(horizontal = 20.dp),
        ) {
            Text(
                note.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            )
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

@Composable
private fun ActionPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale = animateFloatAsState(
        if (pressed) 0.86f else 1f,
        animationSpec = TransportSpring,
        label = "Track action press",
    )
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
        interactionSource = interaction,
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .semantics { contentDescription = label },
        shape = RoundedCornerShape(7.dp),
        color = container,
        contentColor = tint,
        enabled = enabled,
    ) {
        Box(
            Modifier.fillMaxWidth().graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            },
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
                        modifier = Modifier.animateItem(),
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
            radius = 50.dp,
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
