package app.norppa.ui.components

import android.content.Context
import android.content.Intent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import app.norppa.data.model.User

/**
 * Leaving the app on purpose: sharing a link, and opening the site's own page in a browser.
 *
 * Both are the same shape on every screen — an icon that does the one thing, and disappears where
 * there is no address to act on rather than sitting there dead. A page the site does not have (a
 * guest's likes, a generated mix) simply draws no button, which is why every entry point here takes a
 * nullable address.
 */
fun shareLink(context: Context, url: String?, title: String? = null) {
    val link = url?.takeIf { it.isNotBlank() } ?: return
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, link)
    title?.takeIf { it.isNotBlank() }?.let { send.putExtra(Intent.EXTRA_SUBJECT, it) }
    context.startActivity(Intent.createChooser(send, null))
}

fun openInBrowser(context: Context, url: String?) {
    val link = url?.takeIf { it.isNotBlank() } ?: return
    // A phone with no browser installed should do nothing, not crash the page it was opened from.
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, link.toUri())) }
}

/** Share [url], or nothing at all when there is no address to share. */
@Composable
fun ShareButton(url: String?, title: String? = null, modifier: Modifier = Modifier) {
    if (url.isNullOrBlank()) return
    val context = LocalContext.current
    IconButton(onClick = { shareLink(context, url, title) }, modifier = modifier) {
        Icon(Icons.Filled.Share, contentDescription = "Share")
    }
}

/** Open [url] in the phone's browser, or nothing at all when there is no address. */
@Composable
fun OpenInBrowserButton(url: String?, modifier: Modifier = Modifier) {
    if (url.isNullOrBlank()) return
    val context = LocalContext.current
    IconButton(onClick = { openInBrowser(context, url) }, modifier = modifier) {
        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open in browser")
    }
}

/**
 * The site's own addresses for the collections this app shows.
 *
 * Only addresses the site actually serves are built here: an account's tabs (`/tracks`, `/sets`,
 * `/reposts`) and a playlist's permalink are public pages, while the signed-in listener's likes and
 * playlists live behind `/you/library`, which needs their session — their own browser has it.
 */
object SoundCloudPages {

    /** Your own library, where both your likes and your playlists are listed. */
    const val LIBRARY = "https://soundcloud.com/you/library"

    fun tracks(user: User?): String? = user?.pageUrl?.let { "$it/tracks" }

    fun playlists(user: User?): String? = user?.pageUrl?.let { "$it/sets" }

    fun reposts(user: User?): String? = user?.pageUrl?.let { "$it/reposts" }

    /**
     * Likes are only a page of your own: the site keeps nobody else's likes public, so another
     * account's Likes tab has no address to open and says so by returning null.
     */
    fun likes(user: User?, ownUserId: Long?): String? =
        if (user != null && user.id == ownUserId) LIBRARY else null
}
