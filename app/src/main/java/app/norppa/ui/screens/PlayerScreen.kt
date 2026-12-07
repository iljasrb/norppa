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
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
import app.norppa.ui.theme.Dimens
import androidx.compose.animation.core.SpringSpec
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.material.icons.filled.Person
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalConfiguration
import kotlinx.coroutines.flow.collectLatest
import coil.compose.AsyncImage
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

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
    val fraction = if (drag != null || pendingSeekMs != null) targetFraction else smoothFraction.value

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
            fraction = fraction,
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
            onPrevious = playback::previous,
            onToggle = playback::togglePlayPause,
            onNext = playback::next,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        )
    }

    // Top bar, then the middle area, then the two fixed rows that may never be pushed off the
    // screen: transport and actions. Inside the middle, the cover block and the seek row are
    // spaced evenly, which is what puts the seek bar exactly between the words and the transport.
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
                TrackActions(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    track = track,
                    onAddToPlaylist = { playlistTrack = track },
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
                    onRepost = { viewModel.toggleRepost(track) },
                    onRepostWithCaption = {
                        captionDraft = ""
                        captionFor = track
                    },
                )
                ShuffleRepeatGroup(
                    shuffle = state.shuffle,
                    repeatAll = state.repeatAll,
                    onShuffle = playback::toggleShuffle,
                    onRepeat = playback::toggleRepeat,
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
            AnimatedContent(
                targetState = showQueue,
                transitionSpec = { paneChange() },
                modifier = Modifier.fillMaxSize(),
                label = "pane",
            ) { queue ->
                if (queue) {
                    // The queue takes the whole area; the controls stay pinned underneath it.
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f)) {
                            QueuePane(
                                queue = state.queue,
                                playing = playing,
                                isPlaying = state.isPlaying,
                                listState = queueState,
                                onPlayAt = { position -> playback.playAt(position) },
                                onMove = { from, to -> playback.moveUpcoming(state.queue, from, to) },
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            RepostNote(repostNote, signedIn) {
                                onBack()
                                actions.openLogin()
                            }
                            seekRow()
                            transportRow()
                            actionRow()
                        }
                    }
                } else {
                    // Words, seek bar, play controls, action row: spaced evenly, so every gap
                    // between them is the same by construction.
                    Column(
                        Modifier.fillMaxSize().then(
                            if (scrollControls) Modifier.verticalScroll(rememberScrollState()) else Modifier,
                        ),
                        verticalArrangement = if (scrollControls) Arrangement.spacedBy(10.dp) else Arrangement.SpaceEvenly,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        NowPlayingPane(
                            track = track,
                            liked = track.id in likedIds,
                            onToggleLike = { viewModel.toggleLike(track) },
                            onOpenArtist = { artistId ->
                                actions.openArtist(artistId)
                                onBack()
                            },
                            reposted = track.id in repostedIds,
                            onToggleRepost = { viewModel.toggleRepost(track) },
                            onRepostWithCaption = {
                                captionDraft = ""
                                captionFor = track
                            },
                        )
                        RepostNote(repostNote, signedIn) {
                            onBack()
                            actions.openLogin()
                        }
                        seekRow()
                        transportRow()
                        actionRow()
                    }
                }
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
private val CoverSizeMin = 96.dp

