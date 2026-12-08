package app.norppa

import android.content.Intent
import android.util.Log
import app.norppa.data.EventLog
import app.norppa.data.remote.SoundCloudApi
import app.norppa.data.remote.WebBridge
import app.norppa.data.repo.CommentRepository
import app.norppa.data.repo.LibraryRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * On-device verification of the write paths, driven from the launcher instead of a finger.
 *
 * A like, a repost and a playlist edit all end at the same place — the edge refusing a create until its
 * check is answered — and that path cannot be tested from a unit test: it needs a real session, a real
 * WebView and a check a person answers. So a debuggable build can be started with an extra and will run
 * one action through the *same* repositories the buttons use:
 *
 * ```
 * adb shell am start -n app.norppa.debug/app.norppa.MainActivity \
 *     --es probe like --el track 2213922554
 * ```
 *
 * The result goes to logcat under [TAG] and into the troubleshooting export, and the caller is expected
 * to check the server independently (`GET me/track_likes/ids`, `GET playlists/{id}`) rather than trust
 * the line the app printed. Nothing here runs unless the build is debuggable *and* the extra is present,
 * so it is inert in a release build.
 */
@Singleton
class DebugActions @Inject constructor(
    private val library: LibraryRepository,
    private val comments: CommentRepository,
    private val api: SoundCloudApi,
    private val webBridge: WebBridge,
    private val eventLog: EventLog,
) {

    /** True when this launch asked for an action rather than a screen. */
    fun requested(intent: Intent?): Boolean = op(intent) != null

    suspend fun run(intent: Intent?) {
        if (!BuildConfig.DEBUG) return
        val action = op(intent) ?: return
        val trackId = intent?.getLongExtra("track", 0L) ?: 0L
        val playlistId = intent?.getLongExtra("playlist", 0L) ?: 0L
        val title = intent?.getStringExtra("title").orEmpty().ifBlank { "probe" }
        val userId = intent?.getLongExtra("user", 0L) ?: 0L
        val commentId = intent?.getLongExtra("comment", 0L) ?: 0L
        withContext(Dispatchers.IO) {
            val result = runCatching {
                when (action) {
                    "like" -> library.setLiked(api.track(trackId), liked = true).toString()
                    "unlike" -> library.setLiked(api.track(trackId), liked = false).toString()
                    "repost" -> library.setTrackReposted(api.track(trackId), reposted = true).toString()
                    "unrepost" -> library.setTrackReposted(api.track(trackId), reposted = false).toString()
                    "playlist-add" -> library.addToPlaylist(playlistId, listOf(trackId)).toString()
                    "playlist-remove" -> library.removeFromPlaylist(playlistId, trackId).toString()
                    "playlist-create" ->
                        library.createPlaylist(title, listOfNotNull(trackId.takeIf { it > 0 }))?.id?.toString()
                            ?: "null"
                    "playlist-rename" -> library.updatePlaylist(playlistId, title = title).toString()
                    "playlist-delete" -> library.deletePlaylist(playlistId).toString()
                    "follow" -> library.follow(userId, follow = true).toString()
                    "unfollow" -> library.follow(userId, follow = false).toString()
                    // A raw bridge call, for working out a request's shape against the live edge without a
                    // rebuild per guess.
                    "raw" -> {
                        val method = intent?.getStringExtra("method").orEmpty().ifBlank { "GET" }
                        val rawUrl = intent?.getStringExtra("url").orEmpty()
                        val body = intent?.getStringExtra("body")
                        val ctype = intent?.getStringExtra("ctype").orEmpty().ifBlank { "application/json" }
                        val r = webBridge.request(method, rawUrl, jsonBody = body, contentType = ctype)
                        "${r.code} ${r.body.take(900)}"
                    }
                    "comment" -> {
                        val at = intent?.getLongExtra("at", -1L) ?: -1L
                        comments.post(trackId, title, atMs = at.takeIf { it >= 0 })?.id?.toString() ?: "null"
                    }
                    "comment-delete" -> comments.delete(commentId).toString()
                    // Drop the edge's verdict for this client (its `datadome` and the session blob it
                    // keeps in local storage) so the next write is a first sighting rather than a
                    // refusal. Used to tell a blocked verdict apart from a blocked network.
                    // What each jar holds for the edge's own cookie, so a capture that did not happen
                    // can be told from a token that landed somewhere other than the site.
                    "edge-dump" -> EDGE_JARS.joinToString(" | ") { origin ->
                        val raw = android.webkit.CookieManager.getInstance().getCookie(origin).orEmpty()
                        val pair = raw.split(';').map { it.trim() }.firstOrNull { it.startsWith("datadome=") }
                        val value = pair?.removePrefix("datadome=")
                        "${origin.substringAfter("//")}=" + (value?.let { "len${it.length}:${it.take(10)}" } ?: "none")
                    }
                    "edge-reset" -> {
                        webBridge.resetEdgeIdentity()
                        "reset"
                    }
                    else -> "unknown_action"
                }
            }.getOrElse { failure -> "threw ${failure.javaClass.simpleName}: ${failure.message}" }
            Log.i(TAG, "probe $action track=$trackId playlist=$playlistId -> $result")
            eventLog.diagnostic(app.norppa.data.DiagnosticEvent.WRITE_ROUTE) {
                put("probe", action)
                put("track", trackId)
                put("playlist", playlistId)
                put("result", result)
            }
        }
    }

    private fun op(intent: Intent?): String? =
        intent?.getStringExtra("probe")?.takeIf { it.isNotBlank() }

    private companion object {
        const val TAG = "NorppaProbe"

        /** Every origin the edge can park its cookie on. */
        val EDGE_JARS = listOf(
            "https://soundcloud.com",
            "https://api-v2.soundcloud.com",
            "https://graph.soundcloud.com",
            "https://geo.captcha-delivery.com",
        )
    }
}
