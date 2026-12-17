package app.norppa.ui.screens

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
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
import app.norppa.ui.components.Artwork
import app.norppa.ui.components.CollectionCard
import app.norppa.ui.components.EmptyState
import app.norppa.ui.components.LoadingBox
import app.norppa.ui.components.SectionHeader
import app.norppa.ui.components.ShareButton
import app.norppa.ui.components.TrackTableRow
import app.norppa.ui.components.countLabel
import app.norppa.ui.components.formatCount
import app.norppa.ui.components.openExternal
import app.norppa.ui.theme.Dimens

/**
 * An account as a hub: who they are, what they have, and what they say about themselves.
 *
 * The lists used to be stacked into this one scroll — popular, then playlists, then the latest
 * uploads, each as long as it happened to be — which made the page bottomless and buried everything
 * below the first list. Now each collection is a card with its own page, the way the Library tab
 * works, and the only list that stays is the small chart at the top: five lines of a table, not five
 * cards' worth of artwork.
 */
@Composable
fun ProfileScreen(
    onBack: () -> Unit,
    viewModel: ProfileViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val playback = LocalPlayback.current
    val playbackState by playback.state.collectAsStateWithLifecycle()
    val bottom = LocalBottomInset.current
    val context = LocalContext.current

    // A refused follow used to change nothing and say nothing; the button looked broken.
    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        playback.showMessage(message)
        viewModel.consumeMessage()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(bottom = bottom + 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Spacer(Modifier.weight(1f))
                // The profile's own page, handed to whatever app the listener shares it to.
                ShareButton(state.user?.pageUrl, state.user?.displayName)
            }
        }

        item {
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
                    modifier = Modifier.animateItem(),
                    isCurrent = playbackState.current?.id == track.id,
                    isPlaying = playbackState.isPlaying,
                    onClick = { actions.play(state.popular, index, false) },
                )
            }
        }

        if (state.loading) {
            item { LoadingBox() }
        }

        // One card per collection. The counts come from what was actually fetched, so a card never
        // promises a page that turns out to be empty.
        item {
            Spacer(Modifier.height(4.dp))
            CollectionCard(
                title = "Tracks",
                subtitle = if (state.trackCount == 0) "No uploads yet"
                else countLabel(state.trackCount, "upload"),
                covers = state.trackCovers,
                icon = Icons.Filled.MusicNote,
                enabled = state.user != null,
                onClick = { actions.openProfileSection(state.profileId, ProfileSection.TRACKS) },
            )
        }
        item {
            CollectionCard(
                title = "Playlists & albums",
                subtitle = when {
                    state.playlistCount + state.albumCount == 0 -> "Nothing published yet"
                    state.albumCount == 0 -> countLabel(state.playlistCount, "playlist")
                    state.playlistCount == 0 -> countLabel(state.albumCount, "album")
                    else -> "${countLabel(state.playlistCount, "playlist")} · " +
                        countLabel(state.albumCount, "album")
                },
                covers = state.playlistCovers + state.albumCovers,
                icon = Icons.AutoMirrored.Filled.QueueMusic,
                enabled = state.user != null,
                onClick = { actions.openProfileSection(state.profileId, ProfileSection.PLAYLISTS) },
            )
        }
        item {
            CollectionCard(
                title = "Reposts",
                subtitle = if (state.repostCount == 0) "Nothing reposted yet"
                else countLabel(state.repostCount, "repost"),
                covers = state.repostCovers,
                icon = Icons.Filled.Repeat,
                enabled = state.user != null,
                onClick = { actions.openProfileSection(state.profileId, ProfileSection.REPOSTS) },
            )
        }
        item {
            CollectionCard(
                title = "Likes",
                subtitle = if (state.likeCount == 0) "Nothing liked yet"
                else countLabel(state.likeCount, "like"),
                covers = state.likeCovers,
                icon = Icons.Filled.Favorite,
                enabled = state.user != null,
                onClick = { actions.openProfileSection(state.profileId, ProfileSection.LIKES) },
            )
        }

        val description = state.user?.description?.trim().orEmpty()
        if (description.isNotEmpty() || state.links.isNotEmpty()) {
            item {
                SectionHeader("About", subtitle = state.user?.place)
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
    Column(Modifier.padding(horizontal = Dimens.screenPadding)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Artwork(user?.avatar_url, 96.dp, radius = 50.dp, icon = Icons.Filled.Person)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        user?.displayName ?: "Profile",
                        style = MaterialTheme.typography.headlineSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (user?.verified == true) {
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            Icons.Filled.Verified,
                            contentDescription = "Verified",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                // The account name under the display name, unless the display name is the account.
                user?.full_name?.takeIf { it.isNotBlank() && it != user.username }?.let { full ->
                    Text(
                        full,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    buildString {
                        append(formatCount(user?.followers_count))
                        append(" followers")
                        append("  ·  ")
                        append(formatCount(user?.followings_count))
                        append(" following")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if ((!state.isMine && user != null) || onStartStation != null) {
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        onStartStation?.let { start ->
                            FilledTonalButton(onClick = start) {
                                Icon(
                                    Icons.Filled.Radio,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Station")
                            }
                        }
                        if (!state.isMine && user != null) {
                            FilledTonalButton(onClick = onFollow) {
                                Icon(
                                    if (state.following) Icons.Filled.Check else Icons.Filled.Person,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(if (state.following) "Following" else "Follow")
                            }
                        }
                    }
                }
            }
        }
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
                modifier = Modifier.animateContentSize(),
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