@Composable
private fun NowPlayingPane(
    track: Track,
    liked: Boolean,
    onToggleLike: () -> Unit,
    onOpenArtist: (Long) -> Unit,
    reposted: Boolean,
    onToggleRepost: () -> Unit,
    onRepostWithCaption: () -> Unit,
) {
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
    ) {
        // The cover is capped by width and by a share of the screen, since this block no longer
        // knows how tall the area around it is — the column it sits in spaces its children evenly.
        val heightCap = LocalConfiguration.current.screenHeightDp.dp * 0.42f
        val side = minOf(maxWidth, heightCap).coerceIn(CoverSizeMin, CoverSizeMax)
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Long-pressing the cover opens the track's own little menu: who made it, and sharing
            // the link — the two things a cover says but the screen never asked about.
            var coverMenu by remember { mutableStateOf(false) }
            val context = LocalContext.current
            Box(Modifier.size(side)) {
                AnimatedContent(
                    targetState = track,
                    modifier = Modifier.matchParentSize(),
                    transitionSpec = { coverChange() },
                    label = "cover",
                ) { shown ->
                    PlayerCover(shown.artwork_url)
                }
                Box(
                    Modifier
                        .matchParentSize()
                        .combinedClickable(onClick = {}, onLongClick = { coverMenu = true }),
                )
                DropdownMenu(expanded = coverMenu, onDismissRequest = { coverMenu = false }) {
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
                    DropdownMenuItem(
                        text = { Text(if (reposted) "Remove repost" else "Repost") },
                        onClick = {
                            coverMenu = false
                            onToggleRepost()
                        },
                        leadingIcon = { Icon(Icons.Filled.Repeat, contentDescription = null) },
                    )
                    // A caption is part of the repost, so it is only offered when there is a repost
                    // to hang it on — or when reposting with a caption creates it.
                    DropdownMenuItem(
                        text = { Text("Repost with a caption…") },
                        onClick = {
                            coverMenu = false
                            onRepostWithCaption()
                        },
                        leadingIcon = { Icon(Icons.Filled.EditNote, contentDescription = null) },
                    )
                    DropdownMenuItem(
                        text = { Text("Share track") },
                        onClick = {
                            coverMenu = false
                            shareLink(context, TrackLinks.permalink(track), track.title)
                        },
                        leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) },
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AnimatedContent(
                    targetState = track,
                    modifier = Modifier.weight(1f),
                    transitionSpec = { wordChange() },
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
                LikeButton(liked = liked, onToggle = onToggleLike)
            }
        }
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
) {
    val firstUpcoming = playing + 1
    val current = queue.getOrNull(playing)
    // The drag lives here rather than in the row being dragged: the rows it passes have to know a gap is
    // being opened for it, and the row under the finger only knows how far it has moved.
    val rowHeight = with(LocalDensity.current) { Dimens.listRowHeight.toPx() }
    var dragFrom by remember { mutableStateOf(-1) }
    var dragOffset by remember { mutableStateOf(0f) }
    // Where the dragged row would land if the finger lifted now. The rows between it and its start slide
    // one place the other way, which is what opens the gap it is dropped into.
    val dragTo = if (dragFrom < 0) {
        -1
    } else {
        (dragFrom + (dragOffset / rowHeight).roundToInt()).coerceIn(firstUpcoming, queue.lastIndex)
    }
    fun gapFor(position: Int): Float = when {
        dragFrom < 0 || position == dragFrom -> 0f
        position in (dragFrom + 1)..dragTo -> -rowHeight
        dragTo in 0 until dragFrom && position in dragTo until dragFrom -> rowHeight
        else -> 0f
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
    ) {
        if (current != null) {
            item(key = "queue-current") {
                SectionHeader("Now playing")
                TrackRow(
                    track = current,
                    isCurrent = true,
                    isPlaying = isPlaying,
                    onClick = { onPlayAt(playing) },
                )
            }
        }
        item(key = "queue-header") {
            val upcoming = (queue.size - firstUpcoming).coerceAtLeast(0)
            SectionHeader("Up next", subtitle = if (upcoming > 0) trackCountLabel(upcoming) else "Nothing queued")
        }
        itemsIndexed(queue.drop(firstUpcoming), key = { offset, track -> "${firstUpcoming + offset}:${track.id}" }) { offset, track ->
            val position = firstUpcoming + offset
            QueueRow(
                track = track,
                position = position,
                dragged = position == dragFrom,
                dragOffset = if (position == dragFrom) dragOffset else 0f,
                gap = gapFor(position),
                onClick = { onPlayAt(position) },
                onDragStart = {
                    dragFrom = position
                    dragOffset = 0f
                },
                onDrag = { delta -> dragOffset += delta },
                onDragEnd = {
                    val target = dragTo
                    dragFrom = -1
                    dragOffset = 0f
                    if (target >= 0 && target != position) onMove(position, target)
                },
            )
        }
    }
}

