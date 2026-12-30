package app.norppa.ui.screens

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.unit.Dp
import app.norppa.data.at
import app.norppa.data.repo.at
import app.norppa.ui.components.risesWithSheet
import app.norppa.ui.components.isWide
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.data.folderDisplayName
import app.norppa.data.model.Comment
import app.norppa.data.model.Track
import app.norppa.data.model.TrackLinks
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalPlayback
import app.norppa.ui.LocalSession
import app.norppa.ui.components.AddToPlaylistSheet
import app.norppa.ui.components.BackdropAnchor
import app.norppa.ui.components.CastDeviceDialog
import app.norppa.ui.components.CoverBackdrop
import app.norppa.ui.components.Haptic
import app.norppa.ui.components.Neighbours
import app.norppa.ui.components.formatDuration
import app.norppa.ui.components.neighbours
import app.norppa.ui.components.rememberHaptics
import app.norppa.ui.components.rememberTrackStripState
import app.norppa.ui.components.shareLink
import app.norppa.ui.theme.Motion
import kotlin.math.abs
import kotlinx.coroutines.delay
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    onBack: () -> Unit,
    /**
     * The sheet's nested-scroll connection. The queue hands its downward surplus to the sheet, which
     * is what lets a pull anywhere on the player close it once there is nothing left to scroll.
     */
    scroll: NestedScrollConnection? = null,
    /** The sheet is open. It stays composed behind the bar, where it must not ask for anything. */
    open: Boolean = true,
    viewModel: PlayerViewModel = hiltViewModel(),
    commentsViewModel: CommentsViewModel = hiltViewModel(),
    extras: PlayerExtrasViewModel = hiltViewModel(),
    menuViewModel: TrackMenuViewModel = hiltViewModel(),
) {
    val playback = LocalPlayback.current
    val actions = LocalAppActions.current
    // Read the clock only in the seek, lyrics and timed-comment scopes.
    val live = playback.state.collectAsStateWithLifecycle()
    val state by remember(live) {
        derivedStateOf(structuralEqualityPolicy()) { live.value.copy(positionMs = 0L) }
    }
    val likedIds by viewModel.likedIds.collectAsStateWithLifecycle()
    val repostedIds by viewModel.repostedIds.collectAsStateWithLifecycle()
    val repostBusy by viewModel.repostBusy.collectAsStateWithLifecycle()
    val coverBackdrop by viewModel.coverBackdrop.collectAsStateWithLifecycle()
    val signedIn by LocalSession.current.loggedIn.collectAsStateWithLifecycle()
    val downloadStatuses by viewModel.downloadStatuses.collectAsStateWithLifecycle()
    val pendingDownloads by viewModel.pendingDownloads.collectAsStateWithLifecycle()
    val castState by viewModel.castState.collectAsStateWithLifecycle()
    val castDevices by viewModel.castDevices.collectAsStateWithLifecycle()
    val castEnabled by viewModel.castEnabled.collectAsStateWithLifecycle()
    val track = state.current
    LaunchedEffect(open) { extras.setOpen(open) }
    val lyrics = extras.lyrics.collectAsStateWithLifecycle().value?.takeIf { it.trackId == track?.id }?.value
    val chapters = extras.chapters.collectAsStateWithLifecycle().value?.takeIf { it.trackId == track?.id }?.value.orEmpty()
    val bubbles = extras.bubbles.collectAsStateWithLifecycle().value?.takeIf { it.trackId == track?.id }?.value.orEmpty()
    val lyricsOn by extras.lyricsOn.collectAsStateWithLifecycle()
    val lyricsSettled by extras.lyricsSettled.collectAsStateWithLifecycle()
    val lyricsPending = lyricsOn && lyrics == null && lyricsSettled != track?.id
    val timedComments by extras.timedComments.collectAsStateWithLifecycle()
    val wordLyrics by extras.wordLyrics.collectAsStateWithLifecycle()
    val wordsMissing by extras.wordsMissing.collectAsStateWithLifecycle()
    val sleepPlan by extras.sleepPlan.collectAsStateWithLifecycle()
    val sleepOptions by extras.sleepOptions.collectAsStateWithLifecycle()
    var showSleep by remember { mutableStateOf(false) }
    var showChapters by remember(track?.id) { mutableStateOf(false) }
    var reviewing by remember(track?.id) { mutableStateOf(false) }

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
    LaunchedEffect(pendingSeekMs) {
        val target = pendingSeekMs ?: return@LaunchedEffect
        withTimeoutOrNull(2000) {
            snapshotFlow { live.value.positionMs }.first { abs(it - target) <= PositionTickMs }
        }
        pendingSeekMs = null
    }
    val commentsState by commentsViewModel.state.collectAsStateWithLifecycle()
    val exports by viewModel.exports.collectAsStateWithLifecycle()
    val scrobblePreview by viewModel.scrobblePreview.collectAsStateWithLifecycle()
    val part by viewModel.scrobblePart.collectAsStateWithLifecycle()
    val smartNames by viewModel.smartNames.collectAsStateWithLifecycle()
    val askForFolder by viewModel.askForFolder.collectAsStateWithLifecycle()
    val commentCount = if (track != null && commentsState.trackId == track.id) {
        commentsState.total
    } else {
        track?.comment_count
    }

    if (showDetails && track != null) {
        val detailsState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val audioPath by remember(track.id) { viewModel.audioPath(track.id) }
            .collectAsStateWithLifecycle(emptyList())
        ModalBottomSheet(onDismissRequest = { showDetails = false }, sheetState = detailsState) {
            val source = part?.first ?: track
            val variants by produceState(emptyList<Pair<String, String>>(), source) {
                value = extras.otherReadings(source)
            }
            val djStatus by playback.djStatus.collectAsStateWithLifecycle()
            val preview by playback.djPreview.collectAsStateWithLifecycle()
            val cue = preview?.takeIf { canSeek && it.from == track.id.toString() }
            TrackInfoSheet(
                onJumpToTransition = cue?.let { plan -> { playback.seekToTransition(plan) } },
                djStatus = djStatus,
                djPlan = preview?.takeIf { it.from == track.id.toString() },
                djProgress = playback.djProgress,
                alternatives = variants,
                track = track,
                audioPath = audioPath,
                audioLoading = state.preparing || state.buffering,
                commentCount = commentCount,
                // Of a mix that is scrobbled track by track, the one playing.
                scrobble = part?.second ?: scrobblePreview?.takeIf { it.first == track.id }?.second,
                onCorrect = { shown, artist, title -> viewModel.correctScrobble(part?.first ?: shown, artist, title) },
                onForget = { id -> viewModel.forgetScrobbleCorrection(part?.first?.id ?: id) },
            )
        }
    }

    if (showSleep) {
        SleepTimerSheet(
            options = sleepOptions,
            plan = sleepPlan,
            canShake = extras.canShake,
            onStart = extras::startSleep,
            onCancel = extras::cancelSleep,
            onDismiss = { showSleep = false },
        )
    }
    if (showChapters && chapters.isNotEmpty()) {
        ChaptersSheet(
            chapters = chapters,
            current = chapters.at(live.value.positionMs),
            onPick = {
                showChapters = false
                seekTo(it.startMs)
            },
            onDismiss = { showChapters = false },
        )
    }
    val reading = scrobblePreview?.takeIf { it.first == track?.id }?.second
    val needsReview = reading?.doubtful == true && reading.connected
    val playNumber by playback.playNumber.collectAsStateWithLifecycle()
    var alerted by rememberSaveable { mutableStateOf(-1L) }
    val alertHaptics = rememberHaptics()
    LaunchedEffect(open, needsReview, playNumber) {
        if (open && needsReview && playNumber > 0 && alerted != playNumber) {
            kotlinx.coroutines.delay(240)
            alerted = playNumber
            alertHaptics(Haptic.UNSURE)
        }
    }
    if (reviewing && track != null && reading != null) {
        val others by produceState(emptyList<Pair<String, String>>(), track.id) { value = extras.otherReadings(track) }
        FixDialog(
            artist = reading.artist,
            title = reading.title,
            alternatives = others,
            doubtful = reading.doubtful,
            onDismiss = { reviewing = false },
            onSave = { artist, title ->
                reviewing = false
                viewModel.correctScrobble(track, artist, title)
            },
        )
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
        AddToPlaylistSheet(target, onDismiss = { playlistTrack = null })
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
                onPost = { commentsViewModel.post(playback.state.value.positionMs) },
                onReply = commentsViewModel::startReply,
                onCancelReply = commentsViewModel::cancelReply,
                onDelete = commentsViewModel::delete,
                onLike = commentsViewModel::toggleLike,
                onSort = commentsViewModel::sortBy,
                onFocusSeen = commentsViewModel::forgetFocus,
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

    val queueState = rememberLazyListState()
    // Which pane the pill in the top bar is on. Without words to show there is no pane for them.
    var chosenPane by rememberSaveable { mutableStateOf(PlayerPane.TRACK) }
    val lyricsStay = chosenPane == PlayerPane.LYRICS && lyricsPending
    val pane = if (chosenPane == PlayerPane.LYRICS && lyrics == null && !lyricsStay) PlayerPane.TRACK else chosenPane
    val view = LocalView.current
    val followingLyrics = open && pane == PlayerPane.LYRICS && state.isPlaying
    DisposableEffect(view, followingLyrics) {
        view.keepScreenOn = followingLyrics
        onDispose { view.keepScreenOn = false }
    }
    val haptics = rememberHaptics()
    val onPane: (PlayerPane) -> Unit = {
        haptics(Haptic.STEP)
        dragValue = null
        chosenPane = it
    }

    val playing = if (state.queue.isEmpty()) 0 else state.index.coerceIn(0, state.queue.lastIndex)

    val chapterMarks = remember(chapters, duration) {
        if (duration > 0) chapters.map { it.startMs.toFloat() / duration }.filter { it in 0.01f..0.99f }
        else emptyList()
    }
    val seekRow: @Composable () -> Unit = {
        val drag = dragValue
        val shownPositionMs = drag?.let { (it * duration).toLong() } ?: pendingSeekMs ?: if (open) live.value.positionMs else playback.state.value.positionMs
        val targetFraction = if (duration > 0) {
            (shownPositionMs.toFloat() / duration).coerceIn(0f, 1f)
        } else 0f

        // The position arrives twice a second, so it is animated across one report. A seek, a new track or a resume is
        // snapped.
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
        SeekBlock(
            fraction = { if (drag != null || pendingSeekMs != null) targetFraction else smoothFraction.value },
            positionLabel = formatDuration(shownPositionMs),
            durationLabel = remember(duration) { if (duration > 0) formatDuration(duration) else "–:––" },
            enabled = canSeek,
            playing = state.isPlaying,
            marks = chapterMarks,
            chapter = chapters.getOrNull(chapters.at(shownPositionMs))?.title,
            onChapters = { showChapters = true },
            onValueChange = { dragValue = it },
            onValueChangeCancelled = { dragValue = null },
            onValueChangeFinished = {
                dragValue?.let { seekTo((it * duration).toLong()) }
                dragValue = null
            },
        )
    }
    val tracks = state.neighbours() ?: Neighbours(null, track, null)
    val strip = rememberTrackStripState()
    val skipScope = rememberCoroutineScope()
    val skipLock = remember { Mutex() }
    fun skipWithCover(direction: Int, action: () -> Unit) {
        skipScope.launch {
            // Rapid taps advance in order, using the neighbours after each completed switch.
            skipLock.withLock {
                val current = playback.state.value.neighbours() ?: return@withLock
                val neighbour = if (direction > 0) current.previous else current.next
                if (pane != PlayerPane.TRACK || neighbour == null || neighbour.id == current.current.id) {
                    action()
                } else {
                    strip.slide(current.current.id, direction, skip = action)
                }
            }
        }
    }
    val transportRow: @Composable () -> Unit = {
        TransportGroup(
            playWhenReady = state.playWhenReady,
            buffering = state.buffering || state.preparing,
            liked = track.id in likedIds,
            onPrevious = { playback.previous { skipWithCover(1, playback::skipToPrevious) } },
            onToggle = playback::togglePlayPause,
            onLike = { viewModel.toggleLike(track) },
            onNext = { skipWithCover(-1, playback::next) },
            showLike = signedIn,
            modifier = Modifier.risesWithSheet(56.dp).fillMaxWidth().padding(horizontal = PlayerMargin),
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
        sleep = sleepPlan?.label(System.currentTimeMillis()),
        onSleep = { showSleep = true },
        blocked = track.user?.id in extras.blockedIds.collectAsStateWithLifecycle().value,
        onBlock = track.user?.id?.takeIf { it != 0L }?.let { { menuViewModel.toggleBlocked(track) } },
    )
    val backdropAnchor = remember { BackdropAnchor() }
    if (coverBackdrop) {
        CoverBackdrop(
            strip.facing(tracks).artwork_url, backdropAnchor,
            dimmed = pane != PlayerPane.TRACK || isWide(),
            next = tracks.next?.artwork_url,
        )
    }

    val openComments: (Comment?) -> Unit = { focus ->
        showComments = true
        commentsViewModel.load(track.id, track.comment_count ?: 0L, focus)
    }
    val topBar: @Composable () -> Unit = {
        PlayerTopBar(
            panes = if (lyrics != null || lyricsStay) PlayerPane.entries else PlayerPane.entries - PlayerPane.LYRICS,
            pane = pane,
            onPane = onPane,
            onClose = onBack,
            castEnabled = castEnabled,
            castConnected = castState.isConnected,
            onCastClick = { showCastDialog = true },
        )
    }
    val actionRow: @Composable () -> Unit = {
        TrackActions(
            modifier = Modifier.risesWithSheet(72.dp).padding(horizontal = PlayerMargin),
            track = track,
            shuffle = state.shuffle,
            onShuffle = playback::toggleShuffle,
            repeatAll = state.repeatAll,
            onRepeat = playback::toggleRepeat,
            onAddToPlaylist = { playlistTrack = track },
            onComments = { openComments(null) },
            commentCount = commentCount ?: 0L,
            download = downloadStatuses[track.id],
            pendingDownload = track.id in pendingDownloads,
            export = exports[track.id],
            canExport = viewModel.hasOriginal(track),
            onDownload = { viewModel.download(track) },
            onRemoveDownload = { viewModel.removeDownload(track.id) },
            onExportOriginal = { viewModel.exportOriginal(track) },
            onDetails = { showDetails = true },
            onReview = if (needsReview) ({ reviewing = true }) else null,
            options = options,
        )
    }
    val cover: @Composable (Modifier, Boolean, Dp) -> Unit = { modifier, onBackdrop, height ->
        CoverStage(
            modifier = modifier,
            tracks = tracks,
            strip = strip,
            heightCap = height,
            backdropAnchor = backdropAnchor.takeIf { onBackdrop && coverBackdrop },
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
    val facing = strip.facing(tracks)
    val words: @Composable (Boolean) -> Unit = { small ->
        // Switches while the cover is still held, at the point where letting go would change the track.
        AnimatedContent(
            targetState = facing,
            contentKey = { Triple(it.id, it.title, it.artist) },
            modifier = Modifier.risesWithSheet(28.dp).fillMaxWidth().padding(horizontal = PlayerMargin),
            contentAlignment = Alignment.BottomCenter,
            transitionSpec = {
                ContentTransform(fadeIn(tween(190)), fadeOut(tween(190)), sizeTransform = null)
            },
            label = "title",
        ) { shown ->
            TrackMetadata(
                track = shown,
                smartNames = smartNames?.takeIf { it.trackId == shown.id },
                onSearchArtist = { name ->
                    actions.search(SearchRequest(name, SearchCategory.PEOPLE))
                    onBack()
                },
                onOpenArtist = options.onOpenArtist.takeIf { shown.id == track.id },
                small = small,
            )
        }
    }
    val bubble: @Composable (Modifier) -> Unit = { modifier ->
        CommentBubbleRow(bubbles.at(if (open) live.value.positionMs else playback.state.value.positionMs), openComments, modifier.padding(horizontal = PlayerMargin))
    }
    val queue: @Composable (Modifier) -> Unit = { modifier ->
        val dj by viewModel.autoDj.collectAsStateWithLifecycle()
        QueuePane(
            autoDj = dj.enabled,
            onAutoDj = viewModel::setAutoDjEnabled,
            modifier = modifier,
            queue = state.queue,
            playing = playing,
            isPlaying = state.isPlaying,
            listState = queueState,
            onPlayAt = playback::playAt,
            onMove = { from, to -> playback.moveUpcoming(state.queue, from, to) },
            onRemove = { at -> playback.removeUpcoming(state.queue, at) },
        )
    }
    val lyricsPage: @Composable (Modifier) -> Unit = { modifier ->
        if (lyrics != null || lyricsStay) Column(modifier) {
            if (lyrics != null) key(track.id) {
                LyricsPane(lyrics, live.value.positionMs, state.isPlaying, seekTo, Modifier.weight(1f))
            } else Spacer(Modifier.weight(1f))
            LyricsSource(wordLyrics, wordsMissing, extras::setWordLyrics)
        }
    }
    val paneDirection = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
    val paneChange: AnimatedContentTransitionScope<PlayerPane>.() -> ContentTransform = {
        Motion.pane(if (targetState > initialState) paneDirection else -paneDirection)
    }
    val roomForComments = timedComments && (facing.comment_count ?: 0L) > 0L

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .then(if (scroll != null) Modifier.nestedScroll(scroll) else Modifier)
            .safeDrawingPadding(),
    ) {
        if (maxWidth > maxHeight) {
            // On its side: the cover on the left, and everything that is said or pressed on the right.
            val low = maxHeight < 480.dp
            val coverWidth = minOf(maxHeight, maxWidth * 0.44f)
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxHeight().width(coverWidth), contentAlignment = Alignment.Center) {
                    cover(Modifier.fillMaxSize(), false, CoverSizeMax)
                    if (roomForComments) bubble(Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp))
                }
                Column(
                    Modifier.weight(1f).fillMaxHeight().padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(if (low) 6.dp else PlayerSectionGap),
                ) {
                    topBar()
                    AnimatedContent(pane, Modifier.weight(1f).fillMaxWidth(), paneChange, label = "Player pane") { shown ->
                        when (shown) {
                            PlayerPane.QUEUE -> queue(Modifier)
                            PlayerPane.LYRICS -> lyricsPage(Modifier.fillMaxHeight())
                            PlayerPane.TRACK -> Box(
                                Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                                contentAlignment = Alignment.Center,
                            ) { words(low) }
                        }
                    }
                    seekRow()
                    transportRow()
                    // A list needs the height more than the row of buttons does.
                    if (!low || pane == PlayerPane.TRACK) actionRow()
                }
            }
            return@BoxWithConstraints
        }
        Column(Modifier.fillMaxSize()) {
            // Above the cover, which can reach under it.
            Box(Modifier.zIndex(1f)) { topBar() }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val fontScale = LocalDensity.current.fontScale
                val scrollControls = maxHeight < 400.dp || (fontScale > 1.65f && maxHeight < 500.dp)
                val scrollTrack = scrollControls && pane == PlayerPane.TRACK
                val sectionGap = if (scrollControls) PlayerSectionGap else {
                    (maxHeight * 0.03f).coerceIn(PlayerSectionGap, 26.dp)
                }
                // The rows stand further from the edge than from each other. What the system keeps free counts.
                val systemGap = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()
                val bottomGap = maxOf(sectionGap - PlayerSectionGap, sectionGap + PlayerSectionGap - systemGap)
                val paneHeight = maxHeight
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(bottom = bottomGap)
                        .then(if (scrollTrack) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                    verticalArrangement = Arrangement.spacedBy(sectionGap),
                ) {
                    AnimatedContent(
                        targetState = pane,
                        transitionSpec = paneChange,
                        modifier = Modifier.fillMaxWidth().then(if (scrollTrack) Modifier else Modifier.weight(1f)),
                        label = "Player pane",
                    ) { shown ->
                        when (shown) {
                            PlayerPane.QUEUE -> queue(Modifier.heightIn(max = paneHeight))
                            PlayerPane.LYRICS -> lyricsPage(Modifier.heightIn(max = paneHeight))
                            PlayerPane.TRACK -> Column(
                                Modifier.fillMaxWidth().then(if (scrollTrack) Modifier else Modifier.fillMaxHeight()),
                                verticalArrangement = Arrangement.spacedBy(PlayerSectionGap),
                            ) {
                                // Only for a pane that scrolls; otherwise the cover takes all the room the rest leaves.
                                val cap = if (scrollTrack) LocalConfiguration.current.screenHeightDp.dp * 0.42f else CoverSizeMax
                                cover(Modifier.fillMaxWidth().then(if (scrollTrack) Modifier else Modifier.weight(1f)), true, cap)
                                // Keep the cover constraints steady. Move only the title layer,
                                // starting as soon as the strip faces the next track.
                                val slot = if (timedComments) CommentBubbleHeight + PlayerSectionGap else 0.dp
                                val shift = animateFloatAsState(
                                    if (roomForComments) 0f else 1f,
                                    tween(190),
                                    label = "Title position",
                                )
                                Box(Modifier.fillMaxWidth()) {
                                    Box(Modifier.padding(bottom = slot).graphicsLayer {
                                        translationY = slot.toPx() * shift.value
                                    }) { words(false) }
                                    if (roomForComments && facing.id == track.id) {
                                        bubble(Modifier.align(Alignment.BottomCenter).graphicsLayer {
                                            alpha = 1f - shift.value
                                        })
                                    }
                                }
                            }
                        }
                    }
                    seekRow()
                    transportRow()
                    actionRow()
                }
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

internal val CoverSizeMax = 480.dp

/** The share of its height a cover from edge to edge must at least have room for. */
internal const val COVER_FITS = 0.78f

internal val CoverCorner = 24.dp
private val PlayerSectionGap = 12.dp
internal val PlayerMargin = 16.dp
internal val SeekGap = 16.dp
internal val CommentBubbleHeight = 36.dp

/** What the middle of the player shows. */
internal enum class PlayerPane(val label: String, val icon: ImageVector) {
    TRACK("Track", Icons.Filled.Headphones),
    QUEUE("Queue", Icons.AutoMirrored.Filled.QueueMusic),
    LYRICS("Lyrics", Icons.Filled.Lyrics),
}
