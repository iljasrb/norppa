package app.norppa.ui.screens

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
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
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.data.folderDisplayName
import app.norppa.data.model.Comment
import app.norppa.data.scrobble.ScrobblePreview
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.model.TrackLinks
import app.norppa.playback.AudioStats
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalPlayback
import app.norppa.ui.components.Artwork
import app.norppa.ui.components.DetailRow
import app.norppa.ui.components.DetailSection
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.LikeButton
import app.norppa.ui.components.LoadingBox
import app.norppa.ui.components.ScrobbleThinking
import app.norppa.ui.components.SectionHeader
import app.norppa.ui.components.TrackRow
import app.norppa.ui.components.formatAge
import app.norppa.ui.components.formatCount
import app.norppa.ui.components.formatDuration
import app.norppa.ui.components.trackCountLabel
import app.norppa.ui.theme.Dimens
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    onBack: () -> Unit,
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

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val screenHeightPx = with(LocalDensity.current) {
        LocalConfiguration.current.screenHeightDp.dp.toPx()
    }
    // A fifth of the screen: far enough that scrolling the queue can never reach it by accident.
    val dismissThresholdPx = screenHeightPx * 0.18f
    // Starts off-screen and slides up on first frame: the player is an overlay now, so it owns its
    // own enter/exit animation instead of the nav graph.
    var dragOffset by remember { mutableFloatStateOf(screenHeightPx) }
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        animate(dragOffset, 0f, animationSpec = tween(240)) { value, _ -> dragOffset = value }
    }

    // Every way out goes through here so the player always slides away over the screen underneath,
    // never blinking to black. [then] runs once the player is out of the way, which is how tapping
    // the artist ends: you see the player collapse and the artist page is what is left behind.
    fun requestClose(then: (() -> Unit)? = null) {
        if (closing) return
        closing = true
        scope.launch {
            animate(dragOffset, screenHeightPx, animationSpec = tween(200)) { value, _ ->
                dragOffset = value
            }
            then?.invoke()
            onBack()
        }
    }

    BackHandler { requestClose() }

    // Swipe the whole player down to close it. The drag only starts once the list itself can no
    // longer scroll up, otherwise it would fight the queue underneath.
    val swipeToDismiss = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && dragOffset > 0f && available.y < 0f) {
                    val consumed = available.y.coerceAtLeast(-dragOffset)
                    dragOffset += consumed
                    return Offset(0f, consumed)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f &&
                    !listState.canScrollBackward
                ) {
                    dragOffset += available.y
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (dragOffset > 0f) {
                    // Distance only: a fling still fires when the gesture mostly scrolled the queue
                    // back to the top, and that must not throw the player away.
                    if (dragOffset > dismissThresholdPx) {
                        closing = true
                        animate(dragOffset, screenHeightPx, animationSpec = tween(180)) { v, _ ->
                            dragOffset = v
                        }
                        onBack()
                    } else {
                        animate(dragOffset, 0f, animationSpec = tween(240)) { v, _ -> dragOffset = v }
                    }
                }
                return Velocity.Zero
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .offset { IntOffset(0, dragOffset.roundToInt()) }
            .nestedScroll(swipeToDismiss)
            // It sits over the screen underneath now, so it has to paint itself — otherwise the
            // screen behind reads through the player.
            .background(MaterialTheme.colorScheme.background),
    ) {
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { requestClose() }) {
                    Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Close player", modifier = Modifier.size(28.dp))
                }
                Spacer(Modifier.weight(1f))
                // Fixed-size slot: a loading indicator that changes the row's height would push the
                // whole player down every time a seek buffers (and move the seek bar out from under
                // the finger), so buffering is shown on the play button instead.
                Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                    if (state.preparing) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    }
                }
            }
        }

        item {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Artwork(
                    track.artwork_url,
                    Dimens.playerArtworkMax,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f),
                    radius = 16.dp,
                )
            }
        }

        item {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
                Text(
                    track.title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val artistId = track.user?.id
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .then(
                            if (artistId != null) {
                                Modifier.clickable { requestClose { actions.openArtist(artistId) } }
                            } else {
                                Modifier
                            }
                        )
                        .padding(vertical = 2.dp, horizontal = 1.dp),
                ) {
                    Text(
                        track.artist,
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

        item {
            // The seek bar spans the full width, so its ends sit inside the system's edge-swipe
            // (back) zone: without this, starting a drag near either edge runs the predictive-back
            // animation and slides the player down instead of scrubbing.
            Column(
                Modifier
                    .padding(horizontal = 16.dp)
                    .systemGestureExclusion()
            ) {
                Slider(
                    value = fraction,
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
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        formatDuration(shownPositionMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        formatDuration(duration),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(onClick = playback::toggleShuffle) {
                    Icon(
                        Icons.Filled.Shuffle,
                        contentDescription = "Shuffle",
                        tint = if (state.shuffle) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = playback::previous, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous", modifier = Modifier.size(32.dp))
                }
                FilledIconButton(
                    onClick = playback::togglePlayPause,
                    modifier = Modifier.size(68.dp),
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) {
                    if (state.buffering) {
                        CircularProgressIndicator(
                            Modifier.size(26.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Icon(
                            if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (state.isPlaying) "Pause" else "Play",
                            modifier = Modifier.size(36.dp),
                        )
                    }
                }
                IconButton(onClick = playback::next, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "Next", modifier = Modifier.size(32.dp))
                }
                IconButton(onClick = playback::toggleRepeat) {
                    Icon(
                        Icons.Filled.Repeat,
                        contentDescription = "Repeat",
                        tint = if (state.repeatAll) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 32.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LikeButton(liked = track.id in likedIds) { viewModel.toggleLike(track) }
                val status = downloadStatuses[track.id]
                val pending = track.id in pendingDownloads
                val active = status != null && status.isActive
                val cached = status?.isComplete == true
                val exporting = exports[track.id]
                val canExport = viewModel.hasOriginal(track)
                var menuOpen by remember { mutableStateOf(false) }
                // Tapping the button only opens a menu when there is actually a choice to make;
                // otherwise it keeps meaning "save this one for offline".
                val hasChoice = canExport || cached || active || pending || exporting != null
                Box {
                    IconButton(
                        onClick = {
                            when {
                                pending || active -> viewModel.removeDownload(track.id)
                                exporting != null -> Unit
                                hasChoice -> menuOpen = true
                                else -> viewModel.download(track)
                            }
                        },
                    ) {
                        // Fixed 40dp slot: the progress ring replaces the icon in place, so starting a
                        // download never reflows the row.
                        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                            when {
                                pending -> CircularProgressIndicator(
                                    Modifier.size(22.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                exporting != null -> {
                                    CircularProgressIndicator(
                                        progress = { exporting.fraction },
                                        modifier = Modifier.size(30.dp),
                                        strokeWidth = 3.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    )
                                    Text(
                                        "${(exporting.fraction * 100).toInt()}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                active -> {
                                    CircularProgressIndicator(
                                        progress = { status.progress },
                                        modifier = Modifier.size(30.dp),
                                        strokeWidth = 3.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    )
                                    Text(
                                        "${(status.progress * 100).toInt()}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                cached -> Icon(
                                    Icons.Filled.CheckCircle,
                                    contentDescription = "Downloaded",
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                else -> Icon(
                                    Icons.Filled.Download,
                                    contentDescription = "Download",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        // The cache copy and the exported original are different things: one plays
                        // inside the app with no network, the other is a file you own.
                        if (!cached && !active && !pending) {
                            DropdownMenuItem(
                                text = { Text("Download") },
                                onClick = {
                                    menuOpen = false
                                    viewModel.download(track)
                                },
                            )
                        }
                        if (cached) {
                            DropdownMenuItem(
                                text = { Text("Delete download") },
                                onClick = {
                                    menuOpen = false
                                    viewModel.removeDownload(track.id)
                                },
                            )
                        }
                        if (canExport) {
                            DropdownMenuItem(
                                text = { Text("Export Original (Free DL)") },
                                onClick = {
                                    menuOpen = false
                                    viewModel.exportOriginal(track)
                                },
                            )
                        }
                    }
                }
                IconButton(onClick = { showAddToPlaylist = true }) {
                    Icon(
                        Icons.AutoMirrored.Filled.PlaylistAdd,
                        contentDescription = "Add to playlist",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // A plain IconButton cannot host this: it clips its content to the 48dp circle, and
                // it would put the badge on the circle's corner rather than on the icon's. So the
                // touch target is a 48dp box with an unbounded ripple, and the badge hugs the glyph.
                Box(
                    Modifier
                        .size(48.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(bounded = false, radius = 24.dp),
                            onClick = {
                                showComments = true
                                commentsViewModel.load(track.id, track.comment_count ?: 0L)
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    BadgedBox(
                        badge = {
                            // The sheet's total is live: posting or deleting inside it changes the
                            // count, and the track object still carries the snapshot from queueing.
                            val count = if (commentsState.trackId == track.id) {
                                commentsState.total
                            } else {
                                track.comment_count ?: 0L
                            }
                            if (count > 0) {
                                Badge(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                ) {
                                    Text(formatCount(count))
                                }
                            }
                        },
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Comment,
                            contentDescription = "Comments",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                // The one action here that needs the track to have a page: a download queued by a
                // build that stored no track JSON comes back without a permalink, and a dead-looking
                // icon in a fixed slot says that without moving the row around.
                val shareLink = TrackLinks.permalink(track)
                IconButton(
                    onClick = { shareTrack(context, shareLink) },
                    enabled = shareLink != null,
                ) {
                    Icon(
                        Icons.Filled.Share,
                        contentDescription = "Share track",
                        tint = if (shareLink != null) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f),
                    )
                }
                IconButton(onClick = { showDetails = true }) {
                    Icon(
                        Icons.Filled.Info,
                        contentDescription = "Stream details",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (state.queue.size > 1) {
            val playing = state.index.coerceIn(0, state.queue.lastIndex)
            val upcoming = state.queue.size - playing - 1
            item {
                SectionHeader(
                    "Queue",
                    subtitle = when (upcoming) {
                        0 -> "Nothing after this"
                        1 -> "1 track next"
                        else -> "$upcoming tracks next"
                    },
                )
            }
            // The playing track first, then everything that will follow it. The rows below the
            // current one are not resolved yet — they get their URL when they are nearly on — so
            // tapping one is a request, not a seek, which is why this list is the queue and not
            // the player's playlist.
            itemsIndexed(state.queue.drop(playing), key = { _, track -> track.id }) { offset, track ->
                val position = playing + offset
                TrackRow(
                    track = track,
                    isCurrent = position == playing,
                    isPlaying = state.isPlaying,
                    onClick = {
                        playback.playAt(position)
                        actions.openPlayer()
                    },
                )
            }
        }
    }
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
