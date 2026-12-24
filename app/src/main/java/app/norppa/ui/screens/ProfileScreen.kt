package app.norppa.ui.screens

import androidx.compose.foundation.layout.heightIn
import app.norppa.ui.components.CollapsingHead
import app.norppa.ui.components.TrackListSkeleton
import app.norppa.ui.components.isWide
import app.norppa.ui.components.profileCover
import app.norppa.ui.components.rememberHeadState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.data.model.WebProfile
import app.norppa.ui.LocalAppActions
import app.norppa.ui.LocalBottomInset
import app.norppa.ui.LocalPlayback
import app.norppa.ui.components.ArtistShelf
import app.norppa.ui.components.CollectionGrid
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.HeroBackdrop
import app.norppa.ui.components.SectionHeader
import app.norppa.ui.components.ShareButton
import app.norppa.ui.components.TrackTableRow
import app.norppa.ui.components.WideButton
import app.norppa.ui.components.countLabel
import app.norppa.ui.components.formatCount
import app.norppa.ui.components.openExternal
import app.norppa.ui.theme.Dimens
import app.norppa.ui.theme.Motion
import app.norppa.ui.theme.itemMotion

/**
 * One account: who they are, what they are known for, and a tile for each collection, which has a page
 * of its own. The only list here is the short chart at the top.
 */