/**
 * One row of "Up next", moved by its handle.
 *
 * The row follows the finger; the list is reordered once, when the finger lifts, at the place it was
 * dropped. Reordering on every crossed row would re-key the item under the finger and end the gesture
 * that was moving it — one drag would then move one row.
 *
 * The rows being passed are not displaced by the drag itself but by [gap], which is where the dropped row
 * would go: they slide one place out of its way, on a spring, and slide back if it turns around.
 */
@Composable
private fun QueueRow(
    track: Track,
    position: Int,
    dragged: Boolean,
    dragOffset: Float,
    gap: Float,
    onClick: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    // The dragged row is under the finger and must not lag behind it; its neighbours move on a spring.
    val shift by animateFloatAsState(
        targetValue = if (dragged) dragOffset else gap,
        animationSpec = if (dragged) {
            snap()
        } else {
            spring(dampingRatio = 0.72f, stiffness = 900f)
        },
        label = "queueShift",
    )
    Box(
        Modifier
            .graphicsLayer {
                translationY = shift
                // The row in the air is slightly larger, so it reads as picked up rather than pushed.
                val lift = if (dragged) 1.02f else 1f
                scaleX = lift
                scaleY = lift
            }
            .zIndex(if (dragged) 1f else 0f),
    ) {
        // The handle sits beside the row rather than inside it: a press on the handle is a press on the
        // handle, and the row's own long press (its menu) stays for the rest of the row.
        TrackRow(
            track = track,
            onClick = onClick,
            trailing = { Spacer(Modifier.width(HandleRoom)) },
        )
        ReorderHandle(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = Dimens.screenPadding - HandleInset),
            onStart = onDragStart,
            onDrag = onDrag,
            onEnd = onDragEnd,
        )
    }
}

/** The room a queue row leaves for its handle, and how far the handle hangs past the row's padding. */
private val HandleRoom = 40.dp
private val HandleInset = 4.dp

