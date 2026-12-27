package app.norppa.ui.screens

import androidx.compose.ui.unit.Dp
import app.norppa.data.at
import app.norppa.data.repo.at
import androidx.compose.ui.util.lerp
import app.norppa.ui.components.LocalSheetProgress
import app.norppa.ui.components.TrackStripState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.norppa.data.model.ArtworkUrls
import app.norppa.data.model.Track
import app.norppa.ui.components.BackdropAnchor
import app.norppa.ui.components.Haptic
import app.norppa.ui.components.Neighbours
import app.norppa.ui.components.TrackStrip
import app.norppa.ui.components.fadedEdges
import app.norppa.ui.components.rememberHaptics
import app.norppa.ui.theme.Motion
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The cover, which is swiped to change the track and tapped twice to like it. */
@Composable
internal fun CoverStage(
    modifier: Modifier,
    tracks: Neighbours,
    strip: TrackStripState,
    heightCap: Dp,
    /** Null when the cover has no backdrop to lie on. */
    backdropAnchor: BackdropAnchor?,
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
    val opened = LocalSheetProgress.current
    var hearts by remember(track.id) { mutableIntStateOf(0) }
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        // Over the backdrop the cover goes from edge to edge. Where that makes it a little higher than its
        // place it reaches under what is above and below, which is where it has faded; much higher, and it
        // is a plain cover with a margin instead.
        val backdropAnchor = backdropAnchor.takeIf { minOf(maxHeight, heightCap) >= maxWidth * COVER_FITS }
        val side = if (backdropAnchor != null) maxWidth
        else minOf(maxWidth - PlayerMargin * 2, maxHeight, heightCap, CoverSizeMax)
        // The taps are taken by the parent of the strip: laid over it they would take the swipes too.
        Box(
            // Without a backdrop the strip is as wide as the pane, so that a swiped cover
            // leaves over the edge of the screen instead of being cut off at the margin.
            (backdropAnchor?.run { Modifier.requiredSize(side).anchorsBackdrop() }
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
                // Settles to its size as the player opens; from above where it has to reach the edges.
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    val scale = lerp(if (backdropAnchor != null) 1.12f else 0.88f, 1f, opened().coerceIn(0f, 1f))
                    scaleX = scale
                    scaleY = scale
                }.clipToBounds(),
                state = strip,
            ) { shown ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    PlayerCover(shown.artwork_url, dissolves = backdropAnchor != null, Modifier.size(side))
                }
            }
            HeartBurst(hearts, Modifier.align(Alignment.Center))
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

/**
 * Title and artist: as smart scrobbling reads them if it is on, with what the upload says below.
 *
 * Both credits share a fixed space while they slide and crossfade.
 */
@Composable
internal fun TrackMetadata(
    track: Track,
    smartNames: SmartNames?,
    onSearchArtist: (String) -> Unit,
    onOpenArtist: (() -> Unit)?,
    /** For where there is little height: one line of title, and smaller. */
    small: Boolean,
) {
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
        (if (small) type.titleLarge.lineHeight.toDp() else type.headlineSmall.lineHeight.toDp() * 2) + type.titleMedium.lineHeight.toDp() +
            type.labelMedium.lineHeight.toDp() + 6.dp
    }
    Box(Modifier.fillMaxWidth().heightIn(min = room), contentAlignment = Alignment.BottomCenter) {
        if (beforeEnd) {
            Names(
                uploaded,
                small,
                onOpenArtist,
                Modifier.graphicsLayer {
                    alpha = 1f - change.value
                    translationY = -change.value * 16.dp.toPx()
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
                        val shown = change.value
                        alpha = shown
                        translationY = (1f - shown) * 16.dp.toPx()
                    },
                    transitionSpec = {
                        ContentTransform(fadeIn(Motion.effects()), fadeOut(Motion.fastEffects()), sizeTransform = null)
                    },
                    contentAlignment = Alignment.BottomCenter,
                    label = "Reading",
                ) { (title, artist) ->
                    if (artist.equals(track.artist, ignoreCase = true)) {
                        Names(title to artist, small, onOpenArtist)
                    } else {
                        var expanded by remember(artist) { mutableStateOf(false) }
                        Box {
                            Names(title to artist, small, { expanded = true }, actionLabel = "Artist options")
                            DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                                if (onOpenArtist != null) DropdownMenuItem(
                                    text = { Text("Open ${track.artist}") },
                                    onClick = {
                                        expanded = false
                                        onOpenArtist()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Search for $artist") },
                                    onClick = {
                                        expanded = false
                                        onSearchArtist(artist)
                                    },
                                )
                            }
                        }
                    }
                }
                Text(
                    "${track.title} by ${track.artist}",
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp)
                        .graphicsLayer {
                            alpha = ((change.value - 0.3f) / 0.5f).coerceIn(0f, 1f)
                            translationY = (1f - change.value) * 8.dp.toPx()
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
private fun Names(
    names: Pair<String, String>,
    small: Boolean,
    onOpenArtist: (() -> Unit)?,
    modifier: Modifier = Modifier,
    actionLabel: String = "Open artist profile",
) {
    val (title, artist) = names
    val artistLink = if (onOpenArtist != null) {
        Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = actionLabel, onClick = onOpenArtist)
    } else {
        Modifier
    }
    Column(modifier.fillMaxWidth()) {
        Text(
            title,
            modifier = Modifier.fillMaxWidth(),
            style = if (small) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            maxLines = if (small) 1 else 2,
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
            .background(if (dissolves && model != null) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerHigh),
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
                // Scaled, a picture bleeds a pixel over its edge, where the fade no longer reaches.
                modifier = Modifier.fillMaxSize().padding(vertical = if (dissolves) 2.dp else 0.dp),
            )
        }
    }
}