@Composable
fun ProfileScreen(
    onBack: () -> Unit,
    viewModel: ProfileViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val playback = LocalPlayback.current
    val playbackState by playback.nowPlaying.collectAsStateWithLifecycle()
    val bottom = LocalBottomInset.current
    val context = LocalContext.current

    // A refused follow used to change nothing and say nothing; the button looked broken.
    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        playback.showMessage(message)
        viewModel.consumeMessage()
    }

    val list = rememberLazyListState()
    HeroBackdrop(state.user?.avatar_url, list)
    LazyColumn(
        state = list,
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(bottom = bottom + 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "head") {
            ProfileHeader(
                state = state,
                onFollow = viewModel::toggleFollow,
                // A station needs something to seed it with: the chart is that seed, so the
                // button only exists once the popular tracks have loaded.
                onStartStation = state.popular.takeIf { it.isNotEmpty() }?.let { popular ->
                    { playback.startArtistStation(popular) }
                },
            )
        }

        // The chart first: what this act is known for is the reason most profiles are opened.
        if (state.popular.isNotEmpty()) {
            item { SectionHeader("Popular") }
            itemsIndexed(
                state.popular.take(POPULAR_ROWS),
                key = { _, track -> "pop-${track.id}" },
            ) { index, track ->
                TrackTableRow(
                    track = track,
                    rank = index + 1,
                    modifier = itemMotion(),
                    isCurrent = playbackState.current?.id == track.id,
                    isPlaying = playbackState.isPlaying,
                    onClick = { actions.play(state.popular, index, false) },
                )
            }
        }

        if (state.loading) {
            item(key = "skeleton") { TrackListSkeleton(itemMotion(), rows = POPULAR_ROWS) }
        }

        // The counts come from what was actually fetched, so a tile never promises a page that turns
        // out to be empty.
        item {
            val open = { section: ProfileSection -> actions.openProfileSection(state.profileId, section) }
            val loaded = state.user != null
            Spacer(Modifier.height(4.dp))
            CollectionGrid {
                tile(
                    title = "Tracks",
                    subtitle = if (state.trackCount == 0) "No uploads" else countLabel(state.trackCount, "upload"),
                    covers = state.trackCovers,
                    icon = Icons.Filled.MusicNote,
                    enabled = loaded,
                    onClick = { open(ProfileSection.TRACKS) },
                )
                val sets = state.playlistCount + state.albumCount
                tile(
                    title = "Playlists & albums",
                    subtitle = when {
                        sets == 0 -> "Nothing published"
                        state.albumCount == 0 -> countLabel(state.playlistCount, "playlist")
                        state.playlistCount == 0 -> countLabel(state.albumCount, "album")
                        else -> "${countLabel(state.playlistCount, "playlist")}, ${countLabel(state.albumCount, "album")}"
                    },
                    covers = state.playlistCovers + state.albumCovers,
                    icon = Icons.AutoMirrored.Filled.QueueMusic,
                    enabled = loaded,
                    onClick = { open(ProfileSection.PLAYLISTS) },
                )
                tile(
                    title = "Reposts",
                    // None in the latest pages does not mean none at all.
                    subtitle = if (state.repostCount in 1..<24) countLabel(state.repostCount, "repost") else "",
                    covers = state.repostCovers,
                    icon = Icons.Filled.Repeat,
                    enabled = loaded,
                    onClick = { open(ProfileSection.REPOSTS) },
                )
                tile(
                    title = "Likes",
                    subtitle = if (state.likeCount == 0) "Nothing liked" else countLabel(state.likeCount, "like"),
                    covers = state.likeCovers,
                    icon = Icons.Filled.Favorite,
                    enabled = loaded,
                    onClick = { open(ProfileSection.LIKES) },
                )
            }
        }

        val description = state.user?.description?.trim().orEmpty()
        if (description.isNotEmpty() || state.links.isNotEmpty()) {
            item {
                SectionHeader("About")
            }
            if (description.isNotEmpty()) {
                item { DescriptionCard(description) }
            }
            if (state.links.isNotEmpty()) {
                item {
                    LinksCard(state.links) { url ->
                        // The same guarded opener Settings uses: a phone without a browser gets a
                        // word instead of a crash.
                        if (!openExternal(context, url)) {
                            playback.showMessage("No browser on this phone — $url")
                        }
                    }
                }
            }
        }

        if (state.related.isNotEmpty()) {
            item {
                Spacer(Modifier.height(4.dp))
                SectionHeader("Fans also like")
            }
            item { ArtistShelf(state.related) { id -> actions.openArtist(id) } }
        }

        if (!state.loading && state.user == null) {
            item { EmptyState("This profile could not be loaded") }
        }
    }
    CollapsingHead(
        state = rememberHeadState(list, Dimens.heroArtwork),
        page = profileCover(state.profileId),
        cover = state.user?.avatar_url,
        title = state.user?.displayName.orEmpty(),
        size = Dimens.heroArtwork,
        corner = Dimens.heroArtwork / 2,
        icon = Icons.Filled.Person,
        onBack = onBack,
        onPlay = state.popular.takeIf { it.isNotEmpty() }?.let { popular -> { actions.play(popular, 0, false) } },
    ) {
        // The profile's own page, handed to whatever app the listener shares it to.
        ShareButton(state.user?.pageUrl, state.user?.displayName)
    }
}

/** How many lines the chart is allowed: enough to be a chart, few enough to stay a table. */
private const val POPULAR_ROWS = 5

/** How much of a description is shown before it is folded away. */
private const val DESCRIPTION_PREVIEW = 240