/** The grab handle: a drag on it moves the row, and it says so to a screen reader. */
@Composable
private fun ReorderHandle(
    modifier: Modifier = Modifier,
    onStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onEnd: () -> Unit,
) {
    val drag by rememberUpdatedState(onDrag)
    val start by rememberUpdatedState(onStart)
    val end by rememberUpdatedState(onEnd)
    Box(
        modifier
            .size(48.dp)
            .semantics { contentDescription = "Reorder track" }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { start() },
                    onDragEnd = { end() },
                    onDragCancel = { end() },
                ) { change, amount ->
                    change.consume()
                    drag(amount.y)
                }
            },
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
    reposted: Boolean,
    repostBusy: Boolean,
    onRepost: () -> Unit,
    onRepostWithCaption: () -> Unit,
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
            modifier = Modifier.fillMaxWidth(),
            maxItemsInEachRow = columns,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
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

            ActionPill(label = "Add to playlist", onClick = onAddToPlaylist, modifier = Modifier.weight(1f)) {
                Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null, modifier = Modifier.size(20.dp))
            }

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
                            onRepost()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Repost with a caption…") },
                        leadingIcon = { Icon(Icons.Filled.EditNote, contentDescription = null) },
                        onClick = {
                            repostMenu = false
                            onRepostWithCaption()
                        },
                    )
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
                    icon = {
                        Icon(
                            Icons.Filled.Headphones,
                            contentDescription = null,
                            modifier = Modifier.size(ButtonDefaults.IconSize),
                        )
                    },
                ) {
                    Text("Track", style = MaterialTheme.typography.labelLarge, maxLines = 1)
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
                    icon = {
                        Icon(
                            Icons.AutoMirrored.Filled.QueueMusic,
                            contentDescription = null,
                            modifier = Modifier.size(ButtonDefaults.IconSize),
                        )
                    },
                ) {
                    Text("Queue", style = MaterialTheme.typography.labelLarge, maxLines = 1)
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
private fun ShuffleRepeatGroup(
    shuffle: Boolean,
    repeatAll: Boolean,
    onShuffle: () -> Unit,
    onRepeat: () -> Unit,
    modifier: Modifier = Modifier,
) {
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
                    icon = {
                        Icon(
                            Icons.Filled.Shuffle,
                            contentDescription = null,
                            modifier = Modifier.size(ButtonDefaults.IconSize),
                        )
                    },
                ) {
                    Text("Shuffle", style = MaterialTheme.typography.labelLarge, maxLines = 1)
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
                    icon = {
                        Icon(
                            Icons.Filled.Repeat,
                            contentDescription = null,
                            modifier = Modifier.size(ButtonDefaults.IconSize),
                        )
                    },
                ) {
                    Text("Repeat", style = MaterialTheme.typography.labelLarge, maxLines = 1)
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

/** How tall the transport row is, and how far apart its three buttons sit. */
private val TransportHeight = 68.dp

/**
 * The gap between play/pause and the two skip buttons: far enough that they are three buttons rather
 * than one long pill, close enough that they are still one row. At 10dp the two skips keep a 48dp
 * touch target on a 360dp phone, which is the floor a thumb wants.
 */
private val TransportGap = 10.dp

/**
 * Previous, play/pause and next in one row, each its own button.
 *
 * The shapes are the ones the transport had as a connected button group, button by button: the skips
 * round their outer end and square their inner one, the play/pause button is a rounded slab. Only the
 * 10dp gap between them and the spring below are new.
 *
 * A press makes the button under the finger *take room* and its neighbours give way — the play button
 * widens, the skips squeeze — and the row springs back through its resting share before it settles.
 * The spring is the one Metrolist's player uses for its transport (damping 0.6, stiffness 500): a
 * visible overshoot of about a tenth of the step, which is what makes a tap feel like it moved a
 * physical button instead of repainting one.
 *
 * What is animated is each button's *weight*, not its size, so the three always fill the row exactly
 * and the row can never be pushed wider than the screen. Press state is read from each button's own
 * [interactionSource], so ripples, clicks and haptics are untouched.
 */
@Composable
private fun TransportGroup(
    playWhenReady: Boolean,
    buffering: Boolean,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val previous = remember { MutableInteractionSource() }
    val play = remember { MutableInteractionSource() }
    val next = remember { MutableInteractionSource() }
    val previousPressed by previous.collectIsPressedAsState()
    val playPressed by play.collectIsPressedAsState()
    val nextPressed by next.collectIsPressedAsState()

    // Resting shares: the middle button is worth about three skips, as it was when the three were
    // welded together. What changes on a press is the ratio, never the total.
    val previousWeight by animateFloatAsState(
        targetValue = when {
            previousPressed -> 1f
            playPressed -> 0.4f
            nextPressed -> 0.5f
            else -> 0.62f
        },
        animationSpec = TransportSpring,
        label = "previousWeight",
    )
    val playWeight by animateFloatAsState(
        targetValue = when {
            playPressed -> 2.2f
            previousPressed || nextPressed -> 1.3f
            else -> 1.9f
        },
        animationSpec = TransportSpring,
        label = "playWeight",
    )
    val nextWeight by animateFloatAsState(
        targetValue = when {
            nextPressed -> 1f
            playPressed -> 0.4f
            previousPressed -> 0.5f
            else -> 0.62f
        },
        animationSpec = TransportSpring,
        label = "nextWeight",
    )

    Row(
        modifier = modifier.height(TransportHeight),
        horizontalArrangement = Arrangement.spacedBy(TransportGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilledTonalIconButton(
            onClick = onPrevious,
            interactionSource = previous,
            modifier = Modifier
                .weight(previousWeight)
                .fillMaxHeight(),
            shape = ButtonGroupDefaults.connectedLeadingButtonShape,
        ) {
            Icon(
                Icons.Filled.SkipPrevious,
                contentDescription = "Previous",
                modifier = Modifier.size(30.dp),
            )
        }
        Button(
            onClick = onToggle,
            interactionSource = play,
            modifier = Modifier
                .weight(playWeight)
                .fillMaxHeight(),
            shape = ButtonGroupDefaults.connectedMiddleButtonShapes().shape,
            contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
        ) {
            if (buffering) {
                CircularProgressIndicator(
                    Modifier.size(30.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            } else {
                AnimatedContent(
                    targetState = playWhenReady,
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
                            sizeTransform = SizeTransform(clip = false),
                        )
                    },
                    label = "transportGlyph",
                ) { playing ->
                    Icon(
                        if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = null,
                        // Same 30dp as the previous/next glyphs in this row.
                        modifier = Modifier.size(30.dp),
                    )
                }
            }
            Spacer(Modifier.size(ButtonDefaults.IconSpacing))
            Text(
                if (playWhenReady) "Pause" else "Play",
                style = MaterialTheme.typography.titleMedium,
                // Beside the 30dp glyphs, but not louder than them.
                fontSize = 20.sp,
                lineHeight = 22.sp,
                maxLines = 1,
            )
        }
        FilledTonalIconButton(
            onClick = onNext,
            interactionSource = next,
            modifier = Modifier
                .weight(nextWeight)
                .fillMaxHeight(),
            shape = ButtonGroupDefaults.connectedTrailingButtonShape,
        ) {
            Icon(
                Icons.Filled.SkipNext,
                contentDescription = "Next",
                modifier = Modifier.size(30.dp),
            )
        }
    }
}

/**
 * The transport's own spring: the same damping and stiffness Metrolist animates its player controls
 * with, so a tap overshoots by roughly a tenth of the step and settles in about a third of a second.
 */
private val TransportSpring: SpringSpec<Float> = spring(dampingRatio = 0.6f, stiffness = 500f)

/**
 * The favourite button beside the title: a big rounded square that swells when it takes, on a spring
 * with real overshoot, so liking a track feels like it landed.
 */
@Composable
private fun LikeButton(liked: Boolean, onToggle: () -> Unit) {
    val bounce = remember { Animatable(1f) }
    val press = remember { MutableInteractionSource() }
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(liked) {
        if (!settled) {
            // Opening the player on an already-liked track must not bounce at you.
            settled = true
            return@LaunchedEffect
        }
        bounce.snapTo(1.45f)
        bounce.animateTo(1f, spring(dampingRatio = 0.28f, stiffness = 480f))
    }
    LaunchedEffect(press) {
        press.interactions.collectLatest { interaction ->
            when (interaction) {
                is PressInteraction.Press ->
                    bounce.animateTo(0.86f, spring(dampingRatio = 0.5f, stiffness = 900f))
                is PressInteraction.Release, is PressInteraction.Cancel ->
                    bounce.animateTo(1f, spring(dampingRatio = 0.35f, stiffness = 700f))
            }
        }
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
        interactionSource = press,
        modifier = Modifier.size(58.dp),
        shape = RoundedCornerShape(20.dp),
        color = container,
        contentColor = tint,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(
                if (liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                contentDescription = if (liked) "Unlike" else "Like",
                modifier = Modifier
                    .size(26.dp)
                    .graphicsLayer {
                        scaleX = bounce.value
                        scaleY = bounce.value
                    },
            )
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
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .semantics { contentDescription = label },
        shape = RoundedCornerShape(16.dp),
        color = container,
        contentColor = tint,
        enabled = enabled,
    ) {
        Box(
            Modifier.fillMaxWidth(),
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