@Composable
private fun ProfileHeader(
    state: ProfileUiState,
    onFollow: () -> Unit,
    /** Offered when the profile has popular tracks to seed an endless station with. */
    onStartStation: (() -> Unit)?,
) {
    val user = state.user
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val wide = isWide()
    Column(
        // The picture itself is drawn by the bar over the list, which it shrinks into.
        if (wide) {
            Modifier
                .fillMaxWidth()
                .padding(top = Dimens.headerHeight)
                .heightIn(min = Dimens.heroArtwork)
                .padding(start = Dimens.heroArtwork + Dimens.screenPadding * 2, end = Dimens.screenPadding)
        } else {
            Modifier
                .fillMaxWidth()
                .padding(top = Dimens.headerHeight + Dimens.heroArtwork + 16.dp)
                .padding(horizontal = Dimens.screenPadding)
        },
        horizontalAlignment = if (wide) Alignment.Start else Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                user?.displayName.orEmpty(),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).semantics { heading() },
            )
            if (user?.verified == true) {
                Spacer(Modifier.width(6.dp))
                Icon(
                    Icons.Filled.Verified,
                    contentDescription = "Verified",
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
        // The account name under the display name, unless the display name is the account.
        val account = user?.username?.takeIf { it.isNotBlank() && it != user.displayName }
        listOfNotNull(account, user?.place).takeIf { it.isNotEmpty() }?.let { about ->
            Text(
                about.joinToString("  ·  "),
                style = MaterialTheme.typography.bodyMedium,
                color = quiet,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(Modifier.padding(vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Figure(formatCount(user?.followers_count), "Followers")
            Figure(formatCount(user?.followings_count), "Following")
            Figure(formatCount(state.trackCount.toLong()), "Tracks")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!state.isMine && user != null) {
                WideButton(
                    if (state.following) "Following" else "Follow",
                    if (state.following) Icons.Filled.Check else Icons.Filled.PersonAdd,
                    primary = !state.following,
                    onClick = onFollow,
                )
            }
            onStartStation?.let { start ->
                WideButton("Station", Icons.Filled.Radio, primary = state.isMine, onClick = start)
            }
        }
    }
}

@Composable
private fun Figure(value: String, label: String) {
    Column(Modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleMedium)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * The description as the account wrote it, with its addresses tappable.
 *
 * Uploaders put their links in the description far more often than in the profile's web-profile
 * list, so a description without link handling is a wall of text where the useful part — the
 * Bandcamp, the Instagram — is unreachable. The text is folded to a few lines until asked for more:
 * some accounts write an essay, and a profile page is not the place to read it.
 */
@Composable
private fun DescriptionCard(description: String) {
    var expanded by remember(description) { mutableStateOf(false) }
    val long = description.length > DESCRIPTION_PREVIEW || description.lines().size > 4
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.screenPadding),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                text = linksOf(description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (expanded) Int.MAX_VALUE else 5,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.animateContentSize(Motion.spatial()),
            )
            if (long) {
                TextButton(
                    onClick = { expanded = !expanded },
                    contentPadding = PaddingValues(0.dp),
                ) {
                    Text(if (expanded) "Show less" else "Show more")
                }
            }
        }
    }
}

/**
 * The links the account lists on its profile, as rows with the network they belong to.
 *
 * `users/{urn}/web-profiles` is where these live; the description is where they are usually typed.
 * Both are shown, because they are different promises: the list is curated, the description is what
 * somebody bothered to paste.
 */
@Composable
private fun LinksCard(links: List<WebProfile>, onOpen: (String) -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.screenPadding),
    ) {
        Column(Modifier.padding(vertical = 6.dp)) {
            links.forEach { link ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onOpen(link.url) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(link.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                        Text(
                            link.handle ?: link.url.substringAfter("//"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** The description with every http(s) address turned into something a tap can open. */
@Composable
private fun linksOf(text: String): androidx.compose.ui.text.AnnotatedString {
    val tint = MaterialTheme.colorScheme.primary
    return remember(text, tint) {
        buildAnnotatedString {
            var cursor = 0
            for (match in URL_PATTERN.findAll(text)) {
                append(text.substring(cursor, match.range.first))
                withLink(
                    LinkAnnotation.Url(
                        url = match.value,
                        styles = androidx.compose.ui.text.TextLinkStyles(
                            style = SpanStyle(
                                color = tint,
                                fontWeight = FontWeight.Medium,
                                textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                            ),
                        ),
                    )
                ) {
                    append(match.value)
                }
                cursor = match.range.last + 1
            }
            append(text.substring(cursor))
        }
    }
}

/** An address a description may hold: explicit schemes and bare `www.` hosts. */
private val URL_PATTERN = Regex("""(?:https?://|www\.)[^\s<>()]+""")
